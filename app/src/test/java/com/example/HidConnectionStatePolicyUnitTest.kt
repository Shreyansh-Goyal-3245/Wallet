package com.example

import android.bluetooth.BluetoothProfile
import com.example.hid.HidConnectDecision
import com.example.hid.HidConnectionStatePolicy
import com.example.hid.HidProfileConnectionState
import com.example.hid.HidProbeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HidConnectionStatePolicyUnitTest {

  @Test
  fun `STATE_CONNECTED accepts existing HID connection and never reconnects`() {
    val state = HidConnectionStatePolicy.fromProfileState(BluetoothProfile.STATE_CONNECTED)
    assertEquals(HidProfileConnectionState.CONNECTED, state)
    assertEquals("STATE_CONNECTED", state.label)
    assertEquals(HidConnectDecision.ACCEPT_EXISTING_CONNECTION, HidConnectionStatePolicy.decide(state))
  }

  @Test
  fun `STATE_CONNECTING waits for existing attempt and never starts duplicate connect`() {
    val state = HidConnectionStatePolicy.fromProfileState(BluetoothProfile.STATE_CONNECTING)
    assertEquals(HidProfileConnectionState.CONNECTING, state)
    assertEquals("STATE_CONNECTING", state.label)
    assertEquals(HidConnectDecision.WAIT_EXISTING_CONNECT, HidConnectionStatePolicy.decide(state))
  }

  @Test
  fun `STATE_DISCONNECTING waits for teardown before considering a new connect`() {
    val state = HidConnectionStatePolicy.fromProfileState(BluetoothProfile.STATE_DISCONNECTING)
    assertEquals(HidProfileConnectionState.DISCONNECTING, state)
    assertEquals("STATE_DISCONNECTING", state.label)
    assertEquals(HidConnectDecision.WAIT_DISCONNECTING, HidConnectionStatePolicy.decide(state))
  }

  @Test
  fun `STATE_DISCONNECTED is the only state permitting an outgoing connect`() {
    val state = HidConnectionStatePolicy.fromProfileState(BluetoothProfile.STATE_DISCONNECTED)
    assertEquals(HidProfileConnectionState.DISCONNECTED, state)
    assertEquals("STATE_DISCONNECTED", state.label)
    assertEquals(HidConnectDecision.CALL_CONNECT, HidConnectionStatePolicy.decide(state))
  }

  @Test
  fun `unknown or null profile state conservatively waits instead of calling connect`() {
    assertEquals(HidProfileConnectionState.UNKNOWN, HidConnectionStatePolicy.fromProfileState(null))
    assertEquals(HidProfileConnectionState.UNKNOWN, HidConnectionStatePolicy.fromProfileState(-99))
    assertEquals(
      HidConnectDecision.WAIT_DISCONNECTING,
      HidConnectionStatePolicy.decide(HidProfileConnectionState.UNKNOWN),
    )
  }
  @Test
  fun `retry reset is blocked while a connection address is pending`() {
    assertFalse(
      HidConnectionStatePolicy.canReleaseForRetry(
        pendingConnectAddress = "AA:BB:CC:00:00:01",
        probeState = HidProbeState.READY_DISCONNECTED,
        profileState = HidProfileConnectionState.DISCONNECTED,
        connectedDevicePresent = false,
      )
    )
  }

  @Test
  fun `retry reset is blocked for active probe states even without a pending address`() {
    val activeStates =
      listOf(
        HidProbeState.WAITING_WINDOWS_CONNECTION,
        HidProbeState.CONNECTING_HOST,
        HidProbeState.CONNECTED,
        HidProbeState.DISCONNECTING_HOST,
      )
    activeStates.forEach { state ->
      assertFalse(
        "Reset must be blocked for $state",
        HidConnectionStatePolicy.canReleaseForRetry(
          pendingConnectAddress = null,
          probeState = state,
          profileState = HidProfileConnectionState.DISCONNECTED,
          connectedDevicePresent = false,
        )
      )
    }
  }

  @Test
  fun `retry reset is blocked when actual HID profile is active despite stale probe state`() {
    val activeProfileStates =
      listOf(
        HidProfileConnectionState.CONNECTING,
        HidProfileConnectionState.CONNECTED,
        HidProfileConnectionState.DISCONNECTING,
      )
    activeProfileStates.forEach { profileState ->
      assertFalse(
        "Reset must be blocked for $profileState",
        HidConnectionStatePolicy.canReleaseForRetry(
          pendingConnectAddress = null,
          probeState = HidProbeState.VERIFICATION_FAILED,
          profileState = profileState,
          connectedDevicePresent = false,
        )
      )
    }
  }

  @Test
  fun `retry reset is blocked while connected device reference remains active`() {
    assertFalse(
      HidConnectionStatePolicy.canReleaseForRetry(
        pendingConnectAddress = null,
        probeState = HidProbeState.VERIFICATION_FAILED,
        profileState = HidProfileConnectionState.DISCONNECTED,
        connectedDevicePresent = true,
      )
    )
  }

  @Test
  fun `retry reset is allowed after failed or disconnected attempt has no active HID state`() {
    assertTrue(
      HidConnectionStatePolicy.canReleaseForRetry(
        pendingConnectAddress = null,
        probeState = HidProbeState.VERIFICATION_FAILED,
        profileState = HidProfileConnectionState.DISCONNECTED,
        connectedDevicePresent = false,
      )
    )
    assertTrue(
      HidConnectionStatePolicy.canReleaseForRetry(
        pendingConnectAddress = null,
        probeState = HidProbeState.READY_DISCONNECTED,
        profileState = HidProfileConnectionState.DISCONNECTED,
        connectedDevicePresent = false,
      )
    )
  }

}
