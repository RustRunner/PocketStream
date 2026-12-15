package com.pocketstream.app.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Unit tests for [NetworkInterfaceScanner]'s pure logic. Interface
 * enumeration itself talks to the OS and is covered by hardware testing.
 */
class NetworkInterfaceScannerTest {

    private val ethernet = NetworkInterfaceScanner.InterfaceInfo(
        name = "eth0",
        displayName = "Ethernet",
        ipAddress = "192.168.42.129",
        isUp = true,
        isLoopback = false,
        supportsMulticast = true,
    )
    private val usb = ethernet.copy(name = "rndis0", displayName = "USB", ipAddress = "192.168.87.1")

    @Test
    fun `USB tether names are recognized alongside unrelated interfaces`() {
        for (name in listOf("rndis0", "usb0", "ncm1", "RNDIS12")) {
            val tether = usb.copy(name = name)
            val interfaces = listOf(ethernet.copy(name = "wlan0"), tether)
            assertEquals(name, tether, NetworkInterfaceScanner.selectPrimary(interfaces))
        }
    }

    @Test
    fun `Ethernet remains preferred when both links are ready`() {
        assertEquals(ethernet, NetworkInterfaceScanner.selectPrimary(listOf(usb, ethernet)))
    }

    @Test
    fun `USB is usable while Ethernet is waiting for an address`() {
        assertEquals(usb, NetworkInterfaceScanner.selectPrimary(listOf(ethernet.copy(ipAddress = null), usb)))
    }

    @Test
    fun `inactive and unrelated interfaces cannot enable Connect`() {
        val interfaces = listOf(
            ethernet.copy(isUp = false),
            usb.copy(isUp = false),
            usb.copy(isLoopback = true),
            usb.copy(ipAddress = null),
            usb.copy(name = "usbmon0"),
            usb.copy(name = "wlan0"),
            usb.copy(name = "bt-pan"),
            usb.copy(name = "rmnet_data0"),
            usb.copy(name = "tun0"),
        )
        assertNull(NetworkInterfaceScanner.selectPrimary(interfaces))
    }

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
        assertEquals("192.168.42", scanner.getInterfaceSubnet(ethernet))
        assertEquals("192.168.87", scanner.getInterfaceSubnet(usb))
    }

    @Test
    fun `getInterfaceSubnet returns null when interface has no address`() {
        val scanner = NetworkInterfaceScanner()
        assertNull(scanner.getInterfaceSubnet(ethernet.copy(ipAddress = null)))
    }
}
