package com.pocketstream.app.manager

import android.util.Log
import com.pocketstream.app.network.NetworkInterfaceScanner
import kotlinx.coroutines.CancellationException

/**
 * Reports the Ethernet or USB interface available for camera discovery.
 * Tethering is enabled manually in Android settings.
 */
class TetheringManager(
    private val interfaceScanner: NetworkInterfaceScanner,
) {
    /**
     * Status refresh is best effort. Connect uses the scanner directly so it
     * can report specific errors if interface enumeration fails.
     */
    suspend fun getActiveInterface(): NetworkInterfaceScanner.InterfaceInfo? {
        return try {
            interfaceScanner.getPrimaryTetheringInterface()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("TetheringManager", "Failed to check tethering status", e)
            null
        }
    }
}
