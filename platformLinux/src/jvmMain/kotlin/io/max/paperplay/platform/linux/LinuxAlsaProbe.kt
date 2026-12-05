package io.max.paperplay.platform.linux

import java.io.File

/**
 * Reads and parses Linux `/proc/asound` state for:
 * - Stable hardware card identity (`cardId` + optional USB `vendor:product`, never card index)
 * - Direct ALSA `hw:` playback devices
 * - Real `/proc/asound/cardN/pcmMp/subK/status` and `hw_params` verification for bit-perfect playback
 */
object LinuxAlsaProbe {
    data class AlsaCard(
        val index: Int,
        val id: String,
        val longName: String,
        val usbId: String?,
    ) {
        val stableKey: String
            get() = if (!usbId.isNullOrBlank()) "usb:$usbId:$id" else "alsa:$id"
    }

    data class AlsaPcmStatus(
        val state: String,
        val ownerPid: Long?,
    )

    data class AlsaHwParams(
        val closed: Boolean,
        val formatRaw: String?,
        val rateHz: Int?,
        val channels: Int?,
        val bitDepth: Int?,
        val containerBits: Int?,
        val isFloat: Boolean = false,
    )

    data class DirectPcmDevice(
        val cardIndex: Int,
        val cardId: String,
        val pcmIndex: Int,
        val subdeviceIndex: Int,
        val displayName: String,
        val stableKey: String,
        val usbId: String?,
    ) {
        val alsaHwId: String get() = "hw:CARD=$cardId,DEV=$pcmIndex"
        val mpvDeviceSpec: String get() = "alsa/$alsaHwId"
    }

    data class HwVerification(
        val verified: Boolean,
        val reason: String? = null,
        val cardIndex: Int? = null,
        val pcmIndex: Int? = null,
        val hwParams: AlsaHwParams? = null,
    )

    private val cardHeaderRegex = Regex("""^\s*(\d+)\s+\[([^\]]+)\s*\]:\s*(.+)$""")
    private val usbIdRegex = Regex("""^[0-9a-fA-F]{4}:[0-9a-fA-F]{4}$""")

    fun parseCards(cardsText: String, cardDirReader: (Int, String) -> String? = { _, _ -> null }): List<AlsaCard> {
        val out = mutableListOf<AlsaCard>()
        val lines = cardsText.lines()
        var i = 0
        while (i < lines.size) {
            val match = cardHeaderRegex.matchEntire(lines[i])
            if (match != null) {
                val idx = match.groupValues[1].toInt()
                val bracketId = match.groupValues[2].trim()
                val cardId = cardDirReader(idx, "id")?.trim()?.takeIf { it.isNotBlank() } ?: bracketId
                val nextLine = lines.getOrNull(i + 1)?.trim().orEmpty()
                val longName = nextLine.ifBlank { match.groupValues[3].trim() }
                val usbRaw = cardDirReader(idx, "usbid")?.trim()
                val usbId = usbRaw?.takeIf { usbIdRegex.matches(it) }?.lowercase()
                out += AlsaCard(index = idx, id = cardId, longName = longName, usbId = usbId)
                i += 2
            } else {
                i++
            }
        }
        return out
    }

    fun parseStatus(statusText: String): AlsaPcmStatus {
        val trimmed = statusText.trim()
        if (trimmed.equals("closed", ignoreCase = true) || trimmed.isEmpty()) {
            return AlsaPcmStatus(state = "CLOSED", ownerPid = null)
        }
        var state = "UNKNOWN"
        var ownerPid: Long? = null
        for (line in trimmed.lines()) {
            val idx = line.indexOf(':')
            if (idx <= 0) continue
            val k = line.substring(0, idx).trim()
            val v = line.substring(idx + 1).trim()
            when (k) {
                "state" -> state = v.uppercase()
                "owner_pid" -> ownerPid = v.toLongOrNull()
            }
        }
        return AlsaPcmStatus(state = state, ownerPid = ownerPid)
    }

    fun parseHwParams(hwParamsText: String): AlsaHwParams {
        val trimmed = hwParamsText.trim()
        if (trimmed.equals("closed", ignoreCase = true) || trimmed.isEmpty()) {
            return AlsaHwParams(closed = true, formatRaw = null, rateHz = null, channels = null, bitDepth = null, containerBits = null)
        }
        var formatRaw: String? = null
        var rateHz: Int? = null
        var channels: Int? = null
        for (line in trimmed.lines()) {
            val idx = line.indexOf(':')
            if (idx <= 0) continue
            val k = line.substring(0, idx).trim()
            val v = line.substring(idx + 1).trim()
            when (k) {
                "format" -> formatRaw = v
                "channels" -> channels = v.toIntOrNull()
                "rate" -> rateHz = v.split(Regex("\\s+")).firstOrNull()?.toIntOrNull()
            }
        }
        val (bits, container, isFloat) = parseAlsaFormat(formatRaw)
        return AlsaHwParams(
            closed = false,
            formatRaw = formatRaw,
            rateHz = rateHz,
            channels = channels,
            bitDepth = bits,
            containerBits = container,
            isFloat = isFloat,
        )
    }

