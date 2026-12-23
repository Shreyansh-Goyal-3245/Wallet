package com.example

import com.example.core.model.SecurityState
import com.example.core.ports.VaultSecurityLevel
import com.example.hid.BondedBtHost
import com.example.hid.HidKeyboardPort
import com.example.hid.HidKeymap
import com.example.hid.HidProbeSnapshot
import com.example.hid.HidProbeState
import com.example.hid.HidSendResult
import com.example.hid.HidSpecialKey
import com.example.ui.screens.hid.HidProbeViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
class HidProbeViewModelRobolectricTest {

  private val dispatcher = StandardTestDispatcher()
  private lateinit var fakePort: FakeHidKeyboardPort

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
    fakePort = FakeHidKeyboardPort()
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun `probe starts honestly idle and reports unverified keystore tier as local only`() {
    val vm = HidProbeViewModel(fakePort)
    assertEquals(HidProbeState.IDLE, vm.probeSnapshot.value.state)
    assertEquals("Ready", vm.probeSnapshot.value.state.displayLabel)
    assertEquals(SecurityState.LOCAL_ONLY, VaultSecurityLevel.UNVERIFIED.toSecurityState())
    assertEquals("Not yet verified", VaultSecurityLevel.UNVERIFIED.displayLabel)
  }

  @Test
  fun `custom test text rejects unsupported characters before sending`() = runTest(dispatcher) {
    val vm = HidProbeViewModel(fakePort)
    vm.onCustomTestTextChange("bad😀text")
    assertNotNull(vm.customTextError.value)
    vm.sendCustomTestText()
    advanceUntilIdle()
    assertTrue(fakePort.sentTexts.isEmpty())

    vm.onCustomTestTextChange("ok 123")
    assertNull(vm.customTextError.value)
  }

  @Test
  fun `preset harmless text and special keys report InputSent without claiming unlocked`() =
    runTest(dispatcher) {
      fakePort.stateFlow.value =
        HidProbeSnapshot(
          state = HidProbeState.CONNECTED,
          apiSupported = true,
          permissionsGranted = true,
          bluetoothEnabled = true,
          proxyAcquired = true,
          appRegistered = true,
          connectedHostAddress = "AA:BB:CC:DD:EE:FF",
          connectedHostName = "Test Laptop",
          bondedHosts = listOf(BondedBtHost("Test Laptop", "AA:BB:CC:DD:EE:FF", "Computer")),
        )
      val vm = HidProbeViewModel(fakePort)
      vm.sendPresetTestText()
      advanceUntilIdle()
      assertEquals(listOf(HidKeymap.PRESET_TEST_TEXT), fakePort.sentTexts)
      val feedback = vm.feedbackMessage.value.orEmpty()
      assertTrue(feedback.contains("Check your laptop screen", ignoreCase = true))
      assertFalse(feedback.contains("unlocked", ignoreCase = true))

      vm.sendSpecialKey(HidSpecialKey.SPACE)
      advanceUntilIdle()
      assertEquals(listOf(HidSpecialKey.SPACE), fakePort.sentKeys)
    }

  @Test
  fun `connect failure surfaces honest error message`() = runTest(dispatcher) {
    fakePort.connectError = "Host is not bonded in Android Bluetooth Settings."
    val vm = HidProbeViewModel(fakePort)
    vm.connectHost("00:11:22:33:44:55")
    assertEquals("Host is not bonded in Android Bluetooth Settings.", vm.feedbackMessage.value)
  }
}

private class FakeHidKeyboardPort : HidKeyboardPort {
  val stateFlow = MutableStateFlow(HidProbeSnapshot())
  override val snapshot: StateFlow<HidProbeSnapshot> = stateFlow
  val sentTexts = mutableListOf<String>()
  val sentKeys = mutableListOf<HidSpecialKey>()
  var connectError: String? = null

  override fun requiredRuntimePermissions(): Array<String> = emptyArray()

  override fun hasBluetoothPermissions(): Boolean = true

  override fun refreshEnvironment() = Unit

  override fun startProbe() {
    stateFlow.value = stateFlow.value.copy(state = HidProbeState.CONNECTING_PROXY)
  }

  override fun stopProbe() {
    stateFlow.value = stateFlow.value.copy(state = HidProbeState.IDLE)
  }

  override fun connectToBondedHost(address: String): Result<Unit> =
    connectError?.let { Result.failure(IllegalStateException(it)) } ?: Result.success(Unit)

  override fun disconnectHost(): Result<Unit> = Result.success(Unit)

  override suspend fun sendHarmlessText(text: String): HidSendResult {
    sentTexts.add(text)
    return HidSendResult.InputSent("Sent ${text.length} test character(s) via Bluetooth HID. Check your laptop screen.")
  }

  override suspend fun sendSingleKey(key: HidSpecialKey): HidSendResult {
    sentKeys.add(key)
    return HidSendResult.InputSent("Sent ${key.label} via Bluetooth HID. Check your laptop screen.")
  }
}
