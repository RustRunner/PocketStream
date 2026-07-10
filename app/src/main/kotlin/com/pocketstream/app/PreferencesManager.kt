package com.pocketstream.app

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.pocketstream.app.stream.StreamSource

/**
 * Manages app preferences using SharedPreferences.
 * Handles persistent storage for video stream settings and re-streaming configuration.
 * Sensitive data (credentials) are stored using EncryptedSharedPreferences.
 */
class PreferencesManager(context: Context) {

    enum class InputProtocol {
        RTSP, UDP
    }

    companion object {
        private const val TAG = "PreferencesManager"
        private const val PREFS_NAME = "pocket_stream_prefs"
        private const val SECURE_PREFS_NAME = "pocket_stream_secure_prefs"

        // Camera input protocol
        private const val KEY_INPUT_PROTOCOL = "input_protocol"

        // Stream input settings (UDP)
        private const val KEY_STREAM_PORT = "stream_port"
        private const val DEFAULT_STREAM_PORT = 8600

        // Camera RTSP input settings
        private const val KEY_CAMERA_RTSP_PORT = "camera_rtsp_port"
        private const val DEFAULT_CAMERA_RTSP_PORT = 554
        private const val KEY_CAMERA_RTSP_PATH = "camera_rtsp_path"
        private const val DEFAULT_CAMERA_RTSP_PATH = "/live"
        private const val KEY_CAMERA_USERNAME = "camera_username"
        private const val KEY_CAMERA_PASSWORD = "camera_password"

        // RTSP server settings (output re-stream)
        private const val KEY_RTSP_ENABLED = "rtsp_enabled"
        private const val KEY_RTSP_PORT = "rtsp_port"
        private const val KEY_RTSP_TOKEN = "rtsp_token"
        private const val DEFAULT_RTSP_PORT = 8554
        private const val TOKEN_LENGTH = 16

        // Process-lifetime token used when secure storage is unavailable, so
        // the settings display and the running server still agree on one
        // token. Companion-level because multiple PreferencesManager
        // instances exist (activity + settings fragment).
        @Volatile
        private var inMemoryToken: String? = null
    }

