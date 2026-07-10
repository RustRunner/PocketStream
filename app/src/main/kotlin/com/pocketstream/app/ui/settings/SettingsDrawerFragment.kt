package com.pocketstream.app.ui.settings

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.pocketstream.app.PreferencesManager
import com.pocketstream.app.R
import com.pocketstream.app.util.bindAfterTextChanged

/**
 * Settings drawer hosted inside the activity's [androidx.drawerlayout.widget.DrawerLayout].
 *
 * Owns all settings UI: camera input protocol selection, RTSP/UDP input fields,
 * RTSP server enable/port/token, and the About tab. Persists changes via
 * [PreferencesManager] on each interaction (the existing per-keystroke
 * persistence behavior is preserved). When a setting changes that affects the
 * main content area, [Callbacks.onSettingsChanged] is fired so the host
 * activity can re-render the video stream URL and RTSP card state.
 */
class SettingsDrawerFragment : Fragment(R.layout.nav_drawer_settings) {

    /** Implemented by the host activity to react to setting changes that affect main UI. */
    interface Callbacks {
        fun onSettingsChanged()
    }

    companion object {
        private const val TAG = "SettingsDrawerFragment"

        // Common IP-camera RTSP paths. Same set as PocketStream-Desktop's dropdown so
        // users see the same options across platforms. Pair format: (display label, path value).
        private val CAMERA_PATH_PRESETS: List<Pair<String, String>> = listOf(
            "/z3-1.sdp (Z3 Technology)" to "/z3-1.sdp",
            "/z3-2.sdp (Z3 Technology)" to "/z3-2.sdp",
            "/live (Sony / ONVIF)" to "/live",
            "/Streaming/Channels/101 (Hikvision main)" to "/Streaming/Channels/101",
            "/Streaming/Channels/102 (Hikvision sub)" to "/Streaming/Channels/102",
            "/cam/realmonitor?channel=1&subtype=0 (Dahua)" to "/cam/realmonitor?channel=1&subtype=0",
            "/axis-media/media.amp (Axis)" to "/axis-media/media.amp",
        )
    }

    private lateinit var preferencesManager: PreferencesManager
    private var callbacks: Callbacks? = null

    override fun onAttach(context: Context) {
        super.onAttach(context)
        callbacks = context as? Callbacks
            ?: error("Host activity must implement SettingsDrawerFragment.Callbacks")
        preferencesManager = PreferencesManager(context)
    }

    override fun onDetach() {
        callbacks = null
        super.onDetach()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupTabs(view)
        setupCameraInputSection(view)
        setupRtspServerSection(view)
        setupAboutSection(view)
    }

    // ========== Tab navigation ==========

    private fun setupTabs(view: View) {
        val tabSettings = view.findViewById<TextView>(R.id.tabSettings)
        val tabAbout = view.findViewById<TextView>(R.id.tabAbout)
        val settingsScrollView = view.findViewById<ScrollView>(R.id.settingsScrollView)
        val aboutScrollView = view.findViewById<ScrollView>(R.id.aboutScrollView)
        val tabIndicator = view.findViewById<View>(R.id.tabIndicator)

        fun selectTab(isSettings: Boolean) {
            settingsScrollView.visibility = if (isSettings) View.VISIBLE else View.GONE
            aboutScrollView.visibility = if (isSettings) View.GONE else View.VISIBLE
            tabSettings.setTextColor(
                resources.getColor(
                    if (isSettings) R.color.text_primary else R.color.text_tertiary,
                    requireContext().theme,
                )
            )
            tabAbout.setTextColor(
                resources.getColor(
                    if (isSettings) R.color.text_tertiary else R.color.text_primary,
                    requireContext().theme,
                )
            )
            tabIndicator.post {
                val parentWidth = (tabIndicator.parent as View).width
                val halfWidth = parentWidth / 2
                val params = tabIndicator.layoutParams
                params.width = halfWidth
                tabIndicator.layoutParams = params
                tabIndicator.translationX = if (isSettings) 0f else halfWidth.toFloat()
            }
        }

        tabSettings.setOnClickListener { selectTab(true) }
        tabAbout.setOnClickListener { selectTab(false) }
        selectTab(true)
    }

    // ========== Camera input (RTSP/UDP toggle + fields) ==========

