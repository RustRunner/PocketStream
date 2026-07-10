package com.pocketstream.app.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Unit tests for [NetworkInterfaceScanner]'s pure logic. Interface
 * enumeration itself talks to the OS and is covered by hardware testing.
 */
class NetworkInterfaceScannerTest {

    // ========== subnetOf ==========

    @Test
    fun `subnetOf extracts first three octets`() {
        assertEquals("192.168.42", NetworkInterfaceScanner.subnetOf("192.168.42.129"))
        assertEquals("10.13.207", NetworkInterfaceScanner.subnetOf("10.13.207.74"))
        assertEquals("172.16.0", NetworkInterfaceScanner.subnetOf("172.16.0.1"))
    }

    @Test
    fun `subnetOf returns null for null input`() {
        assertNull(NetworkInterfaceScanner.subnetOf(null))
    }

    @Test
    fun `subnetOf returns null for non dotted-quad strings`() {
        assertNull(NetworkInterfaceScanner.subnetOf("invalid"))
        assertNull(NetworkInterfaceScanner.subnetOf("192.168.1"))
        assertNull(NetworkInterfaceScanner.subnetOf("192.168.1.1.1"))
        assertNull(NetworkInterfaceScanner.subnetOf(""))
    }

    // ========== getInterfaceSubnet ==========

    @Test
    fun `getInterfaceSubnet uses the interface address`() {
        val scanner = NetworkInterfaceScanner()
        val iface = NetworkInterfaceScanner.InterfaceInfo(
            name = "eth0",
            displayName = "Ethernet",
            ipAddress = "192.168.42.129",
            isUp = true,
            isLoopback = false,
            supportsMulticast = true,
        )
        assertEquals("192.168.42", scanner.getInterfaceSubnet(iface))
    }

    @Test
    fun `getInterfaceSubnet returns null when interface has no address`() {
        val scanner = NetworkInterfaceScanner()
        val iface = NetworkInterfaceScanner.InterfaceInfo(
            name = "eth0",
            displayName = "Ethernet",
            ipAddress = null,
            isUp = true,
            isLoopback = false,
            supportsMulticast = true,
        )
        assertNull(scanner.getInterfaceSubnet(iface))
    }
}
