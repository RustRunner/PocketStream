package com.pocketstream.app

import com.pocketstream.app.BuildConfig
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import com.pocketstream.app.network.StreamAddressResolver
import com.pocketstream.app.server.RtspServerStatus
import com.pocketstream.app.server.RtspServerStatusBus
import com.pocketstream.app.stream.StreamSource
import com.pocketstream.app.stream.VlcOptions
import com.pocketstream.app.util.TimeUtils

/**
 * Foreground service for RTSP server streaming of UDP video.
 * Receives UDP stream via LibVLC and re-broadcasts via authenticated RTSP.
 */
class RtspServerService : LifecycleService() {

    companion object {
        private const val TAG = "RtspServerService"
        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "rtsp_server_channel"
        private const val NOTIFICATION_UPDATE_INTERVAL = 5
        private const val BANDWIDTH_WINDOW_SIZE = 5

        // Service actions
        const val ACTION_START = "com.pocketstream.app.action.START_RTSP_SERVER"
        const val ACTION_STOP = "com.pocketstream.app.action.STOP_RTSP_SERVER"

        // Intent extras
        const val EXTRA_INPUT_URL = "input_url"
        const val EXTRA_RTSP_PORT = "rtsp_port"
        const val EXTRA_TOKEN = "token"

        // Reconnection constants
        private const val MAX_RECONNECT_ATTEMPTS = 5
        private const val RECONNECT_DELAY_MS = 3000L
        private const val IP_REFRESH_INTERVAL = 10 // Refresh cached IP every 10 seconds
    }

