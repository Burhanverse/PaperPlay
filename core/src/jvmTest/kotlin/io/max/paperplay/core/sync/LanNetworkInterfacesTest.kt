package io.max.paperplay.core.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LanNetworkInterfacesTest {
    @Test
    fun excludesVirtualInterfacesAndPrefersDefaultRoute() {
        val routeText = """
            Iface	Destination	Gateway 	Flags	RefCnt	Use	Metric	Mask		MTU	Window	IRTT
            wlan0	00000000	D4CFA50A	0003	0	0	600	00000000	0	0	0
            eth0	00CFA50A	00000000	0001	0	0	100	00FFFFFF	0	0	0
        """.trimIndent()
        val defaultIface = LanNetworkInterfaces.parseDefaultRouteInterface(routeText)
        assertEquals("wlan0", defaultIface)

        val ordered = LanNetworkInterfaces.filterAndOrderIPv4(
            candidates = listOf(
                "docker0" to "172.17.0.1",
                "br-123456" to "172.18.0.1",
                "virbr0" to "192.168.122.1",
                "vethabc123" to "10.0.0.2",
                "tun0" to "10.8.0.2",
                "tap0" to "10.9.0.2",
                "wg0" to "10.10.0.2",
                "eth0" to "192.168.1.20",
                "wlan0" to "192.168.1.55",
            ),
            defaultRouteIface = defaultIface,
        )
        assertEquals(listOf("192.168.1.55", "192.168.1.20"), ordered)
        assertFalse(LanNetworkInterfaces.isVirtualInterfaceName("wlan0"))
        assertTrue(LanNetworkInterfaces.isVirtualInterfaceName("docker0"))
        assertTrue(LanNetworkInterfaces.isVirtualInterfaceName("wg0"))
    }

    @Test
    fun firewallHintNamesAllFourPorts() {
        val hint = LanNetworkInterfaces.FIREWALL_HINT
        assertTrue("47871/udp" in hint)
        assertTrue("47872/tcp" in hint)
        assertTrue("47873/tcp" in hint)
        assertTrue("47874/udp" in hint)
    }
}
