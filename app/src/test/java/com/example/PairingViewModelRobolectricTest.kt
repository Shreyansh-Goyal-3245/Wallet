package com.example

import androidx.lifecycle.SavedStateHandle
import com.example.core.model.AuthAvailability
import com.example.core.model.ConnectionState
import com.example.core.model.DeviceCard
import com.example.core.model.DeviceCategory
import com.example.core.model.PairingState
import com.example.core.model.SecurityState
import com.example.core.model.VisualType
import com.example.core.ports.PairingMode
import com.example.diagnostics.DiagnosticsManager
import com.example.hid.BondedBtHost
import com.example.hid.BondingStatus
import com.example.hid.DiscoveredBtHost
import com.example.hid.HidKeyboardPort
import com.example.hid.HidProbeSnapshot
import com.example.hid.HidProbeState
import com.example.hid.HidSendResult
import com.example.hid.HidSpecialKey
import com.example.ui.screens.pairing.DeviceCompatibilityStatus
import com.example.ui.screens.pairing.PairingVerificationStage
import com.example.ui.screens.pairing.PairingViewModel
import com.example.ui.screens.pairing.VerifiedHidHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PairingViewModelRobolectricTest {

  private val dispatcher = StandardTestDispatcher()
  private lateinit var fakeHid: PairingFakeHidPort
  private lateinit var diagnostics: DiagnosticsManager

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
    diagnostics = DiagnosticsManager(storageFile = null)
    fakeHid =
      PairingFakeHidPort(
        initial =
          HidProbeSnapshot(
            apiSupported = true,
            permissionsGranted = true,
            scanPermissionGranted = true,
            bluetoothEnabled = true,
            state = HidProbeState.IDLE,
          )
      )
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun createVm(
    regTimeoutMs: Long = 5_000L,
    connTimeoutMs: Long = 8_000L,
    connectSettleDelayMs: Long = 0L,
    retryCooldownMs: Long = 0L,
    savedDevicesFlow: kotlinx.coroutines.flow.Flow<List<DeviceCard>> = kotlinx.coroutines.flow.emptyFlow(),
  ): PairingViewModel =
    PairingViewModel(
      hidPort = fakeHid,
      savedStateHandle = SavedStateHandle(),
      diagnostics = diagnostics,
      savedDevicesFlow = savedDevicesFlow,
      registrationTimeoutMs = regTimeoutMs,
      connectionTimeoutMs = connTimeoutMs,
      connectSettleDelayMs = connectSettleDelayMs,
      retryCooldownMs = retryCooldownMs,
    )

  @Test
  fun `existing PC selection transitions through explicit states and verifies only when registered and connected`() =
    runTest(dispatcher) {
      val laptop = BondedBtHost("HP-LAPTOP", "AA:BB:CC:00:00:01", "Computer", true)
      fakeHid.emit(fakeHid.snapshot.value.copy(bondedHosts = listOf(laptop)))
      val vm = createVm()
      runCurrent()

      vm.selectExistingHost(laptop)
      runCurrent()
      assertEquals(PairingVerificationStage.INITIALIZING_BT, vm.uiState.value.stage)
      assertEquals(1, fakeHid.startProbeCalls)

      fakeHid.emit(fakeHid.snapshot.value.copy(state = HidProbeState.CONNECTING_PROXY))
      runCurrent()
      assertEquals(PairingVerificationStage.REQUESTING_HID_PROFILE, vm.uiState.value.stage)

      fakeHid.emit(fakeHid.snapshot.value.copy(proxyAcquired = true, state = HidProbeState.REGISTERING))
      runCurrent()
      assertEquals(PairingVerificationStage.REGISTERING_HID, vm.uiState.value.stage)

      // Registered alone must NOT claim verified; it triggers connect()
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          appRegistered = true,
          state = HidProbeState.READY_DISCONNECTED,
        )
      )
      runCurrent()
      assertEquals(listOf("AA:BB:CC:00:00:01"), fakeHid.connectCalls)
      assertEquals(PairingVerificationStage.WAITING_WINDOWS_CONNECTION, vm.uiState.value.stage)
      assertNull(vm.uiState.value.verifiedHost)

      fakeHid.emit(fakeHid.snapshot.value.copy(state = HidProbeState.CONNECTING_HOST))
      runCurrent()
      assertEquals(PairingVerificationStage.CONNECTING_HOST, vm.uiState.value.stage)

      // Connected WITHOUT appRegistered must NOT claim verified
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          appRegistered = false,
          state = HidProbeState.CONNECTED,
          connectedHostAddress = "AA:BB:CC:00:00:01",
          connectedHostName = "HP-LAPTOP",
        )
      )
      runCurrent()
      assertNull(vm.uiState.value.verifiedHost)

      // Only registered + CONNECTED + matching host address marks verified
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          appRegistered = true,
          state = HidProbeState.CONNECTED,
          connectedHostAddress = "AA:BB:CC:00:00:01",
          connectedHostName = "HP-LAPTOP",
        )
      )
      runCurrent()
      assertEquals(PairingVerificationStage.CONNECTED, vm.uiState.value.stage)
      assertEquals(
        VerifiedHidHost("AA:BB:CC:00:00:01", "HP-LAPTOP"),
        vm.uiState.value.verifiedHost,
      )
      vm.consumeVerifiedHost()
      assertNull(vm.uiState.value.verifiedHost)
    }

  @Test
  fun `registration failure shows explicit error code and allows Retry`() =
    runTest(dispatcher) {
      val laptop = BondedBtHost("HP-LAPTOP", "AA:BB:CC:00:00:01", "Computer", true)
      fakeHid.emit(fakeHid.snapshot.value.copy(bondedHosts = listOf(laptop)))
      val vm = createVm()
      runCurrent()

      vm.selectExistingHost(laptop)
      runCurrent()
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          state = HidProbeState.VERIFICATION_FAILED,
          lastErrorCode = "HID_REGISTER_REJECTED",
          detail = "registerApp() returned false.",
        )
      )
      runCurrent()

      assertEquals(PairingVerificationStage.FAILED, vm.uiState.value.stage)
      assertEquals("HID_REGISTER_REJECTED", vm.uiState.value.errorCode)
      assertTrue(vm.uiState.value.canRetry)
      assertTrue(diagnostics.events.value.any { it.errorCode == "HID_REGISTER_REJECTED" })

      // Retry resets wedged registration/proxy cleanly and restarts verification
      fakeHid.emit(fakeHid.snapshot.value.copy(state = HidProbeState.IDLE, lastErrorCode = null))
      runCurrent()
      vm.retryVerification()
      runCurrent()
      assertEquals(1, fakeHid.releaseForRetryCalls)
      assertEquals(2, fakeHid.startProbeCalls)
      assertEquals(PairingVerificationStage.INITIALIZING_BT, vm.uiState.value.stage)
    }

  @Test
  fun `missing registration callback times out instead of hanging forever`() =
    runTest(dispatcher) {
      val laptop = BondedBtHost("HP-LAPTOP", "AA:BB:CC:00:00:01", "Computer", true)
      fakeHid.emit(fakeHid.snapshot.value.copy(bondedHosts = listOf(laptop)))
      val vm = createVm(regTimeoutMs = 5_000L, connTimeoutMs = 8_000L)
      runCurrent()

      vm.selectExistingHost(laptop)
      runCurrent()
      assertEquals(PairingVerificationStage.INITIALIZING_BT, vm.uiState.value.stage)

      // No callback arrives before timeout
      advanceTimeBy(5_100L)
      runCurrent()
      assertEquals(PairingVerificationStage.FAILED, vm.uiState.value.stage)
      assertEquals("HID_REGISTER_TIMEOUT", vm.uiState.value.errorCode)
      assertTrue(vm.uiState.value.canRetry)
      assertEquals(1, fakeHid.cancelCalls)
      assertNull(vm.uiState.value.verifiedHost)
    }

  @Test
  fun `missing connection callback times out after HID registration`() =
    runTest(dispatcher) {
      val laptop = BondedBtHost("HP-LAPTOP", "AA:BB:CC:00:00:01", "Computer", true)
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          bondedHosts = listOf(laptop),
          appRegistered = true,
          proxyAcquired = true,
          state = HidProbeState.READY_DISCONNECTED,
        )
      )
      val vm = createVm(regTimeoutMs = 5_000L, connTimeoutMs = 8_000L)
      runCurrent()

      vm.selectExistingHost(laptop)
      runCurrent()
      assertEquals(PairingVerificationStage.WAITING_WINDOWS_CONNECTION, vm.uiState.value.stage)

      // No STATE_CONNECTED callback arrives
      advanceTimeBy(8_100L)
      runCurrent()
      assertEquals(PairingVerificationStage.FAILED, vm.uiState.value.stage)
      assertEquals("HID_CONNECT_TIMEOUT", vm.uiState.value.errorCode)
      assertTrue(vm.uiState.value.canRetry)
      assertEquals(1, fakeHid.cancelCalls)
      assertNull(vm.uiState.value.verifiedHost)
    }

  @Test
  fun `disconnect during verification fails cleanly instead of hanging`() =
    runTest(dispatcher) {
      val laptop = BondedBtHost("HP-LAPTOP", "AA:BB:CC:00:00:01", "Computer", true)
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          bondedHosts = listOf(laptop),
          appRegistered = true,
          proxyAcquired = true,
          state = HidProbeState.READY_DISCONNECTED,
        )
      )
      val vm = createVm()
      runCurrent()

      vm.selectExistingHost(laptop)
      runCurrent()
      fakeHid.emit(fakeHid.snapshot.value.copy(state = HidProbeState.CONNECTING_HOST))
      runCurrent()
      assertEquals(PairingVerificationStage.CONNECTING_HOST, vm.uiState.value.stage)

      // Windows drops connection and state returns to READY_DISCONNECTED
      fakeHid.emit(fakeHid.snapshot.value.copy(state = HidProbeState.READY_DISCONNECTED))
      runCurrent()
      assertEquals(PairingVerificationStage.FAILED, vm.uiState.value.stage)
      assertEquals("HID_DISCONNECTED_DURING_VERIFY", vm.uiState.value.errorCode)
      assertTrue(vm.uiState.value.canRetry)
      assertNull(vm.uiState.value.verifiedHost)
    }

  @Test
  fun `windows device removed before retry reports unavailable`() =
    runTest(dispatcher) {
      val laptop = BondedBtHost("HP-LAPTOP", "AA:BB:CC:00:00:01", "Computer", true)
      val other = BondedBtHost("OTHER-PC", "AA:BB:CC:00:00:09", "Computer", true)
      fakeHid.emit(fakeHid.snapshot.value.copy(bondedHosts = listOf(laptop)))
      val vm = createVm()
      runCurrent()

      vm.selectExistingHost(laptop)
      runCurrent()
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          state = HidProbeState.ERROR,
          lastErrorCode = "HID_CONNECT_REJECTED",
          detail = "Connection rejected.",
        )
      )
      runCurrent()
      assertEquals(PairingVerificationStage.FAILED, vm.uiState.value.stage)

      // Laptop is no longer in bonded list
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          bondedHosts = listOf(other),
          state = HidProbeState.IDLE,
        )
      )
      vm.retryVerification()
      runCurrent()
      assertEquals("HOST_UNAVAILABLE", vm.uiState.value.errorCode)
      assertFalse(vm.uiState.value.canRetry)
    }

  @Test
  fun `bluetooth disabled and permission denied block verification and log diagnostics`() =
    runTest(dispatcher) {
      val laptop = BondedBtHost("HP-LAPTOP", "AA:BB:CC:00:00:01", "Computer", true)
      val vm = createVm()
      runCurrent()

      // Bluetooth disabled
      fakeHid.emit(fakeHid.snapshot.value.copy(bluetoothEnabled = false))
      vm.selectExistingHost(laptop)
      runCurrent()
      assertEquals(0, fakeHid.startProbeCalls)
      assertTrue(vm.uiState.value.feedbackMessage?.contains("Turn on Bluetooth") == true)
      assertTrue(diagnostics.events.value.any { it.errorCode == "BT_DISABLED" })

      // Permission denied
      fakeHid.emit(fakeHid.snapshot.value.copy(bluetoothEnabled = true, permissionsGranted = false))
      vm.selectExistingHost(laptop)
      runCurrent()
      assertEquals(0, fakeHid.startProbeCalls)
      assertTrue(vm.uiState.value.feedbackMessage?.contains("Allow Bluetooth permissions") == true)
      assertTrue(diagnostics.events.value.any { it.errorCode == "BT_PERMISSION_DENIED" })
    }

  @Test
  fun `non-PC Bluetooth device is rejected before HID verification starts`() =
    runTest(dispatcher) {
      val headset = BondedBtHost("Studio Buds", "AA:BB:CC:00:00:02", "Audio / Video", false)
      val vm = createVm()
      runCurrent()

      vm.selectExistingHost(headset)
      runCurrent()

      assertEquals(0, fakeHid.startProbeCalls)
      assertEquals(0, fakeHid.connectCalls.size)
      assertNull(vm.uiState.value.verifiedHost)
      assertTrue(vm.uiState.value.feedbackMessage?.contains("isn't supported") == true)
    }

  @Test
  fun `new device bonding never marks verified until Classic HID registration and connection succeed`() =
    runTest(dispatcher) {
      val discoveredPc =
        DiscoveredBtHost("Office PC", "DD:EE:FF:00:00:09", "Computer", rssi = -54, true)
      val vm = createVm()
      runCurrent()

      vm.setMode(PairingMode.NEW_DEVICE)
      vm.startNewDiscovery()
      runCurrent()
      assertTrue(fakeHid.snapshot.value.isDiscovering)

      vm.pairNewHost(discoveredPc)
      runCurrent()
      assertFalse(fakeHid.snapshot.value.isDiscovering)
      assertEquals(listOf("DD:EE:FF:00:00:09"), fakeHid.pairCalls)
      assertEquals(PairingVerificationStage.BONDING, vm.uiState.value.stage)
      assertNull(vm.uiState.value.verifiedHost)

      // Ordinary OS BOND_BONDED transitions to INITIALIZING_BT, NOT verifiedHost
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          bondingStatus = BondingStatus.BONDED,
          bondingHostAddress = "DD:EE:FF:00:00:09",
          bondingHostName = "Office PC",
        )
      )
      runCurrent()
      assertEquals(PairingVerificationStage.INITIALIZING_BT, vm.uiState.value.stage)
      assertEquals(1, fakeHid.startProbeCalls)
      assertNull(vm.uiState.value.verifiedHost)

      // HID failure after bonding shows honest error and never advances to customization
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          state = HidProbeState.VERIFICATION_FAILED,
          lastErrorCode = "HID_CONNECT_REJECTED",
          detail = "Windows PC rejected Classic HID connection.",
        )
      )
      runCurrent()
      assertEquals(PairingVerificationStage.FAILED, vm.uiState.value.stage)
      assertNull(vm.uiState.value.verifiedHost)
      assertEquals("HID_CONNECT_REJECTED", vm.uiState.value.errorCode)
    }

  @Test
  fun `switching back from Pair new stops active discovery and restores mode`() =
    runTest(dispatcher) {
      val vm = createVm()
      advanceUntilIdle()

      vm.setMode(PairingMode.NEW_DEVICE)
      vm.startNewDiscovery()
      runCurrent()
      assertTrue(fakeHid.snapshot.value.isDiscovering)

      vm.setMode(PairingMode.EXISTING_DEVICE)
      runCurrent()
      assertFalse(fakeHid.snapshot.value.isDiscovering)
      assertEquals(PairingMode.EXISTING_DEVICE, vm.uiState.value.mode)
    }

  @Test
  fun `eligible bonded hosts hide unsupported devices and keep renamed saved device by address`() =
    runTest(dispatcher) {
      val laptop = BondedBtHost("HP-LAPTOP", "AA:BB:CC:00:00:01", "Computer", true)
      val headset = BondedBtHost("Studio Buds", "AA:BB:CC:00:00:02", "Audio / Video", false)
      val savedCard =
        DeviceCard(
          id = "saved-1",
          name = "My Work Laptop",
          category = DeviceCategory.LAPTOP,
          visualType = VisualType.VECTOR_ICON,
          visualValue = "laptop",
          pairingState = PairingState.PAIRED,
          connectionState = ConnectionState.DISCONNECTED,
          securityState = SecurityState.LOCAL_ONLY,
          authAvailability = AuthAvailability.UNAVAILABLE,
          sortOrder = 0,
          createdAt = 1L,
          updatedAt = 2L,
          lastActivityAt = null,
          transportAddressReserved = "AA:BB:CC:00:00:01",
        )
      val savedFlow = MutableStateFlow(listOf(savedCard))
      fakeHid.emit(fakeHid.snapshot.value.copy(bondedHosts = listOf(headset, laptop)))
      val vm = createVm(savedDevicesFlow = savedFlow)
      runCurrent()

      val eligible = vm.uiState.value.eligibleBondedHosts
      assertEquals(1, eligible.size)
      assertEquals(1, vm.uiState.value.hiddenBondedUnsupportedCount)
      assertEquals("My Work Laptop", eligible.single().displayName)
      assertTrue(eligible.single().isPreviouslyVerified)
      assertEquals(DeviceCompatibilityStatus.VERIFIED_DISCONNECTED, eligible.single().compatibility)

      // When connected + registered with matching address, status upgrades to CONNECTED
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          appRegistered = true,
          state = HidProbeState.CONNECTED,
          connectedHostAddress = "AA:BB:CC:00:00:01",
          connectedHostName = "HP-LAPTOP",
        )
      )
      runCurrent()
      assertEquals(
        DeviceCompatibilityStatus.CONNECTED,
        vm.uiState.value.eligibleBondedHosts.single().compatibility,
      )
    }

  @Test
  fun `default timeout is 30s and timeout enables connect from laptop when registered`() =
    runTest(dispatcher) {
      assertEquals(30_000L, PairingViewModel.DEFAULT_CONNECTION_TIMEOUT_MS)
      val laptop = BondedBtHost("HP-LAPTOP", "AA:BB:CC:00:00:01", "Computer", true)
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          bondedHosts = listOf(laptop),
          appRegistered = true,
          proxyAcquired = true,
          state = HidProbeState.READY_DISCONNECTED,
        )
      )
      val vm = createVm(regTimeoutMs = 5_000L, connTimeoutMs = 30_000L)
      runCurrent()

      vm.selectExistingHost(laptop)
      runCurrent()
      advanceTimeBy(3_000L)
      runCurrent()
      assertTrue(vm.uiState.value.elapsedSeconds >= 2)

      advanceTimeBy(27_500L)
      runCurrent()
      assertEquals(PairingVerificationStage.FAILED, vm.uiState.value.stage)
      assertEquals("HID_CONNECT_TIMEOUT", vm.uiState.value.errorCode)
      assertTrue(vm.uiState.value.canRetry)
      assertTrue(vm.uiState.value.canWaitForWindows)

      vm.waitForWindowsInitiatedConnection()
      runCurrent()
      assertEquals(PairingVerificationStage.WAITING_WINDOWS_CONNECTION, vm.uiState.value.stage)
      assertEquals(listOf("AA:BB:CC:00:00:01"), fakeHid.waitForWindowsCalls)
    }

  @Test
  fun `connect settling delay waits before outgoing connect and cancels cleanly if proxy drops`() =
    runTest(dispatcher) {
      val laptop = BondedBtHost("HP-LAPTOP", "AA:BB:CC:00:00:01", "Computer", true)
      fakeHid.emit(fakeHid.snapshot.value.copy(bondedHosts = listOf(laptop)))
      val vm = createVm(connectSettleDelayMs = PairingViewModel.DEFAULT_CONNECT_SETTLE_DELAY_MS)
      runCurrent()

      vm.selectExistingHost(laptop)
      runCurrent()
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          proxyAcquired = true,
          appRegistered = true,
          state = HidProbeState.READY_DISCONNECTED,
        )
      )
      runCurrent()
      // Must wait for settle delay before dispatching connect()
      assertEquals(PairingVerificationStage.HID_REGISTERED, vm.uiState.value.stage)
      assertTrue(fakeHid.connectCalls.isEmpty())

      // Drop proxy before settle delay expires -> connect() must never fire
      advanceTimeBy(150L)
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          proxyAcquired = false,
          appRegistered = false,
          state = HidProbeState.PROXY_UNAVAILABLE,
          lastErrorCode = "HID_PROXY_DISCONNECTED",
        )
      )
      runCurrent()
      advanceTimeBy(300L)
      runCurrent()
      assertTrue(fakeHid.connectCalls.isEmpty())
      assertEquals(PairingVerificationStage.FAILED, vm.uiState.value.stage)
      assertEquals("HID_PROXY_DISCONNECTED", vm.uiState.value.errorCode)
      assertFalse(vm.uiState.value.canWaitForWindows)

      // On fresh attempt with stable proxy, connect() fires after 300ms settle delay
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          proxyAcquired = false,
          appRegistered = false,
          state = HidProbeState.IDLE,
          lastErrorCode = null,
        )
      )
      runCurrent()
      vm.retryVerification()
      runCurrent()
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          proxyAcquired = true,
          appRegistered = true,
          state = HidProbeState.READY_DISCONNECTED,
        )
      )
      runCurrent()
      assertTrue(fakeHid.connectCalls.isEmpty())
      advanceTimeBy(PairingViewModel.DEFAULT_CONNECT_SETTLE_DELAY_MS)
      runCurrent()
      assertEquals(listOf("AA:BB:CC:00:00:01"), fakeHid.connectCalls)
    }

  @Test
  fun `proxy loss after disconnect during verification clears Connect from laptop button`() =
    runTest(dispatcher) {
      val laptop = BondedBtHost("HP-LAPTOP", "AA:BB:CC:00:00:01", "Computer", true)
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          bondedHosts = listOf(laptop),
          proxyAcquired = true,
          appRegistered = true,
          state = HidProbeState.READY_DISCONNECTED,
        )
      )
      val vm = createVm()
      runCurrent()

      vm.selectExistingHost(laptop)
      runCurrent()
      fakeHid.emit(fakeHid.snapshot.value.copy(state = HidProbeState.CONNECTING_HOST))
      runCurrent()
      fakeHid.emit(fakeHid.snapshot.value.copy(state = HidProbeState.READY_DISCONNECTED))
      runCurrent()
      assertEquals(PairingVerificationStage.FAILED, vm.uiState.value.stage)
      assertEquals("HID_DISCONNECTED_DURING_VERIFY", vm.uiState.value.errorCode)
      assertTrue(vm.uiState.value.canWaitForWindows)

      // Now Android disconnects the HID proxy asynchronously
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          proxyAcquired = false,
          appRegistered = false,
          state = HidProbeState.PROXY_UNAVAILABLE,
          lastErrorCode = "HID_PROXY_DISCONNECTED",
        )
      )
      runCurrent()
      assertFalse(vm.uiState.value.canWaitForWindows)
      assertEquals("HID_PROXY_DISCONNECTED", vm.uiState.value.errorCode)
    }

  @Test
  fun `bluetooth turned off after disconnect updates failure card cleanly`() =
    runTest(dispatcher) {
      val laptop = BondedBtHost("HP-LAPTOP", "AA:BB:CC:00:00:01", "Computer", true)
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          bondedHosts = listOf(laptop),
          proxyAcquired = true,
          appRegistered = true,
          state = HidProbeState.READY_DISCONNECTED,
        )
      )
      val vm = createVm()
      runCurrent()

      vm.selectExistingHost(laptop)
      runCurrent()
      fakeHid.emit(fakeHid.snapshot.value.copy(state = HidProbeState.CONNECTING_HOST))
      runCurrent()
      fakeHid.emit(fakeHid.snapshot.value.copy(state = HidProbeState.READY_DISCONNECTED))
      runCurrent()
      assertTrue(vm.uiState.value.canWaitForWindows)

      // User toggles Bluetooth OFF
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          bluetoothEnabled = false,
          proxyAcquired = false,
          appRegistered = false,
          state = HidProbeState.BLUETOOTH_OFF,
          lastErrorCode = "BT_DISABLED",
        )
      )
      runCurrent()
      assertFalse(vm.uiState.value.canWaitForWindows)
      assertEquals("BT_DISABLED", vm.uiState.value.errorCode)
    }

  @Test
  fun `retry after disconnect releases stale proxy and respects cooldown before restarting`() =
    runTest(dispatcher) {
      val laptop = BondedBtHost("HP-LAPTOP", "AA:BB:CC:00:00:01", "Computer", true)
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          bondedHosts = listOf(laptop),
          proxyAcquired = true,
          appRegistered = true,
          state = HidProbeState.READY_DISCONNECTED,
        )
      )
      val vm = createVm(retryCooldownMs = PairingViewModel.DEFAULT_RETRY_COOLDOWN_MS)
      runCurrent()

      vm.selectExistingHost(laptop)
      runCurrent()
      fakeHid.emit(fakeHid.snapshot.value.copy(state = HidProbeState.CONNECTING_HOST))
      runCurrent()
      fakeHid.emit(fakeHid.snapshot.value.copy(state = HidProbeState.READY_DISCONNECTED))
      runCurrent()
      assertEquals("HID_DISCONNECTED_DURING_VERIFY", vm.uiState.value.errorCode)

      vm.retryVerification()
      runCurrent()
      assertEquals(1, fakeHid.releaseForRetryCalls)
      assertEquals(0, fakeHid.startProbeCalls)

      // After cooldown, fake emits IDLE and retry starts a fresh probe
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          proxyAcquired = false,
          appRegistered = false,
          state = HidProbeState.IDLE,
        )
      )
      advanceTimeBy(PairingViewModel.DEFAULT_RETRY_COOLDOWN_MS)
      runCurrent()
      assertEquals(1, fakeHid.startProbeCalls)
      assertEquals(PairingVerificationStage.INITIALIZING_BT, vm.uiState.value.stage)
    }

  @Test
  fun `busy connect rejection preserves HID_CONNECT_BUSY error code and disables wait button`() =
    runTest(dispatcher) {
      val laptop = BondedBtHost("HP-LAPTOP", "AA:BB:CC:00:00:01", "Computer", true)
      fakeHid.nextConnectFailure =
        IllegalStateException("Another connection attempt is already in progress. Cancel it before retrying.")
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          bondedHosts = listOf(laptop),
          proxyAcquired = true,
          appRegistered = true,
          state = HidProbeState.READY_DISCONNECTED,
        )
      )
      val vm = createVm()
      runCurrent()

      vm.selectExistingHost(laptop)
      runCurrent()
      assertEquals(PairingVerificationStage.FAILED, vm.uiState.value.stage)
      assertEquals("HID_CONNECT_BUSY", vm.uiState.value.errorCode)
      assertFalse(vm.uiState.value.canWaitForWindows)
      assertTrue(vm.uiState.value.canRetry)
    }

  @Test
  fun `non-PC major classes and PC-named audio device are always excluded`() =
    runTest(dispatcher) {
      val realPc = BondedBtHost("WORKSTATION", "AA:BB:CC:00:00:01", "Computer", true)
      val disguisedHeadset = BondedBtHost("HP-LAPTOP", "AA:BB:CC:00:00:02", "Audio / Video", false)
      val printer = BondedBtHost("Office Printer", "AA:BB:CC:00:00:03", "Imaging", false)
      val toy = BondedBtHost("RC Bot", "AA:BB:CC:00:00:04", "Toy", false)
      val health = BondedBtHost("PulseBand", "AA:BB:CC:00:00:05", "Health", false)
      val router = BondedBtHost("NetBox", "AA:BB:CC:00:00:06", "Networking", false)
      val misc = BondedBtHost("Beacon", "AA:BB:CC:00:00:07", "Misc", false)
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          bondedHosts = listOf(realPc, disguisedHeadset, printer, toy, health, router, misc)
        )
      )
      val vm = createVm()
      runCurrent()

      assertEquals(1, vm.uiState.value.eligibleBondedHosts.size)
      assertEquals("WORKSTATION", vm.uiState.value.eligibleBondedHosts.single().host.name)
      assertEquals(6, vm.uiState.value.hiddenBondedUnsupportedCount)

      // Even if explicitly passed, HP-LAPTOP with Audio / Video class must be rejected
      vm.selectExistingHost(disguisedHeadset)
      runCurrent()
      assertEquals(0, fakeHid.startProbeCalls)
      assertEquals(0, fakeHid.connectCalls.size)
      assertTrue(vm.uiState.value.feedbackMessage?.contains("isn't supported") == true)
    }

  @Test
  fun `failure diagnostics record state transitions and never leak raw MAC address`() =
    runTest(dispatcher) {
      val rawMac = "AA:BB:CC:11:22:33"
      val laptop = BondedBtHost("HP-LAPTOP", rawMac, "Computer", true)
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          bondedHosts = listOf(laptop),
          proxyAcquired = true,
          appRegistered = true,
          state = HidProbeState.READY_DISCONNECTED,
        )
      )
      val vm = createVm()
      runCurrent()

      vm.selectExistingHost(laptop)
      runCurrent()
      fakeHid.emit(fakeHid.snapshot.value.copy(state = HidProbeState.CONNECTING_HOST))
      runCurrent()
      fakeHid.emit(fakeHid.snapshot.value.copy(state = HidProbeState.READY_DISCONNECTED))
      runCurrent()

      val dropEvent = diagnostics.events.value.firstOrNull { it.errorCode == "HID_DISCONNECTED_DURING_VERIFY" }
      assertTrue(dropEvent != null)
      assertEquals(PairingVerificationStage.CONNECTING_HOST.name, dropEvent?.previousState)
      assertEquals(PairingVerificationStage.FAILED.name, dropEvent?.newState)
      val report =
        diagnostics.exportJsonReport(
          com.example.diagnostics.DiagnosticsEnvironmentInfo(
            appVersion = "0.5.0",
            buildNumber = 5,
            androidVersion = "16",
            sdkInt = 36,
            deviceManufacturer = "Xiaomi",
            deviceModel = "Redmi Note 13 Pro+",
            bluetoothCapabilities = fakeHid.capabilitiesSnapshot(),
          )
        )
      assertFalse(report.contains(rawMac))
    }

  @Test
  fun `existing Phone Link bond is reused for HID without calling pairHost or advising unpair`() =
    runTest(dispatcher) {
      val sharedReport =
        com.example.hid.BluetoothBondInspector.inspect(
          isBonded = true,
          uuids =
            listOf(
              com.example.hid.BluetoothBondInspector.UUID_HFP_AG,
              com.example.hid.BluetoothBondInspector.UUID_PBAP_PSE,
              com.example.hid.BluetoothBondInspector.UUID_MAP_MAS,
            ),
        )
      val laptop =
        BondedBtHost(
          name = "HP-LAPTOP",
          address = "AA:BB:CC:00:00:01",
          deviceClassLabel = "Computer",
          isLikelyComputer = true,
          coexistence = sharedReport,
        )
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          bondedHosts = listOf(laptop),
          proxyAcquired = true,
          appRegistered = true,
          state = HidProbeState.READY_DISCONNECTED,
        )
      )
      val vm = createVm()
      runCurrent()

      assertTrue(vm.uiState.value.eligibleBondedHosts.single().host.coexistence.likelySharedWithPhoneLink)

      vm.selectExistingHost(laptop)
      runCurrent()
      // Must NEVER initiate bonding/unpairing when reusing an existing bond
      assertTrue(fakeHid.pairCalls.isEmpty())
      assertEquals(listOf("AA:BB:CC:00:00:01"), fakeHid.connectCalls)

      // If Windows drops during verification, message must explicitly preserve Phone Link & bond
      fakeHid.emit(fakeHid.snapshot.value.copy(state = HidProbeState.CONNECTING_HOST))
      runCurrent()
      fakeHid.emit(fakeHid.snapshot.value.copy(state = HidProbeState.READY_DISCONNECTED))
      runCurrent()
      assertEquals("HID_DISCONNECTED_DURING_VERIFY", vm.uiState.value.errorCode)
      val msg = vm.uiState.value.statusMessage.orEmpty()
      assertTrue(msg.contains("Phone Link", ignoreCase = true))
      assertFalse(msg.contains("remove the old Bluetooth pairing", ignoreCase = true))
    }

  @Test
  fun `HID connect disconnect and reconnect over existing bond succeed without re-pairing`() =
    runTest(dispatcher) {
      val laptop = BondedBtHost("HP-LAPTOP", "AA:BB:CC:00:00:01", "Computer", true)
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          bondedHosts = listOf(laptop),
          proxyAcquired = true,
          appRegistered = true,
          state = HidProbeState.READY_DISCONNECTED,
        )
      )
      val vm = createVm()
      runCurrent()

      // First connection
      vm.selectExistingHost(laptop)
      runCurrent()
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          state = HidProbeState.CONNECTED,
          connectedHostAddress = "AA:BB:CC:00:00:01",
          connectedHostName = "HP-LAPTOP",
        )
      )
      runCurrent()
      assertEquals(PairingVerificationStage.CONNECTED, vm.uiState.value.stage)
      vm.consumeVerifiedHost()

      // Disconnection occurs
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          state = HidProbeState.DISCONNECTED,
          connectedHostAddress = null,
          connectedHostName = null,
        )
      )
      runCurrent()

      // Reconnect over the exact same bond (never invokes pairHost)
      fakeHid.emit(fakeHid.snapshot.value.copy(state = HidProbeState.READY_DISCONNECTED))
      runCurrent()
      vm.reconnectHostByAddress("AA:BB:CC:00:00:01", "HP-LAPTOP")
      runCurrent()
      assertTrue(fakeHid.pairCalls.isEmpty())
      assertEquals(listOf("AA:BB:CC:00:00:01", "AA:BB:CC:00:00:01"), fakeHid.connectCalls)

      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          state = HidProbeState.CONNECTED,
          connectedHostAddress = "AA:BB:CC:00:00:01",
          connectedHostName = "HP-LAPTOP",
        )
      )
      runCurrent()
      assertEquals(PairingVerificationStage.CONNECTED, vm.uiState.value.stage)
      assertEquals(
        VerifiedHidHost("AA:BB:CC:00:00:01", "HP-LAPTOP"),
        vm.uiState.value.verifiedHost,
      )
    }

  @Test
  fun `four-state guard accepts existing CONNECTED and waits on CONNECTING and DISCONNECTING`() =
    runTest(dispatcher) {
      val laptop = BondedBtHost("HP-LAPTOP", "AA:BB:CC:00:00:01", "Computer", true)

      // 1) STATE_CONNECTED: accept immediately, ZERO connect() calls
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          bondedHosts = listOf(laptop),
          proxyAcquired = true,
          appRegistered = true,
          state = HidProbeState.CONNECTED,
          actualProfileStateLabel = "STATE_CONNECTED",
          connectedHostAddress = "AA:BB:CC:00:00:01",
          connectedHostName = "HP-LAPTOP",
        )
      )
      val vm = createVm()
      runCurrent()
      vm.selectExistingHost(laptop)
      runCurrent()
      assertEquals(PairingVerificationStage.CONNECTED, vm.uiState.value.stage)
      assertTrue(fakeHid.connectCalls.isEmpty())
      vm.consumeVerifiedHost()

      // 2) STATE_CONNECTING: wait for existing attempt, ZERO duplicate connect() calls
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          state = HidProbeState.CONNECTING_HOST,
          actualProfileStateLabel = "STATE_CONNECTING",
          targetHostAddress = "AA:BB:CC:00:00:01",
          connectedHostAddress = null,
          connectedHostName = null,
        )
      )
      runCurrent()
      vm.selectExistingHost(laptop)
      runCurrent()
      assertEquals(PairingVerificationStage.CONNECTING_HOST, vm.uiState.value.stage)
      assertTrue(fakeHid.connectCalls.isEmpty())

      // 3) STATE_DISCONNECTING: wait for completion, ZERO connect() calls
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          state = HidProbeState.DISCONNECTING_HOST,
          actualProfileStateLabel = "STATE_DISCONNECTING",
          targetHostAddress = "AA:BB:CC:00:00:01",
        )
      )
      runCurrent()
      vm.selectExistingHost(laptop)
      runCurrent()
      assertTrue(fakeHid.connectCalls.isEmpty())
      assertTrue(vm.uiState.value.statusMessage?.contains("finish closing") == true)

      // 4) STATE_DISCONNECTED: only NOW call connect() once
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          state = HidProbeState.READY_DISCONNECTED,
          actualProfileStateLabel = "STATE_DISCONNECTED",
        )
      )
      runCurrent()
      assertEquals(listOf("AA:BB:CC:00:00:01"), fakeHid.connectCalls)
    }

  @Test
  fun `READY_DISCONNECTED with stale STATE_DISCONNECTING label does not fire connect`() =
    runTest(dispatcher) {
      val laptop = BondedBtHost("HP-LAPTOP", "AA:BB:CC:00:00:01", "Computer", true)
      fakeHid.emit(fakeHid.snapshot.value.copy(bondedHosts = listOf(laptop)))
      val vm = createVm()
      runCurrent()

      vm.selectExistingHost(laptop)
      runCurrent()
      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          proxyAcquired = true,
          appRegistered = true,
          state = HidProbeState.READY_DISCONNECTED,
          actualProfileStateLabel = "STATE_DISCONNECTING",
        )
      )
      runCurrent()
      assertTrue(fakeHid.connectCalls.isEmpty())

      fakeHid.emit(
        fakeHid.snapshot.value.copy(
          state = HidProbeState.READY_DISCONNECTED,
          actualProfileStateLabel = "STATE_DISCONNECTED",
        )
      )
      runCurrent()
      assertEquals(listOf("AA:BB:CC:00:00:01"), fakeHid.connectCalls)
    }
}