    // VLC pipeline setup/teardown can block on network I/O; it runs on
    // this dedicated single thread so the main thread never janks or ANRs
    // when streams fail. Fields written from that thread are @Volatile for
    // visibility from the main thread.
    private val vlcDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "vlc-pipeline")
    }.asCoroutineDispatcher()

    @Volatile private var libVLC: LibVLC? = null
    @Volatile private var mediaPlayer: MediaPlayer? = null
    @Volatile private var isStreaming = false
    private var startTime: Long = 0
    private var uptimeJob: Job? = null
    private var rtspPort: Int = 8554
    private var inputUrl: String = "udp://@:8600"
    private var streamToken: String = ""

    // Reconnection state
    private var reconnectAttempts: Int = 0
    private var reconnectJob: Job? = null


    // Bandwidth tracking
    private var lastBytesRead: Long = 0
    private var lastBytesTime: Long = 0
    private var currentBandwidth: Long = 0 // bytes per second
    private var bandwidthSamples = LongArray(BANDWIDTH_WINDOW_SIZE)
    private var bandwidthSampleIndex = 0
    private var bandwidthSampleCount = 0

    // Notification throttling
    private var notificationTickCount = 0

    // Cached resolved address (refreshed every IP_REFRESH_INTERVAL ticks)
    @Volatile private var cachedAddress: StreamAddressResolver.StreamAddress? = null
    private var ipRefreshTickCount = 0

    // The address the sout is actually bound to (null when the pipeline had
    // to fall back to 0.0.0.0). Displayed URLs must use this, not the
    // periodically refreshed cachedAddress, or clients get a URL that
    // doesn't match the listening socket.
    @Volatile private var boundHost: String? = null

    // Display label of the network bound at pipeline start ("Wi-Fi",
    // "Tailscale (VPN)", …) and whether the preferred network has since
    // moved away from the bound address.
    @Volatile private var boundNetworkLabel: String? = null
    @Volatile private var addressStale = false

    private lateinit var addressResolver: StreamAddressResolver

    /**
     * Gets the stream path, including token if configured.
     * @return Stream path like "/stream" or "/stream-abc123def456"
     */
    private fun getStreamPath(): String {
        return if (streamToken.isNotBlank()) {
            "/stream-$streamToken"
        } else {
            "/stream"
        }
    }

    override fun onCreate() {
        super.onCreate()
        addressResolver = StreamAddressResolver(this)
        createNotificationChannel()
        Log.d(TAG, "RtspServerService created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_START -> {
                // Validate-then-mutate: a START while already streaming must
                // not overwrite the live pipeline's config, or the published
                // URL/notification would advertise a token/port VLC isn't
                // actually serving.
                if (isStreaming) {
                    Log.w(TAG, "ACTION_START while already streaming — ignored; stop the server first to apply new settings")
                } else {
                    inputUrl = intent.getStringExtra(EXTRA_INPUT_URL) ?: "udp://@:8600"
                    rtspPort = intent.getIntExtra(EXTRA_RTSP_PORT, 8554)
                    streamToken = intent.getStringExtra(EXTRA_TOKEN) ?: ""
                    reconnectAttempts = 0
                    startRtspServer()
                }
            }
            ACTION_STOP -> {
                stopRtspServerAsync()
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent): IBinder? {
        super.onBind(intent)
        return null
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.rtsp_notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.rtsp_notification_channel_description)
            setShowBadge(false)
        }

        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.createNotificationChannel(channel)
    }

    private fun createNotification(uptimeSeconds: Long = 0): Notification {
        // Intent to open MainActivity
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Intent to stop the service
        val stopIntent = Intent(this, RtspServerService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this, 0, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Format uptime
        val uptimeText = TimeUtils.formatUptime(uptimeSeconds)

        // Never put the tokenized stream URL in the notification — it is
        // visible on the lock screen. Show only host:port; the full URL is
        // available in the app's RTSP card.
        val localIp = boundHost ?: cachedAddress?.ip ?: "unknown"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.rtsp_notification_title))
            .setContentText("$localIp:$rtspPort | Uptime: $uptimeText")
            .setSmallIcon(R.drawable.ic_broadcast)
            .setOngoing(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(openPendingIntent)
            .addAction(
                android.R.drawable.ic_media_pause,
                getString(R.string.rtsp_notification_stop),
                stopPendingIntent
            )
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    /**
     * Initializes LibVLC, creates a MediaPlayer with event handling,
     * configures the RTSP sout pipeline, and starts playback.
     */
    private fun initializeVlcPipeline() {
        val protocol = StreamSource.protocolOf(inputUrl)
        val isRtspInput = protocol == StreamSource.Protocol.RTSP

        libVLC = LibVLC(this, VlcOptions.forServer(protocol, BuildConfig.DEBUG))

        mediaPlayer = MediaPlayer(libVLC).apply {
            setEventListener { event ->
                when (event.type) {
                    MediaPlayer.Event.Playing -> {
                        Log.i(TAG, "RTSP server: Playing/Streaming")
                        reconnectAttempts = 0
                    }
                    MediaPlayer.Event.EncounteredError -> {
                        Log.e(TAG, "RTSP server: Error encountered")
                        publishStatus(error = "Stream error occurred")
                        if (isRtspInput) {
                            scheduleReconnect()
                        }
                    }
                    MediaPlayer.Event.Stopped -> {
                        Log.d(TAG, "RTSP server: Stopped")
                    }
                }
            }
        }

        // Create media with sout for RTSP streaming.
        // Bind and advertise the address chosen by StreamAddressResolver:
        // the active VPN when one is up (any VPN app), otherwise Wi-Fi —
        // never cellular or the camera tether. Falls back to all-interfaces
        // only when no address could be determined.
        val resolved = addressResolver.resolve()
        cachedAddress = resolved
        boundHost = resolved?.ip
        boundNetworkLabel = displayLabel(resolved)
        addressStale = false
        val bindHost = resolved?.ip ?: run {
            Log.w(TAG, "No VPN/Wi-Fi address resolved; falling back to 0.0.0.0 bind")
            "0.0.0.0"
        }
        val media = Media(libVLC, Uri.parse(inputUrl))
        media.addOption(VlcOptions.Media.soutRtsp(bindHost, rtspPort, getStreamPath()))
        media.addOption(VlcOptions.Media.SOUT_KEEP)
        media.addOption(VlcOptions.Media.NETWORK_CACHING)

        mediaPlayer?.media = media
        // Note: do NOT call media.release() here — MediaPlayer needs the
        // live Media reference so that mediaPlayer.media.stats remains
        // accessible for bandwidth tracking.

        mediaPlayer?.play()
    }

    private fun startRtspServer() {
        if (isStreaming) {
            Log.w(TAG, "RTSP server already running")
            return
        }

        Log.d(TAG, "Starting RTSP server: input=${StreamSource.redactUrl(inputUrl)} -> RTSP port $rtspPort")
        Log.d(TAG, "RTSP stream token: ${if (streamToken.isNotBlank()) "enabled" else "disabled"}")

        // The notification must be posted promptly on the main thread;
        // marking isStreaming before the async init lets the ACTION_START
        // guard reject concurrent config changes during startup.
        startForeground(NOTIFICATION_ID, createNotification())
        isStreaming = true
        startTime = System.currentTimeMillis()

        lifecycleScope.launch {
            try {
                withContext(vlcDispatcher) { initializeVlcPipeline() }
                startUptimeTimer()
                publishStatus()
                Log.i(TAG, "RTSP server started on port $rtspPort")
            } catch (e: Exception) {
                Log.e(TAG, "Error starting RTSP server", e)
                isStreaming = false
                withContext(vlcDispatcher) { releaseResources() }
                publishStatus(error = e.message ?: "Unknown error")
                stopSelf()
            }
        }
    }

    /**
     * Stops the server with VLC teardown off the main thread, then stops the
     * service. Used for the user-initiated ACTION_STOP path.
     */
    private fun stopRtspServerAsync() {
        if (!isStreaming) {
            Log.w(TAG, "RTSP server not currently running")
            stopSelf()
            return
        }

        Log.d(TAG, "Stopping RTSP server")
        reconnectJob?.cancel()
        reconnectJob = null
        stopUptimeTimer()
        isStreaming = false
        currentBandwidth = 0

        lifecycleScope.launch {
            withContext(vlcDispatcher) { releaseResources() }
            boundHost = null
            boundNetworkLabel = null
            addressStale = false
            // Publish final default state so the UI clears.
            RtspServerStatusBus.reset()
            Log.i(TAG, "RTSP server stopped")
            stopSelf()
        }
    }

    /**
     * Synchronous stop for onDestroy, where the coroutine scope is about to
     * be cancelled and teardown must complete before the process may die.
     */
    private fun stopRtspServer() {
        if (!isStreaming) {
            return
        }

        try {
            Log.d(TAG, "Stopping RTSP server (synchronous)")

            // Cancel any pending reconnect
            reconnectJob?.cancel()
            reconnectJob = null

            // Stop timer
            stopUptimeTimer()

            // Release VLC resources
            releaseResources()

            // Update state
            isStreaming = false
            currentBandwidth = 0
            boundHost = null
            boundNetworkLabel = null
            addressStale = false

            // Publish final default state so the UI clears.
            RtspServerStatusBus.reset()

            Log.i(TAG, "RTSP server stopped")

        } catch (e: Exception) {
            Log.e(TAG, "Error stopping RTSP server", e)
        }
    }

    private fun scheduleReconnect() {
        if (reconnectAttempts >= MAX_RECONNECT_ATTEMPTS) {
            Log.w(TAG, "Max reconnect attempts ($MAX_RECONNECT_ATTEMPTS) reached, giving up")
            publishStatus(error = "Connection lost after $MAX_RECONNECT_ATTEMPTS retries")
            return
        }

        reconnectJob?.cancel()
        reconnectJob = lifecycleScope.launch {
            reconnectAttempts++
            Log.i(TAG, "Scheduling reconnect attempt $reconnectAttempts/$MAX_RECONNECT_ATTEMPTS in ${RECONNECT_DELAY_MS}ms")
            publishStatus(error = "Reconnecting ($reconnectAttempts/$MAX_RECONNECT_ATTEMPTS)...")
            delay(RECONNECT_DELAY_MS)

            try {
                // VLC teardown/rebuild blocks on network I/O — keep it off
                // the main thread: this is exactly the moment the
                // stream is failing.
                withContext(vlcDispatcher) {
                    releaseResources()
                    initializeVlcPipeline()
                }
                Log.i(TAG, "Reconnect attempt $reconnectAttempts started")
            } catch (e: Exception) {
                Log.e(TAG, "Error during reconnect attempt $reconnectAttempts", e)
                scheduleReconnect()
            }
        }
    }

    private fun releaseResources() {
        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
            Log.d(TAG, "MediaPlayer released")
        } catch (e: Exception) {
            Log.e(TAG, "Error releasing MediaPlayer", e)
        }
        mediaPlayer = null

        try {
            libVLC?.release()
            Log.d(TAG, "LibVLC released")
        } catch (e: Exception) {
            Log.e(TAG, "Error releasing LibVLC", e)
        }
        libVLC = null
    }

    private fun startUptimeTimer() {
        // Initialize bandwidth tracking
        lastBytesRead = 0
        lastBytesTime = System.currentTimeMillis()
        currentBandwidth = 0
        bandwidthSamples = LongArray(BANDWIDTH_WINDOW_SIZE)
        bandwidthSampleIndex = 0
        bandwidthSampleCount = 0
        notificationTickCount = 0
        cachedAddress = addressResolver.resolve()
        ipRefreshTickCount = 0

        uptimeJob = lifecycleScope.launch {
            while (true) {
                delay(1000)
                if (isStreaming) {
                    updateBandwidth()
                    ipRefreshTickCount++
                    if (ipRefreshTickCount >= IP_REFRESH_INTERVAL) {
                        ipRefreshTickCount = 0
                        val resolved = addressResolver.resolve()
                        cachedAddress = resolved
                        // The sout socket keeps its start-time bind; if the
                        // preferred network moved (VPN toggled, Wi-Fi
                        // dropped), the advertised URL is stale until the
                        // user restarts the server.
                        addressStale = boundHost != null && resolved?.ip != boundHost
                    }
                    publishStatus()
                    notificationTickCount++
                    if (notificationTickCount >= NOTIFICATION_UPDATE_INTERVAL) {
                        notificationTickCount = 0
                        val uptimeSeconds = (System.currentTimeMillis() - startTime) / 1000
                        val notificationManager = getSystemService(NotificationManager::class.java)
                        notificationManager.notify(NOTIFICATION_ID, createNotification(uptimeSeconds))
                    }
                }
            }
        }
    }

    /**
     * Updates bandwidth calculation from LibVLC media statistics.
     * Uses readBytes to track incoming UDP stream data.
     */
    private fun updateBandwidth() {
        try {
            val media = mediaPlayer?.media
            val stats = media?.stats
            if (stats != null) {
                val currentBytes = stats.readBytes.toLong()
                val sentBytes = stats.sentBytes.toLong()
                val demuxBytes = stats.demuxReadBytes.toLong()
                val currentTime = System.currentTimeMillis()
                val timeDelta = currentTime - lastBytesTime

                // Use the best available byte counter: readBytes, demuxReadBytes, or sentBytes
                val bestBytes = when {
                    currentBytes > 0 -> currentBytes
                    demuxBytes > 0 -> demuxBytes
                    sentBytes > 0 -> sentBytes
                    else -> 0L
                }

                if (timeDelta > 0 && lastBytesRead > 0 && bestBytes > 0) {
                    val bytesDelta = bestBytes - lastBytesRead
                    if (bytesDelta >= 0) {
                        val instantaneous = (bytesDelta * 1000) / timeDelta
                        bandwidthSamples[bandwidthSampleIndex] = instantaneous
                        bandwidthSampleIndex = (bandwidthSampleIndex + 1) % BANDWIDTH_WINDOW_SIZE
                        if (bandwidthSampleCount < BANDWIDTH_WINDOW_SIZE) bandwidthSampleCount++
                        var sum = 0L
                        for (i in 0 until bandwidthSampleCount) sum += bandwidthSamples[i]
                        currentBandwidth = sum / bandwidthSampleCount
                    }
                }

                lastBytesRead = bestBytes
                lastBytesTime = currentTime

            } else {
                Log.d(TAG, "Stats unavailable: media=${media != null}")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error getting media stats", e)
        }
    }

    private fun stopUptimeTimer() {
        uptimeJob?.cancel()
        uptimeJob = null
    }

    private fun publishStatus(error: String? = null) {
        val uptimeSeconds = if (isStreaming) {
            (System.currentTimeMillis() - startTime) / 1000
        } else {
            0L
        }

        // When the pipeline bound 0.0.0.0 (no address at start), the server
        // listens everywhere, so a network that appears later can be
        // advertised immediately via cachedAddress.
        val advertisedIp = boundHost ?: cachedAddress?.ip
        val networkLabel = if (boundHost != null) boundNetworkLabel else displayLabel(cachedAddress)
        val streamUrl = if (advertisedIp != null && isStreaming) {
            "rtsp://$advertisedIp:$rtspPort${getStreamPath()}"
        } else {
            null
        }

        val udpInputPort = if (isStreaming && StreamSource.protocolOf(inputUrl) == StreamSource.Protocol.UDP) {
            inputUrl.substringAfterLast(":").toIntOrNull()
        } else {
            null
        }

        RtspServerStatusBus.update(
            RtspServerStatus(
                isStreaming = isStreaming,
                streamUrl = streamUrl,
                uptimeSeconds = uptimeSeconds,
                bandwidthBytesPerSec = currentBandwidth,
                errorMessage = error,
                udpInputPort = udpInputPort,
                networkLabel = networkLabel,
                addressStale = addressStale,
            )
        )
    }

    /** Human-readable label for the resolved network, or null when none. */
    private fun displayLabel(address: StreamAddressResolver.StreamAddress?): String? =
        when (address?.transport) {
            null -> null
            StreamAddressResolver.Transport.VPN ->
                address.vpnAppName?.let { getString(R.string.network_label_vpn_named, it) }
                    ?: getString(R.string.network_label_vpn)
            StreamAddressResolver.Transport.WIFI -> getString(R.string.network_label_wifi)
            StreamAddressResolver.Transport.ETHERNET -> getString(R.string.network_label_ethernet)
        }

    override fun onDestroy() {
        stopRtspServer()
        super.onDestroy()
        vlcDispatcher.close()
        Log.d(TAG, "RtspServerService destroyed")
    }
}
