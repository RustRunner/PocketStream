package com.pocketstream.app.ui

import com.pocketstream.app.manager.TetheringManager
import com.pocketstream.app.network.NetworkInterfaceScanner
import com.pocketstream.app.network.NetworkScanner
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

/**
 * Behavioral tests for [MainViewModel]'s scan-state machine using fake
 * scanner/tethering implementations.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModelTest {

    private val interfaceScanner = mockk<NetworkInterfaceScanner>()
    private val tetheringManager = TetheringManager(interfaceScanner)
    private val networkScanner = mockk<NetworkScanner>()

    private val eth0 = NetworkInterfaceScanner.InterfaceInfo(
        name = "eth0",
        displayName = "Ethernet",
        ipAddress = "192.168.42.129",
        isUp = true,
        isLoopback = false,
        supportsMulticast = true,
    )
    private val usb = eth0.copy(name = "rndis0", displayName = "USB", ipAddress = "192.168.87.1")

    @Before
    fun setUp() {
        // viewModelScope launches on Dispatchers.Main; make it synchronous.
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel() = MainViewModel(tetheringManager, interfaceScanner, networkScanner)

    // ========== Success path ==========

    @Test
    fun `successful scan reports first non-phone device`() {
        coEvery { interfaceScanner.getPrimaryTetheringInterface() } returns eth0
        every { interfaceScanner.getInterfaceSubnet(eth0) } returns "192.168.42"
        coEvery { networkScanner.scanSubnet(any(), any(), any(), any()) } returns
            listOf("192.168.42.129", "192.168.42.7")

        val vm = viewModel()
        vm.connectToDevice()

        assertEquals(
            MainViewModel.ScanState.Success(detectedIp = "192.168.42.7", phoneIp = "192.168.42.129"),
            vm.scanState.value,
        )
        assertEquals("192.168.42.7", vm.detectedIp)
        assertEquals("192.168.42.129", vm.phoneIp)
    }

    @Test
    fun `scan finding only the phone reports NoDevices`() {
        coEvery { interfaceScanner.getPrimaryTetheringInterface() } returns eth0
        every { interfaceScanner.getInterfaceSubnet(eth0) } returns "192.168.42"
        coEvery { networkScanner.scanSubnet(any(), any(), any(), any()) } returns
            listOf("192.168.42.129")

        val vm = viewModel()
        vm.connectToDevice()

        assertEquals(MainViewModel.ScanState.NoDevices, vm.scanState.value)
    }

    // ========== Error taxonomy (kept alive by M2) ==========

    @Test
    fun `missing tethering interface yields NoTetheringInterface and clears tethering flag`() {
        coEvery { interfaceScanner.getPrimaryTetheringInterface() } returns null

        val vm = viewModel()
        vm.connectToDevice()

        assertEquals(
            MainViewModel.ScanState.Error(MainViewModel.ScanErrorKind.NoTetheringInterface),
            vm.scanState.value,
        )
        assertNull(vm.tetheringInterface.value)
    }

    @Test
    fun `interface without subnet yields NoSubnet`() {
        coEvery { interfaceScanner.getPrimaryTetheringInterface() } returns eth0
        every { interfaceScanner.getInterfaceSubnet(eth0) } returns null

        val vm = viewModel()
        vm.connectToDevice()

        assertEquals(
            MainViewModel.ScanState.Error(MainViewModel.ScanErrorKind.NoSubnet),
            vm.scanState.value,
        )
    }

    @Test
    fun `SecurityException maps to PermissionDenied`() {
        coEvery { interfaceScanner.getPrimaryTetheringInterface() } throws
            SecurityException("missing permission")

        val vm = viewModel()
        vm.connectToDevice()

        assertEquals(
            MainViewModel.ScanState.Error(MainViewModel.ScanErrorKind.PermissionDenied, "missing permission"),
            vm.scanState.value,
        )
    }

    @Test
    fun `IOException maps to NetworkIo`() {
        coEvery { interfaceScanner.getPrimaryTetheringInterface() } returns eth0
        every { interfaceScanner.getInterfaceSubnet(eth0) } returns "192.168.42"
        coEvery { networkScanner.scanSubnet(any(), any(), any(), any()) } throws
            IOException("socket closed")

        val vm = viewModel()
        vm.connectToDevice()

        assertEquals(
            MainViewModel.ScanState.Error(MainViewModel.ScanErrorKind.NetworkIo, "socket closed"),
            vm.scanState.value,
        )
    }

    @Test
    fun `unexpected exception maps to Unknown`() {
        coEvery { interfaceScanner.getPrimaryTetheringInterface() } throws
            IllegalStateException("boom")

        val vm = viewModel()
        vm.connectToDevice()

        assertEquals(
            MainViewModel.ScanState.Error(MainViewModel.ScanErrorKind.Unknown, "boom"),
            vm.scanState.value,
        )
    }

    // ========== Re-entrancy guard ==========

    @Test
    fun `connect is ignored while a scan is already in progress`() {
        coEvery { interfaceScanner.getPrimaryTetheringInterface() } returns eth0
        every { interfaceScanner.getInterfaceSubnet(eth0) } returns "192.168.42"
        // First scan never completes.
        coEvery { networkScanner.scanSubnet(any(), any(), any(), any()) } coAnswers {
            awaitCancellation()
        }

        val vm = viewModel()
        vm.connectToDevice()
        assertTrue(vm.scanState.value is MainViewModel.ScanState.InProgress)

        vm.connectToDevice()

        coVerify(exactly = 1) { interfaceScanner.getPrimaryTetheringInterface() }
    }

    // ========== Tethering refresh ==========

    @Test
    fun `USB refresh and Connect use the same tether for camera and phone addresses`() {
        coEvery { interfaceScanner.getPrimaryTetheringInterface() } returns usb
        every { interfaceScanner.getInterfaceSubnet(usb) } returns "192.168.87"
        coEvery { networkScanner.scanSubnet("192.168.87", 1, 254, any()) } returns
            listOf("192.168.87.1", "192.168.87.12")
        val vm = viewModel()
        vm.refreshTetheringState()
        assertEquals(usb, vm.tetheringInterface.value)

        vm.connectToDevice()
        vm.refreshTetheringState()
        assertEquals("192.168.87.1", vm.phoneIp)
        assertEquals("192.168.87.12", vm.detectedIp)
    }

    @Test
    fun `switching from USB to Ethernet clears camera addresses even on the same subnet`() {
        coEvery { interfaceScanner.getPrimaryTetheringInterface() } returns usb
        every { interfaceScanner.getInterfaceSubnet(usb) } returns "192.168.87"
        coEvery { networkScanner.scanSubnet(any(), any(), any(), any()) } returns listOf("192.168.87.12")
        val vm = viewModel()
        vm.connectToDevice()
        assertEquals("192.168.87.12", vm.detectedIp)
        // The same local IP may be reassigned to a different tether.
        val ethernet = eth0.copy(ipAddress = usb.ipAddress)
        coEvery { interfaceScanner.getPrimaryTetheringInterface() } returns ethernet
        vm.refreshTetheringState()
        assertEquals(ethernet, vm.tetheringInterface.value)
        assertEquals(MainViewModel.ScanState.Idle, vm.scanState.value)
        assertNull(vm.detectedIp)
        assertNull(vm.phoneIp)
    }

    @Test
    fun `a tether change cancels discovery on the previous link`() {
        coEvery { interfaceScanner.getPrimaryTetheringInterface() } returns eth0
        every { interfaceScanner.getInterfaceSubnet(eth0) } returns "192.168.42"
        var cancelled = false
        lateinit var onProgress: (Int, Int) -> Unit
        coEvery { networkScanner.scanSubnet(any(), any(), any(), any()) } coAnswers {
            onProgress = arg(3)
            try {
                awaitCancellation()
            } finally {
                cancelled = true
            }
        }
        val vm = viewModel()
        vm.connectToDevice()

        coEvery { interfaceScanner.getPrimaryTetheringInterface() } returns usb
        vm.refreshTetheringState()

        assertTrue(cancelled)
        onProgress(1, 2)
        assertEquals(MainViewModel.ScanState.Idle, vm.scanState.value)
        assertEquals(usb, vm.tetheringInterface.value)
    }

    @Test
    fun `losing tethering invalidates prior scan results`() {
        coEvery { interfaceScanner.getPrimaryTetheringInterface() } returns eth0
        every { interfaceScanner.getInterfaceSubnet(eth0) } returns "192.168.42"
        coEvery { networkScanner.scanSubnet(any(), any(), any(), any()) } returns
            listOf("192.168.42.129", "192.168.42.7")

        val vm = viewModel()
        vm.connectToDevice()
        assertTrue(vm.scanState.value is MainViewModel.ScanState.Success)

        coEvery { interfaceScanner.getPrimaryTetheringInterface() } returns null
        vm.refreshTetheringState()

        assertEquals(MainViewModel.ScanState.Idle, vm.scanState.value)
        assertNull(vm.tetheringInterface.value)
    }
}
