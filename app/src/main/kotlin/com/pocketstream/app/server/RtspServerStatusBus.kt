package com.pocketstream.app.server

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Snapshot of [com.pocketstream.app.RtspServerService] state visible to the UI.
 */
data class RtspServerStatus(
    val isStreaming: Boolean = false,
    val streamUrl: String? = null,
    val uptimeSeconds: Long = 0,
    val bandwidthBytesPerSec: Long = 0,
    val errorMessage: String? = null,
    /**
     * The local UDP port the server is consuming as input, or null when the
     * input is not UDP (or not streaming). Lets the UI block Live View from
     * binding the same UDP listener port while the server holds it.
     */
    val udpInputPort: Int? = null,
    /**
     * Display label of the network the stream URL belongs to, e.g.
     * "Tailscale (VPN)", "ZeroTier One (VPN)", "Wi-Fi". Null when unknown
     * or not streaming.
     */
    val networkLabel: String? = null,
    /**
     * True when the preferred network changed after the server bound its
     * socket (VPN toggled, Wi-Fi dropped) — the advertised URL is stale
     * until the server is restarted.
     */
    val addressStale: Boolean = false,
)

/**
 * In-process pub/sub for RtspServerService → MainActivity status updates.
 *
 * Replaces the deprecated LocalBroadcastManager. The service has no
 * `android:process` attribute in the manifest, so it runs in the main
 * process and a JVM singleton is sufficient. The service writes via
 * [update]; the UI collects via [state]. Use [reset] when the service
 * stops to restore default state.
 */
object RtspServerStatusBus {
    private val _state = MutableStateFlow(RtspServerStatus())
    val state: StateFlow<RtspServerStatus> = _state.asStateFlow()

    fun update(status: RtspServerStatus) {
        _state.value = status
    }

    fun reset() {
        _state.value = RtspServerStatus()
    }
}
