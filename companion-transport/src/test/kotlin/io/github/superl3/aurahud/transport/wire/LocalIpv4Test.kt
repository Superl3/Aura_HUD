package io.github.superl3.aurahud.transport.wire

import java.net.Inet4Address
import java.net.InetAddress
import org.junit.Assert.*
import org.junit.Test

class LocalIpv4Test {
    private fun ip(a: Int,b: Int,c: Int,d: Int) =
        InetAddress.getByAddress(byteArrayOf(a.toByte(),b.toByte(),c.toByte(),d.toByte())) as Inet4Address

    @Test fun manualHintRejectsDnsPublicLoopbackAndInvalidPorts() {
        assertEquals(ip(192,168,49,2) to 4321, parseLocalPeer("192.168.49.2:4321"))
        assertEquals(ip(10,4,2,1) to 65535, parseLocalPeer("10.4.2.1:65535"))
        listOf("example.com:443", "8.8.8.8:443", "127.0.0.1:80", "0.0.0.0:80",
            "224.0.0.1:80", "192.168.256.1:123", "192.168.1.2:0", "192.168.1.2:65536",
            "192.168.1:123", "[::1]:443", "192.168.1.2:12/path").forEach {
            assertNull(it, parseLocalPeer(it))
        }
    }
    @Test fun uniqueOnLinkRoutePrefersLongestPrefixAndCapturedSource() {
        val a = LocalIpv4(ip(192,168,1,1), 16, "wide")
        val b = LocalIpv4(ip(192,168,49,1), 24, "p2p")
        val c = LocalIpv4(ip(192,168,49,3), 24, "other")
        val peer = ip(192,168,49,2)
        assertEquals(b, selectLocalIpv4(listOf(a,b), peer))
        assertEquals(a, selectLocalIpv4(listOf(a,b), peer, a.address))
        assertEquals(b, selectLocalIpv4(listOf(a,b,c), peer, b.address))
        assertNull(selectLocalIpv4(listOf(a,b,c), peer))
        assertNull(selectLocalIpv4(listOf(b), ip(192,168,50,2)))
        assertNull(selectLocalIpv4(listOf(LocalIpv4(a.address,0,"default")), peer))
        assertNull(selectLocalIpv4(listOf(b), b.address))
        assertNull(selectLocalIpv4(listOf(a,b), ip(8,8,8,8)))
    }
}
