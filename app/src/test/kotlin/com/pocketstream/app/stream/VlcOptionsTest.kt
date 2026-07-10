package com.pocketstream.app.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VlcOptionsTest {

    @Test
    fun `forPlayer with RTSP includes rtsp-tcp and bounded rtsp-timeout`() {
        val options = VlcOptions.forPlayer(StreamSource.Protocol.RTSP, debug = false)
        assertTrue(options.contains("--network-caching=1000"))
        assertTrue(options.contains("--live-caching=500"))
        assertTrue(options.contains("--rtsp-tcp"))
        assertTrue(options.contains("--rtsp-timeout=10"))
        assertFalse(options.contains("--udp-timeout=10000"))
        assertFalse(options.contains("-vvv"))
    }

    @Test
    fun `forPlayer with UDP includes udp-timeout and no rtsp options`() {
        val options = VlcOptions.forPlayer(StreamSource.Protocol.UDP, debug = false)
        assertTrue(options.contains("--udp-timeout=10000"))
        assertFalse(options.contains("--rtsp-tcp"))
        assertFalse(options.contains("--rtsp-timeout=10"))
    }

    @Test
    fun `forPlayer adds verbose flag in debug mode`() {
        assertTrue(VlcOptions.forPlayer(StreamSource.Protocol.RTSP, debug = true).contains("-vvv"))
    }

    @Test
    fun `forServer always sets rtsp-timeout to zero`() {
        val rtspOptions = VlcOptions.forServer(StreamSource.Protocol.RTSP, debug = false)
        val udpOptions = VlcOptions.forServer(StreamSource.Protocol.UDP, debug = false)
        assertTrue(rtspOptions.contains("--rtsp-timeout=0"))
        assertTrue(udpOptions.contains("--rtsp-timeout=0"))
    }

    @Test
    fun `forServer caps rtp packet size to fit vpn tunnel mtu`() {
        // 1200 + 28 bytes UDP/IPv4 overhead must stay under Tailscale's
        // 1280-byte tun MTU, or clients connect but receive no video.
        val rtspOptions = VlcOptions.forServer(StreamSource.Protocol.RTSP, debug = false)
        val udpOptions = VlcOptions.forServer(StreamSource.Protocol.UDP, debug = false)
        assertTrue(rtspOptions.contains("--mtu=1200"))
        assertTrue(udpOptions.contains("--mtu=1200"))
    }

    @Test
    fun `forPlayer does not override mtu`() {
        // Only the server packetizes RTP output; the player is receive-only.
        val options = VlcOptions.forPlayer(StreamSource.Protocol.RTSP, debug = false)
        assertFalse(options.any { it.startsWith("--mtu=") })
    }

    @Test
    fun `forServer with RTSP input does not include client rtsp-timeout`() {
        val options = VlcOptions.forServer(StreamSource.Protocol.RTSP, debug = false)
        assertFalse(
            "Server should never use the bounded 10s client timeout",
            options.contains("--rtsp-timeout=10"),
        )
    }

    @Test
    fun `media constants match the colon-prefixed form VLC expects`() {
        assertEquals(":network-caching=1000", VlcOptions.Media.NETWORK_CACHING)
        assertEquals(":live-caching=500", VlcOptions.Media.LIVE_CACHING)
        assertEquals(":sout-keep", VlcOptions.Media.SOUT_KEEP)
    }

    @Test
    fun `soutRtsp builds rtp sout bound to the given host with normalized path`() {
        assertEquals(
            ":sout=#rtp{sdp=rtsp://100.64.0.1:8554/stream-abc}",
            VlcOptions.Media.soutRtsp("100.64.0.1", 8554, "/stream-abc"),
        )
    }

    @Test
    fun `soutRtsp prepends slash when path missing one`() {
        assertEquals(
            ":sout=#rtp{sdp=rtsp://192.168.1.5:8554/stream}",
            VlcOptions.Media.soutRtsp("192.168.1.5", 8554, "stream"),
        )
    }

    @Test
    fun `soutRecord builds duplicate sout for display and file`() {
        assertEquals(
            ":sout=#duplicate{dst=display,dst=std{access=file,mux=mp4,dst=/tmp/out.mp4}}",
            VlcOptions.Media.soutRecord("/tmp/out.mp4"),
        )
    }

    @Test
    fun `forPlayer returns a mutable list because LibVLC appends to it`() {
        // LibVLC's constructor mutates the options list (adding --aout, --android-display-chroma,
        // RV16). A read-only list crashes the native init with an empty UnsupportedOperationException.
        val options = VlcOptions.forPlayer(StreamSource.Protocol.RTSP, debug = false)
        options.add("--aout=opensles")
        assertTrue(options.contains("--aout=opensles"))
    }

    @Test
    fun `forServer returns a mutable list because LibVLC appends to it`() {
        val options = VlcOptions.forServer(StreamSource.Protocol.UDP, debug = false)
        options.add("--aout=opensles")
        assertTrue(options.contains("--aout=opensles"))
    }
}
