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
import org.junit.Assert.assertFalse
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

    private val tetheringManager = mockk<TetheringManager>()
    private val interfaceScanner = mockk<NetworkInterfaceScanner>()
    private val networkScanner = mockk<NetworkScanner>()

    private val eth0 = NetworkInterfaceScanner.InterfaceInfo(
        name = "eth0",
        displayName = "Ethernet",
        ipAddress = "192.168.42.129",
        isUp = true,
        isLoopback = false,
        supportsMulticast = true,
    )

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
        assertFalse(vm.tetheringActive.value)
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
    fun `refreshTetheringState reflects the manager's answer`() {
        coEvery { tetheringManager.isEthernetTetheringActive() } returns true

        val vm = viewModel()
        vm.refreshTetheringState()

        assertTrue(vm.tetheringActive.value)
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

        coEvery { tetheringManager.isEthernetTetheringActive() } returns false
        vm.refreshTetheringState()

        assertEquals(MainViewModel.ScanState.Idle, vm.scanState.value)
        assertFalse(vm.tetheringActive.value)
    }
}
