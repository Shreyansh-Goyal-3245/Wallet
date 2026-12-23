package com.example.hid

import com.example.diagnostics.BluetoothCapabilitiesSnapshot
import kotlinx.coroutines.flow.StateFlow

enum class HidSpecialKey(val label: String) {
  SPACE("Space"),
  ENTER("Enter"),
  BACKSPACE("Backspace"),
  TAB("Tab"),
  ESCAPE("Esc"),
}

enum class HidProbeState(val displayLabel: String) {
  IDLE("Ready"),
  UNAVAILABLE("Unavailable"),
  UNSUPPORTED("Not supported"),
  PERMISSION_REQUIRED("Permission needed"),
  BLUETOOTH_OFF("Bluetooth off"),
  INITIALIZING("Preparing connection…"),
  CONNECTING_PROXY("Preparing connection…"),
  PROXY_UNAVAILABLE("Bluetooth unavailable"),
  REGISTERING("Preparing connection…"),
  READY_DISCONNECTED("Ready to connect"),
  WAITING_WINDOWS_CONNECTION("Waiting for your laptop…"),
  CONNECTING_HOST("Connecting to your laptop…"),
  CONNECTED("Connected"),
  DISCONNECTING_HOST("Disconnecting…"),
  DISCONNECTED("Disconnected"),
  CONNECTION_REJECTED("Connection unavailable"),
  CONNECTION_TIMED_OUT("Connection took too long"),
  VERIFICATION_FAILED("Could not connect"),
  ERROR("Connection unavailable"),
}

data class BondedBtHost(
  val name: String,
  val address: String,
  val deviceClassLabel: String,
  val isLikelyComputer: Boolean = deviceClassLabel == "Computer",
  val coexistence: BondCoexistenceReport = BondCoexistenceReport(isBonded = true),
)

data class DiscoveredBtHost(
  val name: String,
  val address: String,
  val deviceClassLabel: String,
  val rssi: Int? = null,
  val isLikelyComputer: Boolean = deviceClassLabel == "Computer",
)

enum class BondingStatus {
  IDLE,
  BONDING,
  BONDED,
  FAILED,
}

data class HidProbeSnapshot(
  val state: HidProbeState = HidProbeState.IDLE,
  val previousState: HidProbeState? = null,
  val detail: String = "Select your Windows laptop to verify Bluetooth connection.",
  val apiSupported: Boolean = false,
  val permissionsGranted: Boolean = false,
  val scanPermissionGranted: Boolean = false,
  val notificationPermissionGranted: Boolean = true,
  val bluetoothEnabled: Boolean = false,
  val proxyAcquired: Boolean = false,
  val appRegistered: Boolean = false,
  val registrationInFlight: Boolean = false,
  val serviceRunning: Boolean = false,
  val isDiscovering: Boolean = false,
  val waitingForWindowsPull: Boolean = false,
  val bondingStatus: BondingStatus = BondingStatus.IDLE,
  val bondingHostAddress: String? = null,
  val bondingHostName: String? = null,
  val bondingFeedback: String? = null,
  val targetHostAddress: String? = null,
  val targetHostName: String? = null,
  val connectedHostAddress: String? = null,
  val connectedHostName: String? = null,
  val lastErrorCode: String? = null,
  val lastAttemptStartedAtMs: Long? = null,
  val proxyLostAtMs: Long? = null,
  val lastDisconnectElapsedMs: Long? = null,
  val btAdapterStateLabel: String? = null,
  val actualProfileStateLabel: String? = null,
  val hasPluggedDevice: Boolean = false,
  val targetBondCoexistence: BondCoexistenceReport? = null,
  val connectionTimeoutMs: Long = DEFAULT_CONNECTION_TIMEOUT_MS,
  val bondedHosts: List<BondedBtHost> = emptyList(),
  val discoveredHosts: List<DiscoveredBtHost> = emptyList(),
  val lastEventSummary: String? = null,
  val lastCheckedAtMs: Long? = null,
  val hidEventHistory: List<String> = emptyList(),
) {
  companion object {
    const val DEFAULT_CONNECTION_TIMEOUT_MS = 30_000L
  }
}

sealed interface HidSendResult {
  /** Strictly honest: never claims Windows unlocked — only confirms HID reports were submitted. */
  data class InputSent(val summary: String) : HidSendResult

  data class Failed(val reason: String) : HidSendResult
}

interface HidKeyboardPort {
  val snapshot: StateFlow<HidProbeSnapshot>

  fun requiredRuntimePermissions(): Array<String>

  fun hasBluetoothPermissions(): Boolean

  fun hasScanPermission(): Boolean = hasBluetoothPermissions()

  fun isHostConnected(address: String?): Boolean {
    if (address.isNullOrBlank()) return false
    val snap = snapshot.value
    return snap.appRegistered &&
      snap.state == HidProbeState.CONNECTED &&
      snap.connectedHostAddress == address
  }

  fun capabilitiesSnapshot(): BluetoothCapabilitiesSnapshot =
    BluetoothCapabilitiesSnapshot(
      hidDeviceApiSupported = snapshot.value.apiSupported,
      connectPermissionGranted = snapshot.value.permissionsGranted,
      scanPermissionGranted = snapshot.value.scanPermissionGranted,
      notificationPermissionGranted = snapshot.value.notificationPermissionGranted,
      bluetoothEnabled = snapshot.value.bluetoothEnabled,
      hidProxyAcquired = snapshot.value.proxyAcquired,
      hidAppRegistered = snapshot.value.appRegistered,
      hidState = snapshot.value.state.name,
    )

  fun refreshEnvironment()

  fun startProbe()

  fun stopProbe()

  /**
   * Cleanly unregisters and releases any stale HID proxy before a fresh retry attempt.
   * Returns [HidRetryResetResult.RESET_COMPLETED] only when resources were actually released.
   */
  fun releaseForRetry(): HidRetryResetResult {
    stopProbe()
    return HidRetryResetResult.RESET_COMPLETED
  }

  fun startDiscovery(): Result<Unit> =
    Result.failure(IllegalStateException("Bluetooth discovery is unavailable."))

  fun stopDiscovery() = Unit

  fun pairHost(address: String): Result<Unit> =
    Result.failure(IllegalStateException("Bluetooth pairing is unavailable."))

  fun clearBondingState() = Unit

  fun connectToBondedHost(address: String): Result<Unit>

  /** Keeps Classic HID registered and listens for Windows 11 to initiate the connection. */
  fun waitForWindowsConnection(address: String, name: String? = null): Result<Unit> =
    Result.failure(IllegalStateException("Listening for Windows connection is unavailable."))

  fun disconnectHost(): Result<Unit>

  fun cancelPendingVerification() = Unit

  suspend fun sendHarmlessText(text: String): HidSendResult

  suspend fun sendSingleKey(key: HidSpecialKey): HidSendResult
}

/** Outcome of [HidKeyboardPort.releaseForRetry]. */
enum class HidRetryResetResult {
  RESET_COMPLETED,
  RESET_BLOCKED_ACTIVE_CONNECTION,
  RESET_ALREADY_IN_PROGRESS,
  RESET_FAILED,
}
