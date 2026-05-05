package com.pocketstream.app.stream

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamSourceTest {

    @Test
    fun `Rtsp toUrl includes credentials when both set`() {
        val source = StreamSource.Rtsp(
            host = "192.168.1.10",
            port = 554,
            path = "/live",
            username = "admin",
            password = "secret",
        )
        assertEquals("rtsp://admin:secret@192.168.1.10:554/live", source.toUrl())
    }

    @Test
    fun `Rtsp toUrl omits credentials when username blank`() {
        val source = StreamSource.Rtsp("192.168.1.10", 554, "/live", username = "", password = "secret")
        assertEquals("rtsp://192.168.1.10:554/live", source.toUrl())
    }

    @Test
    fun `Rtsp toUrl omits credentials when password blank`() {
        val source = StreamSource.Rtsp("192.168.1.10", 554, "/live", username = "admin", password = "")
        assertEquals("rtsp://192.168.1.10:554/live", source.toUrl())
    }

    @Test
    fun `Rtsp toUrl omits credentials when both null`() {
        val source = StreamSource.Rtsp("192.168.1.10", 554, "/live")
        assertEquals("rtsp://192.168.1.10:554/live", source.toUrl())
    }

    @Test
    fun `Rtsp toUrl normalizes path missing leading slash`() {
        val source = StreamSource.Rtsp("192.168.1.10", 554, "live")
        assertEquals("rtsp://192.168.1.10:554/live", source.toUrl())
    }

    @Test
    fun `Rtsp toDisplayUrl always omits credentials`() {
        val source = StreamSource.Rtsp("192.168.1.10", 554, "/live", "admin", "secret")
        assertEquals("rtsp://192.168.1.10:554/live", source.toDisplayUrl())
    }

    @Test
    fun `Rtsp protocol is RTSP`() {
        val source = StreamSource.Rtsp("h", 1, "/p")
        assertEquals(StreamSource.Protocol.RTSP, source.protocol)
    }

    @Test
    fun `Udp toUrl uses standard listener form`() {
        assertEquals("udp://@:8600", StreamSource.Udp(8600).toUrl())
    }

    @Test
    fun `Udp toDisplayUrl matches toUrl`() {
        val source = StreamSource.Udp(8600)
        assertEquals(source.toUrl(), source.toDisplayUrl())
    }

    @Test
    fun `Udp protocol is UDP`() {
        assertEquals(StreamSource.Protocol.UDP, StreamSource.Udp(8600).protocol)
    }

    @Test
    fun `protocolOf detects rtsp scheme`() {
        assertEquals(StreamSource.Protocol.RTSP, StreamSource.protocolOf("rtsp://1.2.3.4/live"))
    }

    @Test
    fun `protocolOf falls back to UDP for udp scheme`() {
        assertEquals(StreamSource.Protocol.UDP, StreamSource.protocolOf("udp://@:8600"))
    }

    @Test
    fun `protocolOf falls back to UDP for unknown scheme`() {
        assertEquals(StreamSource.Protocol.UDP, StreamSource.protocolOf("file:///tmp/x"))
    }
}