    private fun setupCameraInputSection(view: View) {
        val btnProtocolRtsp = view.findViewById<MaterialButton>(R.id.btnProtocolRtsp)
        val btnProtocolUdp = view.findViewById<MaterialButton>(R.id.btnProtocolUdp)
        val rtspInputSection = view.findViewById<LinearLayout>(R.id.rtspInputSection)
        val udpInputSection = view.findViewById<LinearLayout>(R.id.udpInputSection)
        val cameraRtspPortInput = view.findViewById<TextInputEditText>(R.id.cameraRtspPortInput)
        val cameraRtspPathDropdown = view.findViewById<MaterialAutoCompleteTextView>(R.id.cameraRtspPathDropdown)
        val cameraRtspPathCustomLayout = view.findViewById<TextInputLayout>(R.id.cameraRtspPathCustomLayout)
        val cameraRtspPathCustomInput = view.findViewById<TextInputEditText>(R.id.cameraRtspPathCustomInput)
        val cameraUsernameInput = view.findViewById<TextInputEditText>(R.id.cameraUsernameInput)
        val cameraPasswordInput = view.findViewById<TextInputEditText>(R.id.cameraPasswordInput)
        val streamPortInput = view.findViewById<TextInputEditText>(R.id.streamPortInput)

        val accentFill = ColorStateList.valueOf(
            resources.getColor(R.color.accent_faint, requireContext().theme)
        )
        val clearFill = ColorStateList.valueOf(Color.TRANSPARENT)
        val accentColor = resources.getColor(R.color.accent, requireContext().theme)
        val tertiaryColor = resources.getColor(R.color.text_tertiary, requireContext().theme)

        fun selectProtocol(isRtsp: Boolean) {
            val (active, inactive) = if (isRtsp) btnProtocolRtsp to btnProtocolUdp
            else btnProtocolUdp to btnProtocolRtsp
            active.setTextColor(accentColor)
            active.strokeColor = ColorStateList.valueOf(accentColor)
            active.backgroundTintList = accentFill
            inactive.setTextColor(tertiaryColor)
            inactive.strokeColor = ColorStateList.valueOf(tertiaryColor)
            inactive.backgroundTintList = clearFill
            rtspInputSection.visibility = if (isRtsp) View.VISIBLE else View.GONE
            udpInputSection.visibility = if (isRtsp) View.GONE else View.VISIBLE
        }

        // Initialize from preferences
        val isRtsp = preferencesManager.getInputProtocol() == PreferencesManager.InputProtocol.RTSP
        selectProtocol(isRtsp)
        cameraRtspPortInput.setText(preferencesManager.getCameraRtspPort().toString())
        setupCameraRtspPathDropdown(cameraRtspPathDropdown, cameraRtspPathCustomLayout, cameraRtspPathCustomInput)
        cameraUsernameInput.setText(preferencesManager.getCameraUsername())
        cameraPasswordInput.setText(preferencesManager.getCameraPassword())
        streamPortInput.setText(preferencesManager.getStreamPort().toString())

        // Loud failure mode: if the device can't provide encrypted storage,
        // disable credential entry instead of silently storing plaintext.
        if (!preferencesManager.isSecureStorageAvailable) {
            cameraUsernameInput.isEnabled = false
            cameraPasswordInput.isEnabled = false
            Toast.makeText(
                requireContext(),
                getString(R.string.secure_storage_unavailable),
                Toast.LENGTH_LONG,
            ).show()
        }

        // Listeners
        btnProtocolRtsp.setOnClickListener {
            preferencesManager.setInputProtocol(PreferencesManager.InputProtocol.RTSP)
            selectProtocol(true)
            Log.d(TAG, "Input protocol set to: RTSP")
            callbacks?.onSettingsChanged()
        }
        btnProtocolUdp.setOnClickListener {
            preferencesManager.setInputProtocol(PreferencesManager.InputProtocol.UDP)
            selectProtocol(false)
            Log.d(TAG, "Input protocol set to: UDP")
            callbacks?.onSettingsChanged()
        }

        cameraRtspPortInput.bindAfterTextChanged { value ->
            val port = value.toIntOrNull()
            if (port != null && port in 1..65535) {
                preferencesManager.saveCameraRtspPort(port)
                Log.d(TAG, "Camera RTSP port saved: $port")
                callbacks?.onSettingsChanged()
            }
        }

        cameraUsernameInput.bindAfterTextChanged { value ->
            preferencesManager.saveCameraUsername(value)
        }

        cameraPasswordInput.bindAfterTextChanged { value ->
            preferencesManager.saveCameraPassword(value)
        }

        streamPortInput.bindAfterTextChanged { value ->
            val port = value.toIntOrNull()
            if (port != null && port in 1..65535) {
                preferencesManager.saveStreamPort(port)
                Log.d(TAG, "Stream port saved: $port")
                callbacks?.onSettingsChanged()
            }
        }
    }

    /**
     * Wires the RTSP path preset dropdown and the custom-path text input that
     * appears when the user picks "Custom…". Mirrors the PocketStream-Desktop
     * UX: picking a preset saves immediately; the custom field persists on
     * each text change (matching the per-keystroke pattern used elsewhere).
     */
    private fun setupCameraRtspPathDropdown(
        dropdown: MaterialAutoCompleteTextView,
        customLayout: TextInputLayout,
        customInput: TextInputEditText,
    ) {
        val customOption = getString(R.string.camera_rtsp_path_custom_option)
        val labels = CAMERA_PATH_PRESETS.map { it.first } + customOption
        dropdown.setAdapter(
            ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, labels)
        )

