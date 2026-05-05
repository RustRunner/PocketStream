package com.pocketstream.app.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.pocketstream.app.manager.TetheringManager
import com.pocketstream.app.network.NetworkInterfaceScanner
import com.pocketstream.app.network.NetworkScanner
import com.pocketstream.app.server.RtspServerStatus
import com.pocketstream.app.server.RtspServerStatusBus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.UnknownHostException

/**
 * Owns durable, lifecycle-aware state for `MainActivity`.
 *
 * Survives configuration changes natively, replacing the manual
 * `Bundle`-based state restoration the activity used to do in
 * `onSaveInstanceState`. RTSP server status is mirrored from
 * [RtspServerStatusBus] so the activity has a single observation point.
 */
class MainViewModel(
    private val tetheringManager: TetheringManager,
    private val networkInterfaceScanner: NetworkInterfaceScanner,
    private val networkScanner: NetworkScanner,
) : ViewModel() {

    /** Reasons a scan can fail. The UI maps these to localized string resources. */
    enum class ScanErrorKind {
        NoTetheringInterface,
        NoSubnet,
        DnsResolution,
        NetworkIo,
        PermissionDenied,
        Unknown,
    }

    sealed class ScanState {
        object Idle : ScanState()
        data class InProgress(val percent: Int) : ScanState()
        data class Success(val detectedIp: String, val phoneIp: String?) : ScanState()
        object NoDevices : ScanState()
        data class Error(val kind: ScanErrorKind, val detail: String? = null) : ScanState()
    }

    private val _tetheringActive = MutableStateFlow(false)
    val tetheringActive: StateFlow<Boolean> = _tetheringActive.asStateFlow()

    private val _scanState = MutableStateFlow<ScanState>(ScanState.Idle)
    val scanState: StateFlow<ScanState> = _scanState.asStateFlow()

    /** Mirror of [RtspServerStatusBus.state] so observers have a single source. */
    val rtspServerStatus: StateFlow<RtspServerStatus> = RtspServerStatusBus.state

    /** Last detected camera IP, or null when scan hasn't succeeded since the last tethering loss. */
    val detectedIp: String?
        get() = (scanState.value as? ScanState.Success)?.detectedIp

    /** Phone's tethering IP from the most recent successful scan. */
    val phoneIp: String?
        get() = (scanState.value as? ScanState.Success)?.phoneIp

    fun refreshTetheringState() {
        viewModelScope.launch {
            val active = tetheringManager.isEthernetTetheringActive()
            _tetheringActive.value = active
            if (!active && _scanState.value !is ScanState.Idle) {
                // Tethering loss invalidates any prior scan results.
                _scanState.value = ScanState.Idle
            }
        }
    }

    fun connectToDevice() {
        if (_scanState.value is ScanState.InProgress) {
            Log.w(TAG, "Connection already in progress, ignoring request")
            return
        }
        viewModelScope.launch {
            _scanState.value = ScanState.InProgress(0)
            try {
                val iface = networkInterfaceScanner.getPrimaryTetheringInterface()
                if (iface == null) {
                    Log.e(TAG, "No tethering interface found")
                    _tetheringActive.value = false
                    _scanState.value = ScanState.Error(ScanErrorKind.NoTetheringInterface)
                    return@launch
                }

                val phoneIp = iface.ipAddress
                Log.i(TAG, "Found tethering interface: ${iface.name}, IP: $phoneIp")

                val subnet = networkInterfaceScanner.getInterfaceSubnet(iface)
                if (subnet == null) {
                    Log.e(TAG, "Unable to determine subnet for interface ${iface.name}")
                    _tetheringActive.value = false
                    _scanState.value = ScanState.Error(ScanErrorKind.NoSubnet)
                    return@launch
                }

                Log.i(TAG, "Scanning subnet: $subnet (Phone IP: $phoneIp)")
                val activeIps = networkScanner.scanSubnet(
                    subnet = subnet,
                    startIp = 1,
                    endIp = 254,
                ) { current, total ->
                    val percent = if (total > 0) (current * 100) / total else 0
                    _scanState.value = ScanState.InProgress(percent)
                }
                Log.i(TAG, "Found ${activeIps.size} active IPs: $activeIps")

                val others = activeIps.filter { it != phoneIp }
                Log.i(TAG, "After excluding phone IP ($phoneIp): ${others.size} device(s) found")

                if (others.isEmpty()) {
                    _scanState.value = ScanState.NoDevices
                    return@launch
                }

                if (others.size > 1) {
                    Log.w(TAG, "Multiple devices found (${others.size}), using first: ${others.first()}")
                } else {
                    Log.i(TAG, "Single device detected - using ${others.first()}")
                }

                _scanState.value = ScanState.Success(detectedIp = others.first(), phoneIp = phoneIp)
            } catch (e: UnknownHostException) {
                Log.e(TAG, "DNS resolution error during connection", e)
                _scanState.value = ScanState.Error(ScanErrorKind.DnsResolution, e.message)
            } catch (e: IOException) {
                Log.e(TAG, "I/O error during connection", e)
                _scanState.value = ScanState.Error(ScanErrorKind.NetworkIo, e.message)
            } catch (e: SecurityException) {
                Log.e(TAG, "Security exception during connection", e)
                _scanState.value = ScanState.Error(ScanErrorKind.PermissionDenied, e.message)
            } catch (e: Exception) {
                Log.e(TAG, "Unexpected error during connection", e)
                _scanState.value = ScanState.Error(ScanErrorKind.Unknown, e.message)
            }
        }
    }

    companion object {
        private const val TAG = "MainViewModel"
    }

    class Factory(
        private val tetheringManager: TetheringManager,
        private val networkInterfaceScanner: NetworkInterfaceScanner,
        private val networkScanner: NetworkScanner,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            MainViewModel(tetheringManager, networkInterfaceScanner, networkScanner) as T
    }
}
