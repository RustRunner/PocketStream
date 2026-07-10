package com.pocketstream.app.manager

import android.util.Log
import com.pocketstream.app.network.NetworkInterfaceScanner

/**
 * Monitors Ethernet tethering status only.
 *
 * Note: This class only checks tethering status. Users must enable tethering
 * manually in Android Settings → Network & Internet → Hotspot & Tethering.
 *
 * USB, Bluetooth, and WiFi tethering are NOT supported - only Ethernet.
 *
 * Detection uses the public java.net.NetworkInterface API (an up, non-loopback
 * eth* interface) — the same signal the scan flow itself relies on. The
 * previous implementation reflected into the hidden
 * ConnectivityManager.getTetheredIfaces(), a non-SDK member that platform
 * updates can block at any time, silently disabling the whole Connect flow.
 */
class TetheringManager(
    private val interfaceScanner: NetworkInterfaceScanner,
) {

    companion object {
        private const val TAG = "TetheringManager"
    }

    /**
     * Checks if Ethernet tethering is currently active.
     * Detects up, non-loopback interfaces starting with "eth" (e.g., eth0).
     * @return true if Ethernet tethering is active, false otherwise
     */
    suspend fun isEthernetTetheringActive(): Boolean {
        return try {
            val interfaces = interfaceScanner.getTetheringInterfaces()
            val isActive = interfaces.isNotEmpty()
            Log.d(TAG, "Ethernet tethering active: $isActive, interfaces: ${interfaces.map { it.name }}")
            isActive
        } catch (e: Exception) {
            Log.e(TAG, "Failed to check Ethernet tethering status: ${e.message}", e)
            false
        }
    }
}
