package com.example

import android.bluetooth.BluetoothProfile
import com.example.hid.HidConnectDecision
import com.example.hid.HidConnectionStatePolicy
import com.example.hid.HidProfileConnectionState
import org.junit.Assert.assertEquals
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
}