private class PairingFakeHidPort(initial: HidProbeSnapshot) : HidKeyboardPort {
  private val _snapshot = MutableStateFlow(initial)
  override val snapshot: StateFlow<HidProbeSnapshot> = _snapshot.asStateFlow()

  var startProbeCalls = 0
  var cancelCalls = 0
  var releaseForRetryCalls = 0
  var nextConnectFailure: Throwable? = null
  val connectCalls = mutableListOf<String>()
  val waitForWindowsCalls = mutableListOf<String>()
  val pairCalls = mutableListOf<String>()

  fun emit(next: HidProbeSnapshot) {
    _snapshot.value = next
  }

  override fun requiredRuntimePermissions(): Array<String> = emptyArray()

  override fun hasBluetoothPermissions(): Boolean = _snapshot.value.permissionsGranted

  override fun hasScanPermission(): Boolean = _snapshot.value.scanPermissionGranted

  override fun refreshEnvironment() = Unit

  override fun startProbe() {
    startProbeCalls++
  }

  override fun stopProbe() = Unit

  var nextResetResult = com.example.hid.HidRetryResetResult.RESET_COMPLETED

  override fun releaseForRetry(): com.example.hid.HidRetryResetResult {
    releaseForRetryCalls++
    return nextResetResult
  }

