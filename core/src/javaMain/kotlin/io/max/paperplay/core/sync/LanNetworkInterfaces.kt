package io.max.paperplay.core.sync

import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Shared LAN sync & Network Play interface filtering:
 * - Excludes virtual container/VPN/bridge interfaces (`docker*`, `br-*`, `virbr*`, `veth*`, `tun*`, `tap*`, `wg*`)
 * - Prefers the default-route interface parsed from `/proc/net/route` on Linux
 */
internal object LanNetworkInterfaces {
    const val FIREWALL_HINT =
        "Check firewall rules for PaperPlay LAN/Network Play ports: 47871/udp, 47872/tcp, 47873/tcp, 47874/udp."

    private val excludedPrefixes = listOf("docker", "br-", "virbr", "veth", "tun", "tap", "wg")

    fun isVirtualInterfaceName(name: String): Boolean {
        val lower = name.lowercase()
        return excludedPrefixes.any { lower.startsWith(it) }
    }

    fun parseDefaultRouteInterface(procNetRouteText: String): String? {
        for (line in procNetRouteText.lineSequence().drop(1)) {
            val cols = line.trim().split(Regex("\\s+"))
            if (cols.size >= 2 && cols[1] == "00000000") {
                return cols[0].takeIf { it.isNotBlank() }
            }
        }
        return null
    }

    fun readDefaultRouteInterface(routeFile: File = File("/proc/net/route")): String? {
        if (!routeFile.isFile) return null
        return runCatching { parseDefaultRouteInterface(routeFile.readText()) }.getOrNull()
    }

    fun filterAndOrderIPv4(
        candidates: List<Pair<String, String>>,
        defaultRouteIface: String? = readDefaultRouteInterface(),
    ): List<String> = candidates
        .filter { (iface, _) -> !isVirtualInterfaceName(iface) }
        .sortedWith(compareBy<Pair<String, String>>({ it.first != defaultRouteIface }, { it.second }))
        .map { it.second }
        .distinct()

    fun localIPv4(): List<String> = try {
        val pairs = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback && !isVirtualInterfaceName(it.name) }
            .flatMap { iface ->
                iface.inetAddresses.toList()
                    .filterIsInstance<Inet4Address>()
                    .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress }
                    .mapNotNull { addr -> addr.hostAddress?.let { iface.name to it } }
            }
        filterAndOrderIPv4(pairs)
    } catch (_: Exception) {
        emptyList()
    }

    fun activeInterfaces(): List<NetworkInterface> = try {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback && !isVirtualInterfaceName(it.name) }
    } catch (_: Exception) {
        emptyList()
    }
}
