package com.pocketstream.app.network

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Scans and detects network interfaces, particularly tethering interfaces.
 *
 * Failures are deliberately NOT swallowed here: enumeration errors
 * (SocketException → IOException, SecurityException) propagate to the
 * caller so `MainViewModel` can map them to typed [com.pocketstream.app.ui.MainViewModel.ScanErrorKind]s
 * instead of every failure masquerading as "no tethering interface".
 */
class NetworkInterfaceScanner {

    companion object {
        private const val TAG = "NetworkInterfaceScanner"

        private val USB_INTERFACE = Regex("(?:usb|rndis|ncm)[0-9]+", RegexOption.IGNORE_CASE)

        /** Keep Ethernet first, but never let an unconfigured adapter hide a USB tether. */
        internal fun selectPrimary(interfaces: List<InterfaceInfo>): InterfaceInfo? {
            val ready = interfaces.filter { it.isUp && !it.isLoopback && it.ipAddress != null }
            return ready.firstOrNull { it.name.startsWith("eth", ignoreCase = true) }
                ?: ready.firstOrNull { it.isUsbTether }
        }

        /**
         * Extracts the /24 subnet prefix (first three octets) from an IPv4
         * address string, e.g. "192.168.42.129" → "192.168.42".
         * @return the subnet prefix, or null when [ipAddress] is not a
         *         dotted-quad IPv4 string.
         */
        internal fun subnetOf(ipAddress: String?): String? {
            if (ipAddress == null) return null
            val octets = ipAddress.split(".")
            if (octets.size != 4) return null
            return "${octets[0]}.${octets[1]}.${octets[2]}"
        }
    }

    /**
     * Data class representing a network interface with its properties.
     */
    data class InterfaceInfo(
        val name: String,
        val displayName: String,
        val ipAddress: String?,
        val isUp: Boolean,
        val isLoopback: Boolean,
        val supportsMulticast: Boolean
    ) {
        val isUsbTether: Boolean get() = USB_INTERFACE.matches(name)
    }

    /**
     * Gets all active network interfaces on the device.
     * @return List of InterfaceInfo objects
     * @throws java.net.SocketException if interfaces cannot be enumerated
     * @throws SecurityException if a required permission is missing
     */
    suspend fun getAllInterfaces(): List<InterfaceInfo> = withContext(Dispatchers.IO) {
        val interfaces = NetworkInterface.getNetworkInterfaces()
        val interfaceList = mutableListOf<InterfaceInfo>()

        while (interfaces.hasMoreElements()) {
            val netInterface = interfaces.nextElement()
            val info = createInterfaceInfo(netInterface)
            interfaceList.add(info)

            Log.v(TAG, "Found interface: ${info.name} (${info.displayName}), " +
                    "IP: ${info.ipAddress}, Up: ${info.isUp}")
        }

        interfaceList
    }

    /** Shared by the connection status and camera discovery. */
    suspend fun getPrimaryTetheringInterface(): InterfaceInfo? = selectPrimary(getAllInterfaces())

    /**
     * Gets the IP address subnet for the given interface.
     * Useful for determining the scan range (e.g., 192.168.42.0/24).
     * @param interfaceInfo The interface to analyze
     * @return IP subnet string (e.g., "192.168.42"), or null if unavailable
     */
    fun getInterfaceSubnet(interfaceInfo: InterfaceInfo): String? {
        val subnet = subnetOf(interfaceInfo.ipAddress)
        if (subnet != null) {
            Log.d(TAG, "Interface ${interfaceInfo.name} subnet: $subnet")
        }
        return subnet
    }

    /**
     * Creates an InterfaceInfo object from a NetworkInterface.
     */
    private fun createInterfaceInfo(netInterface: NetworkInterface): InterfaceInfo {
        val ipAddress = getIpv4Address(netInterface)

        return InterfaceInfo(
            name = netInterface.name,
            displayName = netInterface.displayName,
            ipAddress = ipAddress,
            isUp = netInterface.isUp,
            isLoopback = netInterface.isLoopback,
            supportsMulticast = netInterface.supportsMulticast()
        )
    }

    /**
     * Extracts the IPv4 address from a NetworkInterface.
     * Per-interface address failures are tolerated (some interfaces refuse
     * address enumeration); this is not a scan-level failure.
     * @param netInterface The network interface
     * @return IPv4 address string, or null if not found
     */
    private fun getIpv4Address(netInterface: NetworkInterface): String? {
        try {
            val addresses = netInterface.inetAddresses
            while (addresses.hasMoreElements()) {
                val address = addresses.nextElement()
                // Return only IPv4 addresses (not IPv6)
                if (address is Inet4Address && !address.isLoopbackAddress) {
                    return address.hostAddress
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get IPv4 address for ${netInterface.name}: ${e.message}", e)
        }
        return null
    }
}
