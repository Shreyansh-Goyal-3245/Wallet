package com.example.hid

import android.bluetooth.BluetoothProfile

/** Explicit representation of Android's actual [BluetoothProfile] HID connection state. */
enum class HidProfileConnectionState(val label: String) {
  DISCONNECTED("STATE_DISCONNECTED"),
  CONNECTING("STATE_CONNECTING"),
  CONNECTED("STATE_CONNECTED"),
  DISCONNECTING("STATE_DISCONNECTING"),
  UNKNOWN("STATE_UNKNOWN"),
}

/** Action Wallet must take before calling `BluetoothHidDevice.connect()`. */
enum class HidConnectDecision {
  /** Only safe when actual HID profile state is STATE_DISCONNECTED. */
  CALL_CONNECT,

  /** Host is already STATE_CONNECTED — accept existing connection; never reconnect. */
  ACCEPT_EXISTING_CONNECTION,

  /** Host is already STATE_CONNECTING — wait for the in-flight attempt. */
  WAIT_EXISTING_CONNECT,

  /** Host is STATE_DISCONNECTING — wait for teardown to finish before connecting. */
  WAIT_DISCONNECTING,
}

/**
 * Pure policy enforcing strict four-state HID guards before any outgoing `connect()`.
 *
 * Bonding (`BluetoothDevice.BOND_BONDED`) is never an input to this policy and is never treated
 * as proof of an active Classic HID connection.
 */
object HidConnectionStatePolicy {
  fun fromProfileState(state: Int?): HidProfileConnectionState =
    when (state) {
      BluetoothProfile.STATE_CONNECTED -> HidProfileConnectionState.CONNECTED
      BluetoothProfile.STATE_CONNECTING -> HidProfileConnectionState.CONNECTING
      BluetoothProfile.STATE_DISCONNECTING -> HidProfileConnectionState.DISCONNECTING
      BluetoothProfile.STATE_DISCONNECTED -> HidProfileConnectionState.DISCONNECTED
      else -> HidProfileConnectionState.UNKNOWN
    }

  fun fromLabel(label: String?): HidProfileConnectionState =
    when (label) {
      HidProfileConnectionState.CONNECTED.label -> HidProfileConnectionState.CONNECTED
      HidProfileConnectionState.CONNECTING.label -> HidProfileConnectionState.CONNECTING
      HidProfileConnectionState.DISCONNECTING.label -> HidProfileConnectionState.DISCONNECTING
      HidProfileConnectionState.DISCONNECTED.label -> HidProfileConnectionState.DISCONNECTED
      else -> HidProfileConnectionState.UNKNOWN
    }

  /**
   * A retry may release the HID proxy only after the prior attempt has fully ended.
   * The pending address is authoritative while connect()/Windows-pull is in flight; the
   * snapshot/profile checks provide defence in depth for callback and state-update races.
   */
  fun canReleaseForRetry(
    pendingConnectAddress: String?,
    probeState: HidProbeState,
    profileState: HidProfileConnectionState,
    connectedDevicePresent: Boolean,
  ): Boolean {
    val activeProbeState =
      probeState in
        setOf(
          HidProbeState.WAITING_WINDOWS_CONNECTION,
          HidProbeState.CONNECTING_HOST,
          HidProbeState.CONNECTED,
          HidProbeState.DISCONNECTING_HOST,
        )
    val activeProfileState =
      profileState in
        setOf(
          HidProfileConnectionState.CONNECTING,
          HidProfileConnectionState.CONNECTED,
          HidProfileConnectionState.DISCONNECTING,
        )
    return pendingConnectAddress == null &&
      !connectedDevicePresent &&
      !activeProbeState &&
      !activeProfileState
  }

  fun decide(actualState: HidProfileConnectionState): HidConnectDecision =
    when (actualState) {
      HidProfileConnectionState.CONNECTED -> HidConnectDecision.ACCEPT_EXISTING_CONNECTION
      HidProfileConnectionState.CONNECTING -> HidConnectDecision.WAIT_EXISTING_CONNECT
      HidProfileConnectionState.DISCONNECTING -> HidConnectDecision.WAIT_DISCONNECTING
      HidProfileConnectionState.DISCONNECTED -> HidConnectDecision.CALL_CONNECT
      // Conservative: only call connect() once state is confirmed DISCONNECTED.
      HidProfileConnectionState.UNKNOWN -> HidConnectDecision.WAIT_DISCONNECTING
    }
}