  override fun cancelPendingVerification() {
    cancelCalls++
  }

  override fun startDiscovery(): Result<Unit> {
    _snapshot.update { it.copy(isDiscovering = true) }
    return Result.success(Unit)
  }

  override fun stopDiscovery() {
    _snapshot.update { it.copy(isDiscovering = false) }
  }

  override fun pairHost(address: String): Result<Unit> {
    pairCalls.add(address)
    _snapshot.update {
      it.copy(
        bondingStatus = BondingStatus.BONDING,
        bondingHostAddress = address,
      )
    }
    return Result.success(Unit)
  }

  override fun clearBondingState() {
    _snapshot.update {
      it.copy(
        bondingStatus = BondingStatus.IDLE,
        bondingHostAddress = null,
        bondingHostName = null,
        bondingFeedback = null,
      )
    }
  }

  override fun connectToBondedHost(address: String): Result<Unit> {
    connectCalls.add(address)
    nextConnectFailure?.let { err ->
      nextConnectFailure = null
      return Result.failure(err)
    }
    return Result.success(Unit)
  }

  override fun waitForWindowsConnection(address: String, name: String?): Result<Unit> {
    waitForWindowsCalls.add(address)
    return Result.success(Unit)
  }

  override fun disconnectHost(): Result<Unit> = Result.success(Unit)

  override suspend fun sendHarmlessText(text: String): HidSendResult =
    HidSendResult.Failed("Not used in pairing test")

  override suspend fun sendSingleKey(key: HidSpecialKey): HidSendResult =
    HidSendResult.Failed("Not used in pairing test")
}
