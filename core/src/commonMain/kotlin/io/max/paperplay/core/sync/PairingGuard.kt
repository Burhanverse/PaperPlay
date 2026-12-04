package io.max.paperplay.core.sync

/** Result of one code attempt. */
enum class CodeAttempt { Ok, Wrong, Locked }

/**
 * The short lived PIN, the password, and the lockout after wrong codes. Pure (no sockets), so it is testable.
 * [randomDigits] gives n random decimal digits as a string; the real one uses a secure random.
 * Thread safe: all methods lock.
 */
class PairingGuard(
    private val clock: () -> Long,
    private val randomDigits: (Int) -> String,
    private val pinTtlMs: Long = 2 * 60_000L,
    private val maxFails: Int = 5,
    private val lockMs: Long = 5 * 60_000L,
    private val maxFailsAll: Int = 15,
) {
    private val lock = Any()
    private var pin: PairingPin? = null
    private var password: String? = null
    private var qr: PairingPin? = null
    private val fails = HashMap<String, Int>()
    private val failsSince = HashMap<String, Long>()
    private val lockedUntil = HashMap<String, Long>()
    private var failsAll = 0
    private var failsAllSince = 0L
    private var lockedAllUntil = 0L

    fun newPin(): PairingPin = synchronized(lock) {
        PairingPin(randomDigits(6), clock() + pinTtlMs).also { pin = it }
    }

    fun clearPin() = synchronized(lock) { pin = null }

    /** A long single use secret for a QR code. It works even while only paired devices may link. */
    fun newQr(): PairingPin = synchronized(lock) {
        PairingPin(randomDigits(20), clock() + pinTtlMs).also { qr = it }
    }

    fun clearQr() = synchronized(lock) { qr = null }

    fun currentQr(): PairingPin? = synchronized(lock) { qr?.takeIf { it.expiresAt > clock() } }

    /** The PIN if still valid. */
    fun currentPin(): PairingPin? = synchronized(lock) { pin?.takeIf { it.expiresAt > clock() } }

    fun setPassword(p: String?) = synchronized(lock) { password = p?.takeIf { it.isNotEmpty() } }

    fun hasPassword(): Boolean = synchronized(lock) { password != null }

    /** New code invalidates the old ones: drops the PIN and the password, clears lockouts. */
    fun reset() = synchronized(lock) {
        pin = null; password = null; qr = null
        fails.clear(); failsSince.clear(); lockedUntil.clear(); failsAll = 0; failsAllSince = 0L; lockedAllUntil = 0
    }

    /** The codes that would be accepted now; with [onlyQr] just the QR secret (the lock is on). */
    fun activeSecrets(onlyQr: Boolean = false): List<String> = synchronized(lock) {
        val q = qr?.takeIf { it.expiresAt > clock() }?.code
        if (onlyQr) listOfNotNull(q) else listOfNotNull(pin?.takeIf { it.expiresAt > clock() }?.code, password, q)
    }

    fun isLocked(source: String): Boolean = synchronized(lock) {
        val now = clock()
        lockedAllUntil > now || (lockedUntil[source] ?: 0L) > now
    }

    /**
     * Counts one try from [source] (an address). [matches] is asked about each active secret; the first that returns true
     * wins. A PIN or QR secret is single use: dropped on success. Wrong tries count towards the lockout of [source] and overall.
     */
    fun attempt(source: String, onlyQr: Boolean = false, matches: (String) -> Boolean): CodeAttempt = synchronized(lock) {
        val now = clock()
        if (lockedAllUntil > now || (lockedUntil[source] ?: 0L) > now) return CodeAttempt.Locked
        // Wrong tries count only inside one lock window, so old typos never add up to a lockout; idle sources are forgotten.
        val windowStart = now - lockMs
        if (failsAllSince < windowStart) { failsAll = 0; failsAllSince = now }
        failsSince.entries.removeAll { it.value < windowStart }
        fails.keys.retainAll(failsSince.keys)
        lockedUntil.entries.removeAll { it.value <= now }
        val p = if (onlyQr) null else pin?.takeIf { it.expiresAt > now }
        val q = qr?.takeIf { it.expiresAt > now }
        val hit = (if (p != null && matches(p.code)) 1 else 0) +
            (if (!onlyQr && password.let { it != null && matches(it) }) 2 else 0) +
            (if (q != null && matches(q.code)) 4 else 0)
        if (hit != 0) {
            if (hit and 1 != 0) pin = null
            if (hit and 4 != 0) qr = null
            fails.remove(source); failsSince.remove(source)
            failsAll = 0
            return CodeAttempt.Ok
        }
        val n = (fails[source] ?: 0) + 1
        fails[source] = n
        if (source !in failsSince) failsSince[source] = now
        if (n >= maxFails) { lockedUntil[source] = now + lockMs; fails.remove(source); failsSince.remove(source) }
        failsAll += 1
        if (failsAll >= maxFailsAll) { lockedAllUntil = now + lockMs; failsAll = 0 }
        return CodeAttempt.Wrong
    }
}
