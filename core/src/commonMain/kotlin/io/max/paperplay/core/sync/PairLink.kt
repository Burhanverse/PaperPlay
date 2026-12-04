package io.max.paperplay.core.sync

import io.max.paperplay.core.sync.netplay.NetplayLink

/**
 * The pairing link shown as a QR code: `paperplay://pair?h=ip:port,ip:port&s=<20 digits>&n=Name`.
 * [secret] is single use and short lived; it links one new device even while only paired devices may link.
 */
data class PairLink(val hosts: List<String>, val secret: String, val name: String) {
    fun encode(maxHosts: Int = 3, maxName: Int = 20): String = buildString {
        append(PREFIX)
        append("h=").append(hosts.take(maxHosts).joinToString(",") { NetplayLink.pct(it) })
        append("&s=").append(NetplayLink.pct(secret))
        append("&n=").append(NetplayLink.pct(name.take(maxName)))
    }

    /** Host and port of each address, bad ones left out (a missing port means [defaultPort]). */
    fun endpoints(defaultPort: Int): List<Pair<String, Int>> = hosts.mapNotNull { h ->
        val colon = h.lastIndexOf(':')
        val host = if (colon == -1) h else h.substring(0, colon)
        val port = if (colon == -1) defaultPort else h.substring(colon + 1).toIntOrNull()
        if (host.isEmpty() || port == null || port !in 1..65535) null else host to port
    }

    companion object {
        private const val PREFIX = "paperplay://pair?"

        fun parse(text: String): PairLink? {
            val t = text.trim()
            if (!t.startsWith(PREFIX, ignoreCase = true)) return null
            var hosts = emptyList<String>()
            var secret = ""
            var name = ""
            for (pair in t.substring(PREFIX.length).split('&')) {
                val eq = pair.indexOf('=')
                if (eq <= 0) continue
                val v = NetplayLink.unpct(pair.substring(eq + 1))
                when (pair.substring(0, eq)) {
                    "h" -> hosts = v.split(',').map { it.trim() }.filter { it.isNotEmpty() && it.none { c -> c.isWhitespace() || c == '/' } }
                    "s" -> secret = v.trim()
                    "n" -> name = v.take(64)
                }
            }
            if (hosts.isEmpty() || secret.length != 20 || !secret.all { it in '0'..'9' }) return null
            return PairLink(hosts, secret, name)
        }
    }
}