    // Regular preferences for non-sensitive settings
    private val sharedPreferences: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // Encrypted preferences for sensitive data (credentials). Null when the
    // device cannot provide encrypted storage — credential saving is then
    // disabled entirely rather than silently downgrading passwords to
    // plaintext SharedPreferences.
    private val securePreferences: SharedPreferences? = try {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        EncryptedSharedPreferences.create(
            context,
            SECURE_PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (e: Exception) {
        Log.e(TAG, "Encrypted preferences unavailable — credential saving disabled", e)
        null
    }

    /**
     * False when EncryptedSharedPreferences could not be created. The UI uses
     * this to disable credential inputs and warn the user instead of storing
     * secrets in plaintext.
     */
    val isSecureStorageAvailable: Boolean
        get() = securePreferences != null

    /**
     * Gets the saved stream port.
     * @return The saved port number, or default 8600 if not set.
     */
    fun getStreamPort(): Int {
        return sharedPreferences.getInt(KEY_STREAM_PORT, DEFAULT_STREAM_PORT)
    }

    /**
     * Saves the stream port to persistent storage.
     * @param port The port number to save (typically 1-65535).
     */
    fun saveStreamPort(port: Int) {
        sharedPreferences.edit().putInt(KEY_STREAM_PORT, port).apply()
    }

    // ========== Camera Input Protocol ==========

    fun getInputProtocol(): InputProtocol {
        val value = sharedPreferences.getString(KEY_INPUT_PROTOCOL, InputProtocol.RTSP.name)
        return try {
            InputProtocol.valueOf(value ?: InputProtocol.RTSP.name)
        } catch (e: IllegalArgumentException) {
            InputProtocol.RTSP
        }
    }

    fun setInputProtocol(protocol: InputProtocol) {
        sharedPreferences.edit().putString(KEY_INPUT_PROTOCOL, protocol.name).apply()
    }

    // ========== Camera RTSP Input Settings ==========

    fun getCameraRtspPort(): Int {
        return sharedPreferences.getInt(KEY_CAMERA_RTSP_PORT, DEFAULT_CAMERA_RTSP_PORT)
    }

    fun saveCameraRtspPort(port: Int) {
        sharedPreferences.edit().putInt(KEY_CAMERA_RTSP_PORT, port).apply()
    }

    fun getCameraRtspPath(): String {
        return sharedPreferences.getString(KEY_CAMERA_RTSP_PATH, DEFAULT_CAMERA_RTSP_PATH) ?: DEFAULT_CAMERA_RTSP_PATH
    }

    fun saveCameraRtspPath(path: String) {
        sharedPreferences.edit().putString(KEY_CAMERA_RTSP_PATH, path).apply()
    }

    fun getCameraUsername(): String {
        return securePreferences?.getString(KEY_CAMERA_USERNAME, "") ?: ""
    }

    fun saveCameraUsername(username: String) {
        val prefs = securePreferences ?: run {
            Log.w(TAG, "Secure storage unavailable — refusing to save camera username")
            return
        }
        prefs.edit().putString(KEY_CAMERA_USERNAME, username).apply()
    }

    fun getCameraPassword(): String {
        return securePreferences?.getString(KEY_CAMERA_PASSWORD, "") ?: ""
    }

    fun saveCameraPassword(password: String) {
        val prefs = securePreferences ?: run {
            Log.w(TAG, "Secure storage unavailable — refusing to save camera password")
            return
        }
        prefs.edit().putString(KEY_CAMERA_PASSWORD, password).apply()
    }

    /**
     * Builds a typed [StreamSource.Rtsp] for the camera using current settings.
     * Callers use `.toUrl()` for VLC and `.toDisplayUrl()` for the UI.
     */
    fun buildCameraRtspSource(cameraIp: String): StreamSource.Rtsp =
        StreamSource.Rtsp(
            host = cameraIp,
            port = getCameraRtspPort(),
            path = getCameraRtspPath(),
            username = getCameraUsername().takeIf { it.isNotBlank() },
            password = getCameraPassword().takeIf { it.isNotBlank() },
        )

    // ========== RTSP Server Settings (Output Re-stream) ==========

    /**
     * Checks if RTSP server is enabled.
     * @return true if RTSP server is enabled, false otherwise (default: false).
     */
    fun isRtspEnabled(): Boolean {
        return sharedPreferences.getBoolean(KEY_RTSP_ENABLED, false)
    }

    /**
     * Enables or disables RTSP server.
     * @param enabled true to enable, false to disable.
     */
    fun setRtspEnabled(enabled: Boolean) {
        sharedPreferences.edit().putBoolean(KEY_RTSP_ENABLED, enabled).apply()
    }

    /**
     * Gets the RTSP server port.
     * @return The saved port number, or default 8554 if not set.
     */
    fun getRtspPort(): Int {
        return sharedPreferences.getInt(KEY_RTSP_PORT, DEFAULT_RTSP_PORT)
    }

    /**
     * Saves the RTSP server port.
     * @param port The port number to save (typically 1-65535).
     */
    fun saveRtspPort(port: Int) {
        sharedPreferences.edit().putInt(KEY_RTSP_PORT, port).apply()
    }

    /**
     * Gets the RTSP stream token for URL-based authentication.
     * If no token exists, generates and saves a new one.
     * Stored in encrypted preferences.
     * @return The stream token (16 character hex string).
     */
    fun getRtspToken(): String {
        val prefs = securePreferences
            ?: return inMemoryToken ?: generateToken().also { inMemoryToken = it }
        var token = prefs.getString(KEY_RTSP_TOKEN, "") ?: ""
        if (token.isBlank()) {
            token = generateToken()
            saveRtspToken(token)
        }
        return token
    }

    /**
     * Saves the RTSP stream token.
     * Stored in encrypted preferences; held in memory for the life of the
     * process when secure storage is unavailable.
     * @param token The token to save.
     */
    fun saveRtspToken(token: String) {
        val prefs = securePreferences ?: run {
            inMemoryToken = token
            return
        }
        prefs.edit().putString(KEY_RTSP_TOKEN, token).apply()
    }

    /**
     * Generates a new random RTSP stream token and saves it.
     * @return The newly generated token.
     */
    fun regenerateRtspToken(): String {
        val token = generateToken()
        saveRtspToken(token)
        Log.d(TAG, "Generated new RTSP token")
        return token
    }

    /**
     * Generates a random hex token.
     */
    private fun generateToken(): String {
        val bytes = ByteArray(TOKEN_LENGTH / 2)
        java.security.SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

}
