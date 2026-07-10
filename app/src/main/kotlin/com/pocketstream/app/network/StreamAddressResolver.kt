package com.pocketstream.app.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import java.net.Inet4Address

/**
 * Picks the local address the RTSP server should advertise and bind.
 *
 * Selection priority:
 *  1. [Transport.VPN] — any VpnService-based VPN (Tailscale, ZeroTier,
 *     WireGuard, OpenVPN, …). Android permits only one active VPN at a
 *     time, so "the active VPN" is unambiguous.
 *  2. [Transport.WIFI] — reachable by devices on the same LAN.
 *  3. [Transport.ETHERNET] — an upstream ethernet network. The camera
 *     tether never appears here: tethered interfaces are downstream links,
 *     not ConnectivityManager networks.
 *
 * Cellular is deliberately never selected: carrier CGNAT addresses
 * (100.64/10) are unreachable from other devices and are easily mistaken
 * for VPN addresses by prefix heuristics.
 */
class StreamAddressResolver(context: Context) {

    enum class Transport { VPN, WIFI, ETHERNET }

    /**
     * @param vpnAppName Display name of the app providing the VPN network
     * (e.g. "Tailscale", "ZeroTier One"), or null when the transport is not
     * VPN or the owner could not be determined (pre-API-30, or hidden).
     */
    data class StreamAddress(
        val ip: String,
        val transport: Transport,
        val vpnAppName: String? = null,
    )

    private val appContext = context.applicationContext

    fun resolve(): StreamAddress? {
        val connectivityManager =
            appContext.getSystemService(ConnectivityManager::class.java) ?: return null

        val candidates = mutableListOf<StreamAddress>()
        // allNetworks is deprecated in favor of callback-based tracking, but
        // for a point-in-time snapshot (server start + periodic refresh) it
        // remains the simplest correct source.
        @Suppress("DEPRECATION")
        for (network in connectivityManager.allNetworks) {
            val capabilities = connectivityManager.getNetworkCapabilities(network) ?: continue
            val transport = when {
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> Transport.VPN
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Transport.WIFI
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Transport.ETHERNET
                else -> continue
            }

            val ip = connectivityManager.getLinkProperties(network)?.linkAddresses
                ?.asSequence()
                ?.map { it.address }
                ?.filterIsInstance<Inet4Address>()
                ?.firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
                ?.hostAddress ?: continue

            val vpnAppName =
                if (transport == Transport.VPN) vpnOwnerAppName(capabilities) else null
            candidates.add(StreamAddress(ip, transport, vpnAppName))
        }

        val selected = selectBest(candidates)
        Log.d(TAG, "Resolved stream address: $selected from ${candidates.size} candidate(s)")
        return selected
    }

    /**
     * Best-effort display name of the app that owns a VPN network. The owner
     * UID is only exposed on API 30+ and only to apps the VPN applies to;
     * anything else falls back to null (rendered as plain "VPN").
     */
    private fun vpnOwnerAppName(capabilities: NetworkCapabilities): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return try {
            val uid = capabilities.ownerUid
            if (uid < 0) return null
            val packageManager = appContext.packageManager
            val packageName = packageManager.getPackagesForUid(uid)?.firstOrNull() ?: return null
            packageManager.getApplicationLabel(
                packageManager.getApplicationInfo(packageName, 0)
            ).toString()
        } catch (e: Exception) {
            Log.d(TAG, "VPN owner lookup failed", e)
            null
        }
    }

    companion object {
        private const val TAG = "StreamAddressResolver"

        /**
         * Pure selection: lowest [Transport] ordinal wins; the first
         * candidate wins ties. Extracted for unit testing.
         */
        internal fun selectBest(candidates: List<StreamAddress>): StreamAddress? =
            candidates.minByOrNull { it.transport.ordinal }
    }
}
