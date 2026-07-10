package com.pocketstream.app.network

import com.pocketstream.app.network.StreamAddressResolver.StreamAddress
import com.pocketstream.app.network.StreamAddressResolver.Transport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StreamAddressResolverTest {

    private val vpn = StreamAddress("100.101.102.103", Transport.VPN, "Tailscale")
    private val wifi = StreamAddress("192.168.1.50", Transport.WIFI)
    private val ethernet = StreamAddress("10.0.0.5", Transport.ETHERNET)

    @Test
    fun `vpn wins over wifi regardless of enumeration order`() {
        assertEquals(vpn, StreamAddressResolver.selectBest(listOf(wifi, vpn)))
        assertEquals(vpn, StreamAddressResolver.selectBest(listOf(vpn, wifi)))
    }

    @Test
    fun `vpn wins over all other transports`() {
        assertEquals(vpn, StreamAddressResolver.selectBest(listOf(ethernet, wifi, vpn)))
    }

    @Test
    fun `wifi wins over ethernet when no vpn`() {
        assertEquals(wifi, StreamAddressResolver.selectBest(listOf(ethernet, wifi)))
    }

    @Test
    fun `ethernet selected when it is the only candidate`() {
        assertEquals(ethernet, StreamAddressResolver.selectBest(listOf(ethernet)))
    }

    @Test
    fun `no candidates yields null`() {
        assertNull(StreamAddressResolver.selectBest(emptyList()))
    }

    @Test
    fun `first candidate wins a transport tie`() {
        val otherWifi = StreamAddress("192.168.1.99", Transport.WIFI)
        assertEquals(wifi, StreamAddressResolver.selectBest(listOf(wifi, otherWifi)))
    }

    @Test
    fun `unnamed vpn still beats wifi`() {
        val anonymousVpn = StreamAddress("10.147.17.23", Transport.VPN, vpnAppName = null)
        assertEquals(anonymousVpn, StreamAddressResolver.selectBest(listOf(wifi, anonymousVpn)))
    }
}
