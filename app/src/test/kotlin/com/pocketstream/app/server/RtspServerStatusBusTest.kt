package com.pocketstream.app.server

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class RtspServerStatusBusTest {

    @After
    fun tearDown() {
        // Reset between tests since the bus is a singleton.
        RtspServerStatusBus.reset()
    }

    @Test
    fun `default state is not streaming`() {
        RtspServerStatusBus.reset()
        val state = RtspServerStatusBus.state.value
        assertFalse(state.isStreaming)
        assertNull(state.streamUrl)
        assertEquals(0L, state.uptimeSeconds)
        assertEquals(0L, state.bandwidthBytesPerSec)
        assertNull(state.errorMessage)
    }

    @Test
    fun `update publishes new state to subscribers`() {
        val updated = RtspServerStatus(
            isStreaming = true,
            streamUrl = "rtsp://10.0.0.1:8554/stream",
            uptimeSeconds = 42,
            bandwidthBytesPerSec = 100_000,
        )
        RtspServerStatusBus.update(updated)
        assertEquals(updated, RtspServerStatusBus.state.value)
    }

    @Test
    fun `reset returns state to default`() {
        RtspServerStatusBus.update(RtspServerStatus(isStreaming = true, uptimeSeconds = 99))
        RtspServerStatusBus.reset()
        assertEquals(RtspServerStatus(), RtspServerStatusBus.state.value)
    }
}