    /** Maps ALSA `hw_params` format names to `(wireBitDepth, containerBits, isFloat)`. */
    fun parseAlsaFormat(format: String?): Triple<Int?, Int?, Boolean> {
        val f = format?.trim()?.uppercase() ?: return Triple(null, null, false)
        return when {
            f == "U8" || f == "S8" -> Triple(8, 8, false)
            f.startsWith("S16_") || f.startsWith("U16_") -> Triple(16, 16, false)
            f.startsWith("S24_3") || f.startsWith("U24_3") -> Triple(24, 24, false)
            f.startsWith("S24_") || f.startsWith("U24_") -> Triple(24, 32, false)
            f.startsWith("S32_") || f.startsWith("U32_") -> Triple(32, 32, false)
            f.startsWith("FLOAT") -> Triple(32, 32, true)
            else -> Triple(null, null, false)
        }
    }

    fun listCards(asoundRoot: File = File("/proc/asound")): List<AlsaCard> {
        val cardsFile = File(asoundRoot, "cards")
        if (!cardsFile.isFile) return emptyList()
        val text = runCatching { cardsFile.readText() }.getOrNull() ?: return emptyList()
        return parseCards(text) { idx, child ->
            File(asoundRoot, "card$idx/$child").takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }
        }
    }

    fun findDirectHwDevices(asoundRoot: File = File("/proc/asound")): List<DirectPcmDevice> {
        val cards = listCards(asoundRoot)
        val out = mutableListOf<DirectPcmDevice>()
        val pcmRegex = Regex("""^pcm(\d+)p$""")
        for (card in cards) {
            val cardDir = File(asoundRoot, "card${card.index}")
            if (!cardDir.isDirectory) continue
            val pcms = cardDir.listFiles().orEmpty()
                .mapNotNull { f -> pcmRegex.matchEntire(f.name)?.let { f to it.groupValues[1].toInt() } }
                .sortedBy { it.second }
            for ((pcmDir, pcmIdx) in pcms) {
                val sub0 = File(pcmDir, "sub0")
                if (!sub0.isDirectory) continue
                val infoName = File(pcmDir, "info").takeIf { it.isFile }?.let { f ->
                    runCatching {
                        f.readLines().firstOrNull { it.startsWith("name:") }?.substringAfter("name:")?.trim()
                    }.getOrNull()
                }
                val label = infoName?.takeIf { it.isNotBlank() } ?: card.longName
                out += DirectPcmDevice(
                    cardIndex = card.index,
                    cardId = card.id,
                    pcmIndex = pcmIdx,
                    subdeviceIndex = 0,
                    displayName = "$label (${card.id} hw:$pcmIdx)",
                    stableKey = "${card.stableKey}:pcm$pcmIdx",
                    usbId = card.usbId,
                )
            }
        }
        return out
    }

    /**
     * Verifies that our process ([ourPid]) owns an active (`RUNNING`) ALSA hardware PCM stream matching
     * [targetCardIndex] and [targetPcmIndex] (or any active hardware stream owned by [ourPid] if null),
     * and returns its real kernel `hw_params`.
     */
    fun verifyActiveOwnership(
        ourPid: Long = ProcessHandle.current().pid(),
        targetCardIndex: Int? = null,
        targetPcmIndex: Int? = null,
        asoundRoot: File = File("/proc/asound"),
    ): HwVerification {
        val cardDirs = if (targetCardIndex != null) {
            listOf(File(asoundRoot, "card$targetCardIndex") to targetCardIndex)
        } else {
            asoundRoot.listFiles().orEmpty()
                .mapNotNull { f ->
                    Regex("""^card(\d+)$""").matchEntire(f.name)?.let { f to it.groupValues[1].toInt() }
                }
                .sortedBy { it.second }
        }
        var foundOwnedNonRunning = false
        for ((cardDir, cardIdx) in cardDirs) {
            if (!cardDir.isDirectory) continue
            val pcmDirs = if (targetPcmIndex != null) {
                listOf(File(cardDir, "pcm${targetPcmIndex}p") to targetPcmIndex)
            } else {
                cardDir.listFiles().orEmpty()
                    .mapNotNull { f ->
                        Regex("""^pcm(\d+)p$""").matchEntire(f.name)?.let { f to it.groupValues[1].toInt() }
                    }
                    .sortedBy { it.second }
            }
            for ((pcmDir, pcmIdx) in pcmDirs) {
                if (!pcmDir.isDirectory) continue
                val subDirs = pcmDir.listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith("sub") }
                for (sub in subDirs) {
                    val statusFile = File(sub, "status")
                    val hwFile = File(sub, "hw_params")
                    if (!statusFile.isFile || !hwFile.isFile) continue
                    val status = parseStatus(runCatching { statusFile.readText() }.getOrDefault(""))
                    if (status.ownerPid == ourPid) {
                        val hw = parseHwParams(runCatching { hwFile.readText() }.getOrDefault(""))
                        if (status.state == "RUNNING" && !hw.closed) {
                            return HwVerification(
                                verified = true,
                                cardIndex = cardIdx,
                                pcmIndex = pcmIdx,
                                hwParams = hw,
                            )
                        }
                        foundOwnedNonRunning = true
                    }
                }
            }
        }
        return HwVerification(
            verified = false,
            reason = if (foundOwnedNonRunning) {
                "ALSA PCM stream is not in RUNNING state."
            } else {
                "Device busy or held by sound server (our PID $ourPid does not own the ALSA hardware PCM)."
            },
        )
    }
}