        // Reflect the persisted path: a known preset selects its row and hides the
        // custom field; anything else falls back to Custom… with the value populated.
        val currentPath = preferencesManager.getCameraRtspPath()
        val matchingPreset = CAMERA_PATH_PRESETS.firstOrNull { it.second == currentPath }
        if (matchingPreset != null) {
            dropdown.setText(matchingPreset.first, false)
            customLayout.visibility = View.GONE
        } else {
            dropdown.setText(customOption, false)
            customLayout.visibility = View.VISIBLE
            customInput.setText(currentPath)
        }

        dropdown.setOnItemClickListener { _, _, position, _ ->
            val isCustom = position == CAMERA_PATH_PRESETS.size
            if (isCustom) {
                customLayout.visibility = View.VISIBLE
                customInput.requestFocus()
                // Don't save yet — wait for the user to type something.
            } else {
                customLayout.visibility = View.GONE
                val path = CAMERA_PATH_PRESETS[position].second
                preferencesManager.saveCameraRtspPath(path)
                Log.d(TAG, "Camera RTSP path preset selected: $path")
                callbacks?.onSettingsChanged()
            }
        }

        customInput.bindAfterTextChanged { value ->
            if (value.isNotBlank()) {
                preferencesManager.saveCameraRtspPath(value)
                Log.d(TAG, "Camera RTSP path saved: $value")
                callbacks?.onSettingsChanged()
            }
        }
    }

    // ========== RTSP Server (output) ==========

    private fun setupRtspServerSection(view: View) {
        val rtspEnableSwitch = view.findViewById<SwitchMaterial>(R.id.rtspEnableSwitch)
        val rtspPortInput = view.findViewById<TextInputEditText>(R.id.rtspPortInput)
        val rtspTokenValue = view.findViewById<TextView>(R.id.rtspTokenValue)
        val regenerateTokenButton = view.findViewById<MaterialButton>(R.id.regenerateTokenButton)

        rtspEnableSwitch.isChecked = preferencesManager.isRtspEnabled()
        rtspPortInput.setText(preferencesManager.getRtspPort().toString())
        rtspTokenValue.text = "Stream Token: ${preferencesManager.getRtspToken()}"

        rtspEnableSwitch.setOnCheckedChangeListener { _, isChecked ->
            preferencesManager.setRtspEnabled(isChecked)
            Log.d(TAG, "RTSP server enabled: $isChecked")
            callbacks?.onSettingsChanged()
        }

        rtspPortInput.bindAfterTextChanged { value ->
            val port = value.toIntOrNull()
            if (port != null && port in 1..65535) {
                preferencesManager.saveRtspPort(port)
                Log.d(TAG, "RTSP port saved: $port")
            }
        }

        regenerateTokenButton.setOnClickListener {
            val newToken = preferencesManager.regenerateRtspToken()
            rtspTokenValue.text = "Stream Token: $newToken"
            Toast.makeText(
                requireContext(),
                getString(R.string.rtsp_token_regenerated),
                Toast.LENGTH_LONG,
            ).show()
            Log.d(TAG, "RTSP token regenerated")
        }
    }

    // ========== About ==========

    private fun setupAboutSection(view: View) {
        val versionText = view.findViewById<TextView>(R.id.aboutVersionText)
        val versionName = try {
            requireContext().packageManager
                .getPackageInfo(requireContext().packageName, 0)
                .versionName ?: "1.0"
        } catch (e: PackageManager.NameNotFoundException) {
            "1.0"
        }
        versionText.text = getString(R.string.about_app_version, versionName)

        view.findViewById<MaterialButton>(R.id.viewLicensesButton).setOnClickListener {
            showLicensesDialog()
        }
    }

    private fun showLicensesDialog() {
        val licenseText = """
            |PocketStream is open source software licensed under the GPL License.
            |
            |THIRD-PARTY LIBRARIES:
            |
            |LibVLC for Android
            |License: LGPL-2.1+
            |https://www.videolan.org/vlc/libvlc.html
            |
            |AndroidX Libraries
            |License: Apache 2.0
            |
            |Google Material Design
            |License: Apache 2.0
            |
            |Kotlin Coroutines
            |License: Apache 2.0
            |
            |ZXing ("Zebra Crossing") Core
            |License: Apache 2.0
            |https://github.com/zxing/zxing
            |
            |Full license details available at:
            |https://github.com/RustRunner/PocketStream
        """.trimMargin()

        AlertDialog.Builder(requireContext())
            .setTitle(getString(R.string.about_view_licenses))
            .setMessage(licenseText)
            .setPositiveButton("OK") { dialog, _ -> dialog.dismiss() }
            .show()
    }
}
