package com.pocketstream.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Round-trip tests for [PreferencesManager] against real SharedPreferences
 * under Robolectric. These invoke the actual class under test — replacing
 * the previous suite that only asserted local variables against themselves.
 *
 * EncryptedSharedPreferences depends on AndroidKeyStore, which Robolectric
 * does not provide, so these tests also exercise the loud-failure path:
 * credential saving must be disabled (never silently stored in plaintext).
 */
@RunWith(RobolectricTestRunner::class)
class PreferencesManagerTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun manager() = PreferencesManager(context)

    // ========== Non-sensitive settings: real round trips ==========

    @Test
    fun `stream port defaults to 8600 and round-trips`() {
        assertEquals(8600, manager().getStreamPort())
        manager().saveStreamPort(9000)
        // New instance must read the persisted value.
        assertEquals(9000, manager().getStreamPort())
    }

    @Test
    fun `input protocol defaults to RTSP and round-trips`() {
        assertEquals(PreferencesManager.InputProtocol.RTSP, manager().getInputProtocol())
        manager().setInputProtocol(PreferencesManager.InputProtocol.UDP)
        assertEquals(PreferencesManager.InputProtocol.UDP, manager().getInputProtocol())
    }

    @Test
    fun `camera rtsp port and path round-trip`() {
        val m = manager()
        assertEquals(554, m.getCameraRtspPort())
        assertEquals("/live", m.getCameraRtspPath())

        m.saveCameraRtspPort(8554)
        m.saveCameraRtspPath("/Streaming/Channels/101")

        assertEquals(8554, manager().getCameraRtspPort())
        assertEquals("/Streaming/Channels/101", manager().getCameraRtspPath())
    }

    @Test
    fun `rtsp server enabled and port round-trip`() {
        val m = manager()
        assertFalse(m.isRtspEnabled())
        assertEquals(8554, m.getRtspPort())

        m.setRtspEnabled(true)
        m.saveRtspPort(8555)

        assertTrue(manager().isRtspEnabled())
        assertEquals(8555, manager().getRtspPort())
    }

    @Test
    fun `buildCameraRtspSource reflects saved settings`() {
        val m = manager()
        m.saveCameraRtspPort(554)
        m.saveCameraRtspPath("live")  // missing slash must be normalized

        val source = m.buildCameraRtspSource("192.168.42.7")

        assertEquals("rtsp://192.168.42.7:554/live", source.toDisplayUrl())
    }

    // ========== Credentials: encrypted or refused, never plaintext ==========

    @Test
    fun `credential saving is disabled when secure storage is unavailable`() {
        val m = manager()
        m.saveCameraUsername("admin")
        m.saveCameraPassword("secret")

        if (m.isSecureStorageAvailable) {
            // Environment provides a keystore: full round trip must work.
            assertEquals("admin", m.getCameraUsername())
            assertEquals("secret", m.getCameraPassword())
        } else {
            // No keystore (the Robolectric case): saves must be refused and
            // nothing may land in plaintext prefs under the secure name.
            assertEquals("", m.getCameraUsername())
            assertEquals("", m.getCameraPassword())
            val plaintext = context.getSharedPreferences("pocket_stream_secure_prefs", Context.MODE_PRIVATE)
            assertFalse(plaintext.contains("camera_username"))
            assertFalse(plaintext.contains("camera_password"))
        }
    }

    // ========== Stream token ==========

    @Test
    fun `rtsp token is 16-char lowercase hex and stable across calls`() {
        val m = manager()
        val token = m.getRtspToken()

        assertEquals(16, token.length)
        assertTrue(
            "Token should be lowercase hex: $token",
            token.all { it in '0'..'9' || it in 'a'..'f' },
        )
        assertEquals(token, m.getRtspToken())
    }

    @Test
    fun `regenerating the token produces a different value`() {
        val m = manager()
        val before = m.getRtspToken()
        val after = m.regenerateRtspToken()

        assertNotEquals(before, after)
        assertEquals(after, m.getRtspToken())
    }
}
