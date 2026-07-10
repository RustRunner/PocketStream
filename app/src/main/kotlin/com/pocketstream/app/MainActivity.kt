package com.pocketstream.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.MenuItem
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.pocketstream.app.databinding.ActivityMainBinding
import com.pocketstream.app.databinding.DialogQrCodeBinding
import com.pocketstream.app.manager.TetheringManager
import com.pocketstream.app.network.NetworkInterfaceScanner
import com.pocketstream.app.network.NetworkScanner
import com.pocketstream.app.server.RtspServerStatus
import com.pocketstream.app.stream.StreamSource
import com.pocketstream.app.ui.MainViewModel
import com.pocketstream.app.ui.settings.SettingsDrawerFragment
import com.pocketstream.app.util.TimeUtils
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity(), SettingsDrawerFragment.Callbacks {

    companion object {
        private const val TAG = "MainActivity"
        const val EXTRA_STREAM_URL = "extra_stream_url"
        private const val QR_BITMAP_SIZE_PX = 768
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var preferencesManager: PreferencesManager
    private lateinit var drawerLayout: DrawerLayout

    private val viewModel: MainViewModel by viewModels {
        val interfaceScanner = NetworkInterfaceScanner()
        MainViewModel.Factory(
            TetheringManager(interfaceScanner),
            interfaceScanner,
            NetworkScanner(),
        )
    }

    // Notification permission launcher
    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            Log.d(TAG, "Notification permission granted")
        } else {
            Log.w(TAG, "Notification permission denied")
            Toast.makeText(this, "Notification permission required for RTSP server", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        preferencesManager = PreferencesManager(this)

        // Setup toolbar with centered icon + title
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayShowTitleEnabled(false)

        // Drawer is hosted by SettingsDrawerFragment via FragmentContainerView in the layout.
        drawerLayout = binding.drawerLayout
        setupDrawerBackPress()

        // Setup UI
        setupTetheringSection()
        setupConnectionSection()
        setupDeviceLoginSection()
        setupVideoStreamSection()
        setupRtspServerSection()

        observeViewModelState()

        // Request notification permission for Android 13+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        // Check initial tethering state
        viewModel.refreshTetheringState()
    }

    private fun observeViewModelState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.tetheringActive.collect(::renderTethering) }
                launch { viewModel.scanState.collect(::renderScan) }
                launch { viewModel.rtspServerStatus.collect(::renderRtspStatus) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Re-check tethering each time we come back; observer updates UI.
        viewModel.refreshTetheringState()
        updateVideoStreamUrl()
        updateRtspCardState()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Detected/phone IPs survive rotation via MainViewModel — no manual save needed.
    }

    private fun setupTetheringSection() {
        // Refresh button to restart the app if something stalls.
        binding.refreshButton.setOnClickListener {
            Log.d(TAG, "Refresh button clicked - recreating activity")
            recreate()
        }
    }

    private fun setupConnectionSection() {
        binding.scanButton.setOnClickListener { viewModel.connectToDevice() }
    }

    private fun setupDeviceLoginSection() {
        binding.browserButton.setOnClickListener { launchBrowser() }
    }

    // ========== Renderers (collected from MainViewModel) ==========

    private fun renderTethering(active: Boolean) {
        if (active) {
            binding.tetheringStatus.text = getString(R.string.tethering_connected)
            binding.tetheringStatusIcon.visibility = View.VISIBLE
        } else {
            binding.tetheringStatus.text = getString(R.string.tethering_disconnected)
            binding.tetheringStatusIcon.visibility = View.GONE
        }
        // The scan-button enable state is owned by renderScan, which reads
        // tetheringActive when transitioning to/from Idle.
        if (viewModel.scanState.value is MainViewModel.ScanState.Idle) {
            binding.scanButton.isEnabled = active
        }
    }

    private fun renderScan(state: MainViewModel.ScanState) {
        when (state) {
            is MainViewModel.ScanState.Idle -> {
                binding.scanProgressBar.visibility = View.GONE
                binding.scanResultText.text = getString(R.string.connect_idle)
                binding.scanResultText.setTextColor(getColor(R.color.text_secondary))
                binding.targetIp.text = getString(R.string.no_target_ip)
                binding.videoStreamUrl.text = getString(R.string.stream_ip_not_detected)
                binding.videoStreamStatusIcon.visibility = View.GONE
                binding.browserButton.isEnabled = false
                binding.launchStreamButton.isEnabled = false
                binding.scanButton.isEnabled = viewModel.tetheringActive.value
                updateRtspCardState()
            }
            is MainViewModel.ScanState.InProgress -> {
                binding.scanButton.isEnabled = false
                binding.scanProgressBar.visibility = View.VISIBLE
                binding.scanProgressBar.progress = state.percent
                binding.scanResultText.text = getString(R.string.connect_in_progress)
                binding.scanResultText.setTextColor(getColor(R.color.text_secondary))
            }
            is MainViewModel.ScanState.Success -> {
                binding.scanButton.isEnabled = true
                binding.scanProgressBar.visibility = View.GONE
                binding.scanResultText.text = getString(R.string.connect_success)
                binding.scanResultText.setTextColor(getColor(R.color.success))
                binding.browserButton.isEnabled = true
                binding.targetIp.text = state.detectedIp
                updateVideoStreamUrl()
                updateRtspCardState()
                Toast.makeText(this, getString(R.string.connect_success), Toast.LENGTH_SHORT).show()
            }
            is MainViewModel.ScanState.NoDevices -> {
                binding.scanButton.isEnabled = true
                binding.scanProgressBar.visibility = View.GONE
                binding.scanResultText.text = getString(R.string.connect_no_devices)
                binding.scanResultText.setTextColor(getColor(R.color.warning))
                Toast.makeText(this, R.string.error_no_devices, Toast.LENGTH_LONG).show()
            }
            is MainViewModel.ScanState.Error -> {
                binding.scanButton.isEnabled = true
                binding.scanProgressBar.visibility = View.GONE
                binding.scanResultText.text = getString(R.string.connect_failed)
                binding.scanResultText.setTextColor(getColor(R.color.error))
                val (title, message) = formatScanError(state)
                showErrorDialog(title, message)
            }
        }
    }

    private fun formatScanError(state: MainViewModel.ScanState.Error): Pair<String, String> {
        val detail = state.detail ?: getString(R.string.error_detail_unknown)
        return when (state.kind) {
            MainViewModel.ScanErrorKind.NoTetheringInterface,
            MainViewModel.ScanErrorKind.NoSubnet ->
                getString(R.string.error_title_connection) to getString(R.string.error_tethering_check_settings)
            MainViewModel.ScanErrorKind.DnsResolution ->
                getString(R.string.error_title_connection) to getString(R.string.error_dns_resolution, detail)
            MainViewModel.ScanErrorKind.NetworkIo ->
                getString(R.string.error_title_connection) to getString(R.string.error_network_io, detail)
            MainViewModel.ScanErrorKind.PermissionDenied ->
                getString(R.string.error_title_permission) to getString(R.string.error_permission_denied, detail)
            MainViewModel.ScanErrorKind.Unknown ->
                getString(R.string.error_title_connection) to getString(R.string.error_scan_exception, detail)
        }
    }

    private fun renderRtspStatus(status: RtspServerStatus) {
        if (status.isStreaming) {
            binding.launchRtspButton.text = getString(R.string.stop_rtsp)
            binding.rtspUrlValue.text = status.streamUrl ?: "Starting..."
            binding.qrRtspUrlButton.isEnabled = status.streamUrl != null
            binding.rtspCredentialsValue.text = getString(R.string.rtsp_auth_active)
            binding.rtspUptimeValue.text = TimeUtils.formatUptime(status.uptimeSeconds)
            binding.rtspBandwidthValue.text = formatBandwidth(status.bandwidthBytesPerSec)
            when {
                status.addressStale -> {
                    binding.rtspNetworkValue.text = getString(R.string.rtsp_network_changed)
                    binding.rtspNetworkValue.setTextColor(ContextCompat.getColor(this, R.color.warning))
                    binding.rtspNetworkValue.visibility = View.VISIBLE
                }
                status.networkLabel != null -> {
                    binding.rtspNetworkValue.text = getString(R.string.rtsp_via_network, status.networkLabel)
                    binding.rtspNetworkValue.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
                    binding.rtspNetworkValue.visibility = View.VISIBLE
                }
                else -> binding.rtspNetworkValue.visibility = View.GONE
            }
        } else {
            binding.launchRtspButton.text = getString(R.string.launch_rtsp)
            binding.rtspUrlValue.text = if (preferencesManager.isRtspEnabled()) {
                getString(R.string.rtsp_not_streaming)
            } else {
                getString(R.string.rtsp_url_not_available)
            }
            binding.qrRtspUrlButton.isEnabled = false
            binding.rtspCredentialsValue.text = getString(R.string.rtsp_auth_configured)
            binding.rtspUptimeValue.text = getString(R.string.rtsp_uptime_default)
            binding.rtspBandwidthValue.text = getString(R.string.rtsp_bandwidth_default)
            binding.rtspNetworkValue.visibility = View.GONE
        }
        if (status.errorMessage != null) {
            Toast.makeText(this, getString(R.string.rtsp_error, status.errorMessage), Toast.LENGTH_LONG).show()
        }
    }

    /**
     * Launches the device browser to the detected IP address.
     */
    private fun launchBrowser() {
        val detectedIp = viewModel.detectedIp
        if (detectedIp == null) {
            Log.w(TAG, "Attempted to launch browser without target IP")
            showErrorDialog("Browser Launch Error", getString(R.string.error_no_target_ip))
            return
        }

        Log.d(TAG, "Launching browser to http://$detectedIp")

        // Create intent to open URL in browser - force HTTP for local device
        val url = "http://$detectedIp"
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            // Try to prevent HTTPS auto-upgrade by explicitly setting package to browser
            // This helps with Chrome's HTTPS-first mode
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra("com.android.browser.application_id", packageName)
        }

        try {
            startActivity(intent)

            Log.i(TAG, "Browser launched successfully to $url")
            Toast.makeText(
                this,
                "Opening browser to $detectedIp",
                Toast.LENGTH_SHORT
            ).show()
        } catch (e: Exception) {
            Log.e(TAG, "Error launching browser", e)

            showErrorDialog("Browser Error", "Cannot open browser: ${e.message}")
        }
    }

    /**
     * Shows an error dialog to the user with detailed information.
     */
    private fun showErrorDialog(title: String, message: String) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("OK") { dialog, _ ->
                dialog.dismiss()
            }
            .setIcon(android.R.drawable.ic_dialog_alert)
            .show()
    }

    // ========== Video Streaming Section ==========

    /**
     * Sets up the video streaming section UI and event handlers.
     */
    private fun setupVideoStreamSection() {
        // Launch stream button - launches directly to fullscreen
        binding.launchStreamButton.setOnClickListener { launchFullscreenVideo() }
    }

    /**
     * Updates the video stream URL display when IP changes.
     * Shows camera RTSP URL (without credentials) for RTSP mode, or phone IP for UDP mode.
     */
    private fun updateVideoStreamUrl() {
        val isRtsp = preferencesManager.getInputProtocol() == PreferencesManager.InputProtocol.RTSP
        val detectedIp = viewModel.detectedIp
        val phoneIp = viewModel.phoneIp

        if (isRtsp) {
            binding.videoStreamDescription.text = getString(R.string.video_stream_description_rtsp)
            binding.phoneIpLabel.text = getString(R.string.stream_url_label_rtsp)
            if (detectedIp != null) {
                binding.videoStreamUrl.text =
                    preferencesManager.buildCameraRtspSource(detectedIp).toDisplayUrl()
                binding.launchStreamButton.isEnabled = true
            } else {
                binding.videoStreamUrl.text = getString(R.string.stream_ip_not_detected)
                binding.launchStreamButton.isEnabled = false
            }
        } else {
            binding.videoStreamDescription.text = getString(R.string.video_stream_description)
            binding.phoneIpLabel.text = getString(R.string.stream_url_label_udp)
            if (phoneIp != null) {
                binding.videoStreamUrl.text = phoneIp
                binding.launchStreamButton.isEnabled = true
            } else {
                binding.videoStreamUrl.text = getString(R.string.stream_ip_not_detected)
                binding.launchStreamButton.isEnabled = false
            }
        }
    }

    // ========== RTSP Server Section ==========

    /**
     * Sets up the RTSP Server card UI and event handlers.
     */
    private fun setupRtspServerSection() {
        // Set up button click handler
        binding.launchRtspButton.setOnClickListener {
            toggleRtspServer()
        }

        // QR button pops the scannable stream URL; tapping the URL text
        // itself copies it to the clipboard.
        binding.qrRtspUrlButton.setOnClickListener {
            showQrCodeDialog()
        }
        binding.rtspUrlValue.setOnClickListener {
            copyRtspUrlToClipboard()
        }

        // Initialize card state based on settings
        updateRtspCardState()
    }

    /**
     * Shows a modal with a large QR code of the current stream URL, scannable
     * by another phone (VLC registers the rtsp: scheme, so most scanner apps
     * offer to open it directly).
     */
    private fun showQrCodeDialog() {
        val url = viewModel.rtspServerStatus.value.streamUrl ?: return

        val dialogBinding = DialogQrCodeBinding.inflate(layoutInflater)
        dialogBinding.qrCodeImage.setImageBitmap(generateQrBitmap(url, QR_BITMAP_SIZE_PX))
        dialogBinding.qrCodeUrl.text = url

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.qr_dialog_title))
            .setView(dialogBinding.root)
            .setPositiveButton("OK") { dialog, _ -> dialog.dismiss() }
            .show()
    }

    /**
     * Renders [content] as a black-on-white QR bitmap. White background is
     * required — camera scanners struggle with dark-theme quiet zones.
     */
    private fun generateQrBitmap(content: String, sizePx: Int): Bitmap {
        val matrix = QRCodeWriter().encode(
            content,
            BarcodeFormat.QR_CODE,
            sizePx,
            sizePx,
            mapOf(EncodeHintType.MARGIN to 1),
        )
        val pixels = IntArray(sizePx * sizePx)
        for (y in 0 until sizePx) {
            val offset = y * sizePx
            for (x in 0 until sizePx) {
                pixels[offset + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
            }
        }
        return Bitmap.createBitmap(pixels, sizePx, sizePx, Bitmap.Config.RGB_565)
    }

    /**
     * Updates the RTSP Server card state based on settings and connection status.
     * - Tile is at full brightness when enabled in settings
     * - Button is only enabled when:
     *   1. RTSP server is enabled in settings, AND
     *   2. A camera connection has been established (viewModel.detectedIp is set)
     */
    private fun updateRtspCardState() {
        val isEnabledInSettings = preferencesManager.isRtspEnabled()
        val hasConnection = viewModel.detectedIp != null
        val isStreaming = viewModel.rtspServerStatus.value.isStreaming

        // Button is only enabled when all conditions are met
        val canStartRtsp = isEnabledInSettings && hasConnection
        binding.launchRtspButton.isEnabled = canStartRtsp
        binding.qrRtspUrlButton.isEnabled = canStartRtsp && isStreaming

        // Update URL and values based on settings
        if (!isEnabledInSettings) {
            binding.rtspUrlValue.text = getString(R.string.rtsp_url_not_available)
            binding.rtspUptimeValue.text = getString(R.string.rtsp_uptime_default)
            binding.rtspBandwidthValue.text = getString(R.string.rtsp_bandwidth_default)
        } else if (!hasConnection && !isStreaming) {
            // Enabled in settings but no connection yet
            binding.rtspUrlValue.text = getString(R.string.rtsp_connect_first)
            binding.rtspUptimeValue.text = getString(R.string.rtsp_uptime_default)
            binding.rtspBandwidthValue.text = getString(R.string.rtsp_bandwidth_default)
        }

        // Set alpha on tile content only when disabled in settings
        // When enabled in settings, tile is full brightness even if button is disabled
        val alpha = if (isEnabledInSettings || isStreaming) 1.0f else 0.5f
        binding.rtspServerTitle.alpha = alpha
        binding.rtspServerDescription.alpha = alpha
        binding.rtspUrlLabel.alpha = alpha
        binding.rtspUrlValue.alpha = alpha
        binding.rtspCredentialsLabel.alpha = alpha
        binding.rtspCredentialsValue.alpha = alpha
        binding.rtspUptimeLabel.alpha = alpha
        binding.rtspUptimeValue.alpha = alpha
        binding.rtspBandwidthLabel.alpha = alpha
        binding.rtspBandwidthValue.alpha = alpha
    }

    /**
     * Toggles the RTSP server on/off.
     */
    private fun toggleRtspServer() {
        if (!preferencesManager.isRtspEnabled()) {
            Toast.makeText(this, getString(R.string.rtsp_disabled), Toast.LENGTH_SHORT).show()
            return
        }

        if (viewModel.rtspServerStatus.value.isStreaming) {
            stopRtspServerService()
        } else {
            startRtspServerService()
        }
    }

    /**
     * Starts the RTSP server foreground service.
     * Passes the full input URL (RTSP or UDP) based on selected protocol.
     */
    private fun startRtspServerService() {
        val isRtsp = preferencesManager.getInputProtocol() == PreferencesManager.InputProtocol.RTSP
        val detectedIp = viewModel.detectedIp
        val source: StreamSource = if (isRtsp && detectedIp != null) {
            preferencesManager.buildCameraRtspSource(detectedIp)
        } else {
            StreamSource.Udp(preferencesManager.getStreamPort())
        }
        val inputUrl = source.toUrl()

        val rtspPort = preferencesManager.getRtspPort()
        val token = preferencesManager.getRtspToken()

        Log.d(TAG, "Starting RtspServerService: input=${source.toDisplayUrl()}, RTSP=$rtspPort, token=${if (token.isNotBlank()) "enabled" else "disabled"}")

        val intent = Intent(this, RtspServerService::class.java).apply {
            action = RtspServerService.ACTION_START
            putExtra(RtspServerService.EXTRA_INPUT_URL, inputUrl)
            putExtra(RtspServerService.EXTRA_RTSP_PORT, rtspPort)
            putExtra(RtspServerService.EXTRA_TOKEN, token)
        }

        startForegroundService(intent)
    }

    /**
     * Stops the RTSP server foreground service.
     */
    private fun stopRtspServerService() {
        Log.d(TAG, "Stopping RtspServerService")

        val intent = Intent(this, RtspServerService::class.java).apply {
            action = RtspServerService.ACTION_STOP
        }
        startService(intent)
    }

    /**
     * Formats bandwidth in auto-scaled units (kb/s or Mbps).
     * Converts bytes/sec to kilobits/sec (network standard).
     */
    private fun formatBandwidth(bytesPerSec: Long): String {
        val bitsPerSec = bytesPerSec * 8
        return when {
            bitsPerSec <= 0 -> "0 kb/s"
            bitsPerSec < 1_000_000 -> {
                // Show in kb/s (kilobits)
                val kbps = bitsPerSec / 1000.0
                String.format("%.0f kb/s", kbps)
            }
            else -> {
                // Show in Mbps (megabits)
                val mbps = bitsPerSec / 1_000_000.0
                String.format("%.1f Mbps", mbps)
            }
        }
    }

    /**
     * Copies the RTSP URL to clipboard.
     */
    private fun copyRtspUrlToClipboard() {
        val url = viewModel.rtspServerStatus.value.streamUrl ?: return

        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("RTSP URL", url)
        clipboard.setPrimaryClip(clip)

        Toast.makeText(
            this,
            getString(R.string.rtsp_url_copied),
            Toast.LENGTH_SHORT
        ).show()

        Log.d(TAG, "RTSP URL copied to clipboard")
    }

    /**
     * Launches fullscreen video activity directly.
     * Builds URL based on selected input protocol (RTSP or UDP).
     */
    private fun launchFullscreenVideo() {
        val isRtsp = preferencesManager.getInputProtocol() == PreferencesManager.InputProtocol.RTSP

        val source: StreamSource = if (isRtsp) {
            val detectedIp = viewModel.detectedIp
            if (detectedIp == null) {
                Toast.makeText(this, getString(R.string.error_scan_first), Toast.LENGTH_SHORT).show()
                return
            }
            preferencesManager.buildCameraRtspSource(detectedIp)
        } else {
            if (viewModel.phoneIp == null) {
                Toast.makeText(this, getString(R.string.error_scan_first), Toast.LENGTH_SHORT).show()
                return
            }
            val udpPort = preferencesManager.getStreamPort()
            // Two LibVLC instances cannot share one UDP listener port. If the
            // re-stream server is already consuming this port, block Live
            // View instead of producing undefined packet delivery.
            if (viewModel.rtspServerStatus.value.udpInputPort == udpPort) {
                Toast.makeText(this, getString(R.string.error_udp_port_busy, udpPort), Toast.LENGTH_LONG).show()
                return
            }
            StreamSource.Udp(udpPort)
        }

        val intent = Intent(this, FullscreenVideoActivity::class.java).apply {
            putExtra(EXTRA_STREAM_URL, source.toUrl())
        }
        startActivity(intent)
    }

    // Screenshot and recording functions removed - now handled in fullscreen activity

    override fun onCreateOptionsMenu(menu: android.view.Menu?): Boolean {
        menuInflater.inflate(R.menu.main_menu, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_settings -> {
                // Toggle settings drawer
                if (drawerLayout.isDrawerOpen(GravityCompat.START)) {
                    drawerLayout.closeDrawer(GravityCompat.START)
                } else {
                    drawerLayout.openDrawer(GravityCompat.START)
                }
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    /**
     * Routes back-press to close the drawer first when it's open, otherwise
     * defers to the default dispatcher.
     */
    private fun setupDrawerBackPress() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (drawerLayout.isDrawerOpen(GravityCompat.START)) {
                    drawerLayout.closeDrawer(GravityCompat.START)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    /** Implements [SettingsDrawerFragment.Callbacks]. */
    override fun onSettingsChanged() {
        updateVideoStreamUrl()
        updateRtspCardState()
    }

    // NOTE: no onDestroy override. The RTSP server is a foreground service and
    // must survive activity destruction (back-press, split-screen, config
    // changes) — that is its entire purpose. It is stopped explicitly via the
    // STOP SERVER button or the notification's Stop action.
}

