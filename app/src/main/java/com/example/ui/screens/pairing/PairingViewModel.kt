package com.example.ui.screens.pairing

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.model.DeviceCard
import com.example.core.model.PairingState
import com.example.core.ports.PairingMode
import com.example.diagnostics.DiagnosticSeverity
import com.example.diagnostics.DiagnosticsRecorder
import com.example.diagnostics.NoOpDiagnosticsRecorder
import com.example.hid.BondedBtHost
import com.example.hid.BondingStatus
import com.example.hid.DiscoveredBtHost
import com.example.hid.HidKeyboardPort
import com.example.hid.HidProbeSnapshot
import com.example.hid.HidProbeState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.example.hid.HidRetryResetResult

data class VerifiedHidHost(
  val address: String,
  val name: String,
)

enum class DeviceCompatibilityStatus(val label: String) {
  UNKNOWN("Paired device"),
  CHECKING("Checking compatibility…"),
  CONNECTED("Connected"),
  VERIFIED_DISCONNECTED("Disconnected"),
  NOT_PAIRED("Not paired"),
  CONFIRMED_UNSUPPORTED("This device isn't supported"),
}

data class BondedHostUiItem(
  val host: BondedBtHost,
  val displayName: String,
  val compatibility: DeviceCompatibilityStatus,
  val isPreviouslyVerified: Boolean,
)

enum class PairingVerificationStage {
  IDLE,
  BONDING,
  INITIALIZING_BT,
  REQUESTING_HID_PROFILE,
  REGISTERING_HID,
  HID_REGISTERED,
  WAITING_WINDOWS_CONNECTION,
  CONNECTING_HOST,
  CONNECTED,
  FAILED,
}

data class PairingUiState(
  val mode: PairingMode = PairingMode.EXISTING_DEVICE,
  val hidSnapshot: HidProbeSnapshot = HidProbeSnapshot(),
  val stage: PairingVerificationStage = PairingVerificationStage.IDLE,
  val verifyingHostAddress: String? = null,
  val verifyingHostName: String? = null,
  val verifiedHost: VerifiedHidHost? = null,
  val statusMessage: String? = null,
  val errorCode: String? = null,
  val feedbackMessage: String? = null,
  val canRetry: Boolean = false,
  val canWaitForWindows: Boolean = false,
  val elapsedSeconds: Int = 0,
  val timeoutSeconds: Int = (PairingViewModel.DEFAULT_CONNECTION_TIMEOUT_MS / 1000L).toInt(),
  val savedVerifiedByAddress: Map<String, DeviceCard> = emptyMap(),
  val confirmedUnsupportedAddresses: Set<String> = emptySet(),
) {
  val isBusy: Boolean
    get() =
      stage in
        setOf(
          PairingVerificationStage.BONDING,
          PairingVerificationStage.INITIALIZING_BT,
          PairingVerificationStage.REQUESTING_HID_PROFILE,
          PairingVerificationStage.REGISTERING_HID,
          PairingVerificationStage.HID_REGISTERED,
          PairingVerificationStage.WAITING_WINDOWS_CONNECTION,
          PairingVerificationStage.CONNECTING_HOST,
        )

  val showsVerificationCard: Boolean
    get() = stage != PairingVerificationStage.IDLE

  val eligibleBondedHosts: List<BondedHostUiItem>
    get() =
      hidSnapshot.bondedHosts
        .map { host ->
          val saved = savedVerifiedByAddress[host.address]
          val isVerified = saved != null && saved.pairingState == PairingState.PAIRED
          val compat =
            PairingViewModel.classifyBondedHost(
              host = host,
              snapshot = hidSnapshot,
              verifyingAddress = if (isBusy) verifyingHostAddress else null,
              isPreviouslyVerified = isVerified,
              confirmedUnsupportedAddresses = confirmedUnsupportedAddresses,
            )
          BondedHostUiItem(
            host = host,
            displayName = saved?.name?.takeIf { it.isNotBlank() } ?: host.name,
            compatibility = compat,
            isPreviouslyVerified = isVerified,
          )
        }
        .filter { item ->
          // Always keep previously verified saved devices visible even when disconnected.
          item.isPreviouslyVerified ||
            item.compatibility != DeviceCompatibilityStatus.CONFIRMED_UNSUPPORTED
        }
        .sortedWith(
          compareByDescending<BondedHostUiItem> {
              it.compatibility == DeviceCompatibilityStatus.CONNECTED
            }
            .thenByDescending { it.isPreviouslyVerified }
            .thenByDescending { it.host.isLikelyComputer }
            .thenBy { it.displayName.lowercase() }
        )

  val hiddenBondedUnsupportedCount: Int
    get() = (hidSnapshot.bondedHosts.size - eligibleBondedHosts.size).coerceAtLeast(0)

  val eligibleDiscoveredHosts: List<DiscoveredBtHost>
    get() =
      hidSnapshot.discoveredHosts.filter { host ->
        PairingViewModel.isCompatibleWindowsClass(host.deviceClassLabel, host.isLikelyComputer) &&
          host.address !in confirmedUnsupportedAddresses
      }

  val hiddenDiscoveredUnsupportedCount: Int
    get() = (hidSnapshot.discoveredHosts.size - eligibleDiscoveredHosts.size).coerceAtLeast(0)

  val currentStepIndex: Int
    get() =
      when {
        verifiedHost != null || stage == PairingVerificationStage.CONNECTED -> 2
        stage in
          setOf(
            PairingVerificationStage.INITIALIZING_BT,
            PairingVerificationStage.REQUESTING_HID_PROFILE,
            PairingVerificationStage.REGISTERING_HID,
            PairingVerificationStage.HID_REGISTERED,
            PairingVerificationStage.WAITING_WINDOWS_CONNECTION,
            PairingVerificationStage.CONNECTING_HOST,
            PairingVerificationStage.FAILED,
          ) -> 1
        else -> 0
      }
}

class PairingViewModel(
  private val hidPort: HidKeyboardPort,
  private val savedStateHandle: SavedStateHandle,
  private val diagnostics: DiagnosticsRecorder = NoOpDiagnosticsRecorder,
  private val savedDevicesFlow: Flow<List<DeviceCard>> = emptyFlow(),
  private val registrationTimeoutMs: Long = DEFAULT_REGISTRATION_TIMEOUT_MS,
  private val connectionTimeoutMs: Long = DEFAULT_CONNECTION_TIMEOUT_MS,
  private val connectSettleDelayMs: Long = DEFAULT_CONNECT_SETTLE_DELAY_MS,
  private val retryCooldownMs: Long = DEFAULT_RETRY_COOLDOWN_MS,
) : ViewModel() {

  private var connectDispatchedForAddress: String? = null
  private var lastAttemptAddress: String? = null
  private var lastAttemptName: String? = null
  private var registrationTimeoutJob: Job? = null
  private var connectionTimeoutJob: Job? = null
  private var elapsedTimerJob: Job? = null
  private var pendingConnectJob: Job? = null
  private var pendingRetryJob: Job? = null

  private val _uiState =
    MutableStateFlow(
      PairingUiState(
        mode =
          runCatching { savedStateHandle.get<String>(KEY_MODE)?.let(PairingMode::valueOf) }
            .getOrNull() ?: PairingMode.EXISTING_DEVICE,
        hidSnapshot = hidPort.snapshot.value,
        timeoutSeconds = (connectionTimeoutMs / 1000L).toInt().coerceAtLeast(1),
      )
    )
  val uiState: StateFlow<PairingUiState> = _uiState.asStateFlow()

  init {
    viewModelScope.launch {
      hidPort.snapshot.collect { snap ->
        handleSnapshotUpdate(snap)
      }
    }
    viewModelScope.launch {
      savedDevicesFlow.collect { devices ->
        val byAddress =
          devices
            .filter { !it.transportAddressReserved.isNullOrBlank() }
            .associateBy { it.transportAddressReserved.orEmpty() }
        _uiState.update { it.copy(savedVerifiedByAddress = byAddress) }
      }
    }
  }

  fun requiredPermissions(): Array<String> = hidPort.requiredRuntimePermissions()

  fun refreshEnvironment() {
    hidPort.refreshEnvironment()
  }

  fun setMode(mode: PairingMode) {
    if (mode == _uiState.value.mode) return
    if (mode == PairingMode.EXISTING_DEVICE && _uiState.value.hidSnapshot.isDiscovering) {
      hidPort.stopDiscovery()
    }
    savedStateHandle[KEY_MODE] = mode.name
    _uiState.update { it.copy(mode = mode, feedbackMessage = null) }
  }

  fun clearFeedback() {
    _uiState.update { it.copy(feedbackMessage = null) }
  }

  fun consumeVerifiedHost() {
    _uiState.update { it.copy(verifiedHost = null) }
  }

  fun onPause() {
    if (_uiState.value.hidSnapshot.isDiscovering) {
      hidPort.stopDiscovery()
    }
  }

  fun cancelVerification() {
    cancelTimeouts()
    connectDispatchedForAddress = null
    hidPort.cancelPendingVerification()
    hidPort.clearBondingState()
    _uiState.update {
      it.copy(
        stage = PairingVerificationStage.IDLE,
        verifyingHostAddress = null,
        verifyingHostName = null,
        statusMessage = null,
        errorCode = null,
        feedbackMessage = null,
        canRetry = false,
        canWaitForWindows = false,
        elapsedSeconds = 0,
      )
    }
  }

  fun retryVerification() {
    val address = lastAttemptAddress ?: return
    val name = lastAttemptName ?: "your laptop"
    val previousErrorCode = _uiState.value.errorCode
    val currentSnapshot = hidPort.snapshot.value
    val shouldResetProxy = previousErrorCode in FORCE_RESET_RETRY_CODES
    diagnostics.record(
      severity = DiagnosticSeverity.INFO,
      component = "PairingViewModel",
      operation = "retryVerification",
      errorCode = "HID_RETRY_REQUESTED",
      description =
        "Retry requested (previousErrorCode=${previousErrorCode ?: "none"}, " +
          "hidState=${currentSnapshot.state}, " +
          "profileState=${currentSnapshot.actualProfileStateLabel ?: "unknown"}, " +
          "resetRequested=$shouldResetProxy).",
      connectionState = _uiState.value.stage.name,
      previousState = _uiState.value.stage.name,
      newState = _uiState.value.stage.name,
      retrySafe = true,
    )
    if (shouldResetProxy) {
      // Decide the reset BEFORE touching timeouts or dispatch state. A refused reset means the
      // previous attempt is still live, so its timeout must keep running.
      when (hidPort.releaseForRetry()) {
        HidRetryResetResult.RESET_COMPLETED -> Unit
        HidRetryResetResult.RESET_BLOCKED_ACTIVE_CONNECTION -> {
          _uiState.update {
            it.copy(
              statusMessage = "Still connecting to your laptop. Please wait.",
              canRetry = false,
            )
          }
          return
        }
        HidRetryResetResult.RESET_ALREADY_IN_PROGRESS -> {
          _uiState.update {
            it.copy(
              statusMessage = "Bluetooth is already resetting. Please wait a moment.",
              canRetry = false,
            )
          }
          return
        }
        HidRetryResetResult.RESET_FAILED -> {
          enterFailure(
            code = "HID_RETRY_RESET_FAILED",
            message = "Could not reset the Bluetooth connection. Toggle Bluetooth off and on, then try again.",
            retryable = true,
          )
          return
        }
      }
    }
    cancelTimeouts()
    connectDispatchedForAddress = null
    if (shouldResetProxy) {
      if (retryCooldownMs > 0L) {
        _uiState.update {
          it.copy(
            stage = PairingVerificationStage.INITIALIZING_BT,
            verifyingHostAddress = address,
            verifyingHostName = name,
            statusMessage = "Resetting Bluetooth connection…",
            errorCode = null,
            canRetry = false,
            canWaitForWindows = false,
            elapsedSeconds = 0,
          )
        }
        pendingRetryJob =
          viewModelScope.launch {
            delay(retryCooldownMs)
            pendingRetryJob = null
            continueRetryVerification(address, name)
          }
        return
      }
    } else {
      hidPort.cancelPendingVerification()
    }
    continueRetryVerification(address, name)
  }

  private fun continueRetryVerification(address: String, name: String) {
    hidPort.refreshEnvironment()
    val snap = hidPort.snapshot.value
    if (!snap.apiSupported) {
      enterFailure(
        code = "HID_API_UNAVAILABLE",
        message = "This phone does not support the required Bluetooth keyboard connection.",
        retryable = false,
      )
      return
    }
    if (!snap.permissionsGranted) {
      enterFailure(
        code = "BT_PERMISSION_DENIED",
        message = "Allow Bluetooth permissions before trying again.",
        retryable = true,
      )
      return
    }
    if (!snap.bluetoothEnabled) {
      enterFailure(
        code = "BT_DISABLED",
        message = "Turn on Bluetooth before trying again.",
        retryable = true,
      )
      return
    }
    val stillBonded = snap.bondedHosts.any { it.address == address }
    if (!stillBonded && snap.bondedHosts.isNotEmpty()) {
      enterFailure(
        code = "HOST_UNAVAILABLE",
        message = "$name is no longer paired in Bluetooth Settings. Pair it again first.",
        retryable = false,
      )
      return
    }
    startHidVerification(address, name)
  }

  /**
   * Switches to a pull-friendly listening window where Android keeps the HID service registered
   * and waits for Windows 11 to initiate the connection from Bluetooth Settings.
   */
  fun waitForWindowsInitiatedConnection() {
    val address = _uiState.value.verifyingHostAddress ?: lastAttemptAddress ?: return
    val name = _uiState.value.verifyingHostName ?: lastAttemptName ?: "your laptop"
    val snap = hidPort.snapshot.value
    if (!snap.appRegistered || !snap.proxyAcquired) {
      retryVerification()
      return
    }
    cancelTimeouts()
    connectDispatchedForAddress = address
    lastAttemptAddress = address
    lastAttemptName = name
    _uiState.update {
      it.copy(
        stage = PairingVerificationStage.WAITING_WINDOWS_CONNECTION,
        verifyingHostAddress = address,
        verifyingHostName = name,
        statusMessage =
          "Open Bluetooth Settings on $name and select Connect on this phone.",
        errorCode = null,
        canRetry = false,
        canWaitForWindows = false,
        elapsedSeconds = 0,
      )
    }
    startConnectionTimeout(name)
    startElapsedTicker()
    val result = hidPort.waitForWindowsConnection(address, name)
    if (result.isFailure) {
      connectDispatchedForAddress = null
      enterFailure(
        code = "HID_CONNECT_REJECTED",
        message = "Bluetooth connection unavailable right now. Please try again.",
        retryable = true,
        allowWaitForWindows = false,
      )
    }
  }

  fun selectExistingHost(host: BondedBtHost) {
    if (!isCompatibleWindowsClass(host.deviceClassLabel, host.isLikelyComputer)) {
      markHostUnsupported(host.address, host.deviceClassLabel)
      _uiState.update {
        it.copy(feedbackMessage = "This device isn't supported. Choose a Windows laptop or PC.")
      }
      return
    }
    hidPort.refreshEnvironment()
    val snap = hidPort.snapshot.value
    if (!snap.apiSupported) {
      enterFailure(
        "HID_API_UNAVAILABLE",
        "This phone does not support the required Bluetooth keyboard connection.",
        retryable = false,
      )
      return
    }
    if (!snap.permissionsGranted) {
      diagnostics.record(
        severity = DiagnosticSeverity.WARNING,
        component = "Pairing",
        operation = "selectExistingHost",
        errorCode = "BT_PERMISSION_DENIED",
        description = "Bluetooth permissions missing when selecting existing Windows PC.",
        retrySafe = true,
      )
      _uiState.update {
        it.copy(feedbackMessage = "Allow Bluetooth permissions to connect.")
      }
      return
    }
    if (!snap.bluetoothEnabled) {
      diagnostics.record(
        severity = DiagnosticSeverity.WARNING,
        component = "Pairing",
        operation = "selectExistingHost",
        errorCode = "BT_DISABLED",
        description = "Bluetooth disabled when selecting existing Windows PC.",
        retrySafe = true,
      )
      _uiState.update { it.copy(feedbackMessage = "Turn on Bluetooth to connect.") }
      return
    }
    if (snap.isDiscovering) {
      hidPort.stopDiscovery()
    }
    val friendlyName =
      _uiState.value.savedVerifiedByAddress[host.address]?.name?.takeIf { it.isNotBlank() }
        ?: host.name
    startHidVerification(host.address, friendlyName)
  }

  fun reconnectHostByAddress(address: String, displayName: String) {
    hidPort.refreshEnvironment()
    val snap = hidPort.snapshot.value
    val bonded = snap.bondedHosts.firstOrNull { it.address == address }
    if (bonded != null) {
      startHidVerification(bonded.address, displayName.ifBlank { bonded.name })
    } else {
      lastAttemptAddress = address
      lastAttemptName = displayName
      _uiState.update {
        it.copy(
          mode = PairingMode.EXISTING_DEVICE,
          verifyingHostAddress = address,
          verifyingHostName = displayName,
          feedbackMessage = "$displayName isn't paired in Bluetooth Settings right now.",
        )
      }
    }
  }

  fun startNewDiscovery() {
    hidPort.refreshEnvironment()
    val snap = hidPort.snapshot.value
    if (!snap.apiSupported) {
      _uiState.update {
        it.copy(feedbackMessage = "Bluetooth connection unavailable on this phone.")
      }
      return
    }
    if (!hidPort.hasBluetoothPermissions() || !hidPort.hasScanPermission()) {
      _uiState.update {
        it.copy(
          feedbackMessage = "Allow nearby Bluetooth permissions to scan for your Windows PC."
        )
      }
      return
    }
    if (!snap.bluetoothEnabled) {
      _uiState.update { it.copy(feedbackMessage = "Turn on Bluetooth to scan for devices.") }
      return
    }
    val result = hidPort.startDiscovery()
    if (result.isFailure) {
      _uiState.update {
        it.copy(
          feedbackMessage =
            "Couldn't start scanning. You can also pair in Bluetooth Settings."
        )
      }
    } else {
      _uiState.update { it.copy(feedbackMessage = null) }
    }
  }

  fun stopNewDiscovery() {
    hidPort.stopDiscovery()
  }

  fun pairNewHost(host: DiscoveredBtHost) {
    if (!isCompatibleWindowsClass(host.deviceClassLabel, host.isLikelyComputer)) {
      markHostUnsupported(host.address, host.deviceClassLabel)
      _uiState.update {
        it.copy(feedbackMessage = "This device isn't supported. Choose a Windows laptop or PC.")
      }
      return
    }
    hidPort.refreshEnvironment()
    val snap = hidPort.snapshot.value
    if (!snap.permissionsGranted) {
      _uiState.update {
        it.copy(feedbackMessage = "Allow Bluetooth permissions before pairing.")
      }
      return
    }
    if (!snap.bluetoothEnabled) {
      _uiState.update { it.copy(feedbackMessage = "Turn on Bluetooth before pairing.") }
      return
    }
    hidPort.stopDiscovery()
    cancelTimeouts()
    connectDispatchedForAddress = null
    lastAttemptAddress = host.address
    lastAttemptName = host.name
    _uiState.update {
      it.copy(
        stage = PairingVerificationStage.BONDING,
        verifyingHostAddress = host.address,
        verifyingHostName = host.name,
        statusMessage = "Confirm the pairing prompt on your phone and ${host.name}.",
        errorCode = null,
        feedbackMessage = null,
        canRetry = false,
        canWaitForWindows = false,
        elapsedSeconds = 0,
      )
    }
    val result = hidPort.pairHost(host.address)
    if (result.isFailure) {
      enterFailure(
        code = "BT_CREATE_BOND_REJECTED",
        message = "Couldn't start pairing with ${host.name}. Try pairing in Bluetooth Settings.",
        retryable = true,
      )
    }
  }

  private fun markHostUnsupported(address: String, deviceClassLabel: String) {
    diagnostics.record(
      severity = DiagnosticSeverity.WARNING,
      component = "Pairing",
      operation = "compatibilityCheck",
      errorCode = "HOST_NOT_PC",
      description = "Excluded non-PC Bluetooth device class ($deviceClassLabel).",
      retrySafe = false,
    )
    _uiState.update {
      it.copy(confirmedUnsupportedAddresses = it.confirmedUnsupportedAddresses + address)
    }
  }

  private fun startHidVerification(address: String, name: String) {
    cancelTimeouts()
    connectDispatchedForAddress = null
    lastAttemptAddress = address
    lastAttemptName = name
    val snap = hidPort.snapshot.value
    val initialStage =
      when {
        snap.appRegistered &&
          snap.state == HidProbeState.CONNECTED &&
          snap.connectedHostAddress == address -> PairingVerificationStage.CONNECTED
        snap.appRegistered &&
          snap.state == HidProbeState.CONNECTING_HOST &&
          (snap.targetHostAddress == null || snap.targetHostAddress == address) ->
          PairingVerificationStage.CONNECTING_HOST
        snap.appRegistered && snap.state == HidProbeState.DISCONNECTING_HOST ->
          PairingVerificationStage.HID_REGISTERED
        snap.appRegistered -> PairingVerificationStage.HID_REGISTERED
        snap.state == HidProbeState.CONNECTING_PROXY ->
          PairingVerificationStage.REQUESTING_HID_PROFILE
        snap.state == HidProbeState.REGISTERING -> PairingVerificationStage.REGISTERING_HID
        else -> PairingVerificationStage.INITIALIZING_BT
      }

    val initialMsg =
      if (snap.appRegistered && snap.state == HidProbeState.DISCONNECTING_HOST) {
        "Waiting for previous connection with $name to finish closing…"
      } else {
        defaultMessageForStage(initialStage, name)
      }

    _uiState.update {
      it.copy(
        stage = initialStage,
        verifyingHostAddress = address,
        verifyingHostName = name,
        statusMessage = initialMsg,
        errorCode = null,
        feedbackMessage = null,
        canRetry = false,
        canWaitForWindows = false,
        elapsedSeconds = 0,
      )
    }

    when {
      snap.appRegistered &&
        snap.state == HidProbeState.CONNECTED &&
        snap.connectedHostAddress == address -> {
        emitVerifiedHost(address, snap.connectedHostName ?: name)
      }
      snap.appRegistered &&
        snap.state == HidProbeState.CONNECTING_HOST &&
        (snap.targetHostAddress == null || snap.targetHostAddress == address) -> {
        // Wait for the existing STATE_CONNECTING attempt; never fire a duplicate connect().
        connectDispatchedForAddress = address
        startConnectionTimeout(name)
        startElapsedTicker()
      }
      snap.appRegistered && snap.state == HidProbeState.DISCONNECTING_HOST -> {
        // Wait for STATE_DISCONNECTED before initiating any new connection attempt.
        startConnectionTimeout(name)
        startElapsedTicker()
      }
      snap.appRegistered -> {
        dispatchConnect(address, name)
      }
      else -> {
        startRegistrationTimeout(name)
        startElapsedTicker()
        hidPort.startProbe()
      }
    }
  }

  private fun dispatchConnect(address: String, name: String) {
    if (connectDispatchedForAddress == address) return
    cancelRegistrationTimeout()
    connectDispatchedForAddress = address
    _uiState.update {
      it.copy(
        stage = PairingVerificationStage.WAITING_WINDOWS_CONNECTION,
        statusMessage =
          "Connecting to $name. You can also select Connect on your laptop in Bluetooth Settings.",
        errorCode = null,
        canWaitForWindows = false,
        elapsedSeconds = 0,
      )
    }
    startConnectionTimeout(name)
    startElapsedTicker()

    val result = hidPort.connectToBondedHost(address)
    if (result.isFailure) {
      connectDispatchedForAddress = null
      val isBusy =
        result.exceptionOrNull()?.message?.contains("already in progress", ignoreCase = true) == true
      val code = if (isBusy) "HID_CONNECT_BUSY" else "HID_CONNECT_REJECTED"
      val msg =
        if (isBusy) {
          "Another connection attempt is still finishing. Cancel or wait a moment, then try again."
        } else {
          "Could not start connection to $name. Make sure your laptop is awake, then try again or connect from Windows Bluetooth Settings."
        }
      enterFailure(
        code = code,
        message = msg,
        retryable = true,
        allowWaitForWindows =
          !isBusy && hidPort.snapshot.value.appRegistered && hidPort.snapshot.value.proxyAcquired,
      )
    }
  }

  private fun emitVerifiedHost(address: String, name: String) {
    cancelTimeouts()
    connectDispatchedForAddress = null
    hidPort.clearBondingState()
    _uiState.update {
      it.copy(
        stage = PairingVerificationStage.CONNECTED,
        verifyingHostAddress = address,
        verifyingHostName = name,
        statusMessage = "Connected to $name.",
        errorCode = null,
        verifiedHost = VerifiedHidHost(address = address, name = name),
        feedbackMessage = null,
        canRetry = false,
        canWaitForWindows = false,
        elapsedSeconds = 0,
      )
    }
  }

  private fun enterFailure(
    code: String,
    message: String,
    retryable: Boolean,
    allowWaitForWindows: Boolean = false,
  ) {
    cancelTimeouts()
    connectDispatchedForAddress = null
    val previousStage = _uiState.value.stage
    val targetName = _uiState.value.verifyingHostName ?: lastAttemptName ?: "Windows PC"
    diagnostics.record(
      severity = DiagnosticSeverity.ERROR,
      component = "PairingViewModel",
      operation = "hidVerification",
      errorCode = code,
      description = message,
      connectionState = previousStage.name,
      previousState = previousStage.name,
      newState = PairingVerificationStage.FAILED.name,
      deviceState = "target=$targetName,retryable=$retryable",
      retrySafe = retryable,
    )
    _uiState.update {
      it.copy(
        stage = PairingVerificationStage.FAILED,
        statusMessage = message,
        errorCode = code,
        feedbackMessage = null,
        canRetry = retryable && lastAttemptAddress != null,
        canWaitForWindows = allowWaitForWindows && lastAttemptAddress != null,
        elapsedSeconds = 0,
      )
    }
  }

  private fun startElapsedTicker() {
    elapsedTimerJob?.cancel()
    elapsedTimerJob =
      viewModelScope.launch {
        while (true) {
          delay(1_000L)
          val busy = _uiState.value.isBusy
          if (!busy) break
          _uiState.update { it.copy(elapsedSeconds = it.elapsedSeconds + 1) }
        }
      }
  }

  private fun startRegistrationTimeout(name: String) {
    cancelRegistrationTimeout()
    registrationTimeoutJob =
      viewModelScope.launch {
        delay(registrationTimeoutMs)
        val stage = _uiState.value.stage
        if (stage in
          setOf(
            PairingVerificationStage.INITIALIZING_BT,
            PairingVerificationStage.REQUESTING_HID_PROFILE,
            PairingVerificationStage.REGISTERING_HID,
          )
        ) {
          hidPort.cancelPendingVerification()
          enterFailure(
            code = "HID_REGISTER_TIMEOUT",
            message =
              "Preparing the Bluetooth connection took too long. Toggle Bluetooth off and on, then try again.",
            retryable = true,
          )
        }
      }
  }

  private fun startConnectionTimeout(name: String) {
    cancelConnectionTimeout()
    connectionTimeoutJob =
      viewModelScope.launch {
        delay(connectionTimeoutMs)
        val stage = _uiState.value.stage
        if (stage in
          setOf(
            PairingVerificationStage.HID_REGISTERED,
            PairingVerificationStage.WAITING_WINDOWS_CONNECTION,
            PairingVerificationStage.CONNECTING_HOST,
          )
        ) {
          val registered = hidPort.snapshot.value.appRegistered
          hidPort.cancelPendingVerification()
          enterFailure(
            code = "HID_CONNECT_TIMEOUT",
            message =
              "Connection took too long for $name (${connectionTimeoutMs / 1000}s). Make sure your laptop is awake, then try again or select Connect in Windows Bluetooth Settings.",
            retryable = true,
            allowWaitForWindows = registered,
          )
        }
      }
  }

  private fun cancelRegistrationTimeout() {
    registrationTimeoutJob?.cancel()
    registrationTimeoutJob = null
  }

  private fun cancelConnectionTimeout() {
    connectionTimeoutJob?.cancel()
    connectionTimeoutJob = null
  }

  private fun cancelElapsedTimer() {
    elapsedTimerJob?.cancel()
    elapsedTimerJob = null
  }

  private fun cancelPendingConnect() {
    pendingConnectJob?.cancel()
    pendingConnectJob = null
  }

  private fun cancelPendingRetry() {
    pendingRetryJob?.cancel()
    pendingRetryJob = null
  }

  private fun cancelTimeouts() {
    cancelRegistrationTimeout()
    cancelConnectionTimeout()
    cancelElapsedTimer()
    cancelPendingConnect()
    cancelPendingRetry()
  }

  private fun handleSnapshotUpdate(snap: HidProbeSnapshot) {
    val current = _uiState.value
    _uiState.update { it.copy(hidSnapshot = snap) }

    val targetAddress = current.verifyingHostAddress ?: return
    val targetName = current.verifyingHostName ?: "your laptop"

    when (current.stage) {
      PairingVerificationStage.IDLE,
      PairingVerificationStage.CONNECTED -> return

      PairingVerificationStage.FAILED -> {
        // Keep failure card strictly honest if proxy drops or Bluetooth turns off after an earlier failure.
        val radioOff = snap.state == HidProbeState.BLUETOOTH_OFF || !snap.bluetoothEnabled
        val proxyLost =
          !radioOff &&
            (snap.state == HidProbeState.PROXY_UNAVAILABLE || !snap.appRegistered || !snap.proxyAcquired)
        if (radioOff && (current.canWaitForWindows || current.errorCode != "BT_DISABLED")) {
          _uiState.update {
            it.copy(
              canWaitForWindows = false,
              errorCode = "BT_DISABLED",
              statusMessage = "Bluetooth was turned off. Turn on Bluetooth, then tap Try Again.",
            )
          }
        } else if (proxyLost && current.canWaitForWindows) {
          _uiState.update {
            it.copy(
              canWaitForWindows = false,
              errorCode =
                if (snap.state == HidProbeState.PROXY_UNAVAILABLE) {
                  "HID_PROXY_DISCONNECTED"
                } else {
                  it.errorCode
                },
              statusMessage =
                if (snap.state == HidProbeState.PROXY_UNAVAILABLE) {
                  "Android disconnected the Bluetooth HID service. Tap Try Again to reconnect."
                } else {
                  it.statusMessage
                },
            )
          }
        }
        return
      }

      PairingVerificationStage.BONDING -> {
        if (snap.bondingHostAddress == targetAddress) {
          when (snap.bondingStatus) {
            BondingStatus.BONDED -> {
              // Normal OS bonding succeeded; now explicitly register and verify Classic HID.
              // Never treat BOND_BONDED as a working HID connection.
              startHidVerification(targetAddress, snap.bondingHostName ?: targetName)
            }
            BondingStatus.FAILED -> {
              enterFailure(
                code = "BT_BOND_FAILED",
                message = "Pairing with $targetName didn't complete. Try again or pair in Bluetooth Settings.",
                retryable = false,
              )
            }
            BondingStatus.IDLE,
            BondingStatus.BONDING -> Unit
          }
        }
      }

      PairingVerificationStage.INITIALIZING_BT,
      PairingVerificationStage.REQUESTING_HID_PROFILE,
      PairingVerificationStage.REGISTERING_HID,
      PairingVerificationStage.HID_REGISTERED,
      PairingVerificationStage.WAITING_WINDOWS_CONNECTION,
      PairingVerificationStage.CONNECTING_HOST -> {
        // Explicit success condition: registered AND connected AND matching intended host.
        if (
          snap.appRegistered &&
            snap.state == HidProbeState.CONNECTED &&
            snap.connectedHostAddress == targetAddress
        ) {
          emitVerifiedHost(targetAddress, snap.connectedHostName ?: targetName)
          return
        }

        // Failure states reported by the Android Bluetooth stack.
        if (
          snap.state in
            setOf(
              HidProbeState.UNAVAILABLE,
              HidProbeState.UNSUPPORTED,
              HidProbeState.PERMISSION_REQUIRED,
              HidProbeState.BLUETOOTH_OFF,
              HidProbeState.PROXY_UNAVAILABLE,
              HidProbeState.CONNECTION_REJECTED,
              HidProbeState.CONNECTION_TIMED_OUT,
              HidProbeState.VERIFICATION_FAILED,
              HidProbeState.ERROR,
            )
        ) {
          val code =
            snap.lastErrorCode
              ?: when (snap.state) {
                HidProbeState.UNAVAILABLE -> "HID_API_UNAVAILABLE"
                HidProbeState.UNSUPPORTED -> "HOST_NOT_SUPPORTED"
                HidProbeState.PERMISSION_REQUIRED -> "BT_PERMISSION_DENIED"
                HidProbeState.BLUETOOTH_OFF -> "BT_DISABLED"
                HidProbeState.PROXY_UNAVAILABLE -> "HID_PROXY_UNAVAILABLE"
                HidProbeState.CONNECTION_REJECTED -> "HID_CONNECT_REJECTED"
                HidProbeState.CONNECTION_TIMED_OUT -> "HID_CONNECT_TIMEOUT"
                else -> "HID_VERIFICATION_FAILED"
              }
          val friendlyMsg =
            when (snap.state) {
              HidProbeState.UNAVAILABLE ->
                "This phone does not support the required Bluetooth keyboard connection."
              HidProbeState.UNSUPPORTED -> "This device isn't supported."
              HidProbeState.PERMISSION_REQUIRED -> "Allow Bluetooth permissions to continue."
              HidProbeState.BLUETOOTH_OFF -> "Turn on Bluetooth to connect."
              HidProbeState.PROXY_UNAVAILABLE -> "Bluetooth connection unavailable right now."
              HidProbeState.CONNECTION_TIMED_OUT ->
                "Connection took too long for $targetName. Make sure it's awake and try again or select Connect in Windows Bluetooth Settings."
              HidProbeState.CONNECTION_REJECTED ->
                "Could not connect to $targetName. Keep Wallet open and select Connect in Windows Bluetooth Settings, or try again."
              else ->
                snap.detail.ifBlank { "Could not connect to $targetName." }
            }
          enterFailure(
            code = code,
            message = friendlyMsg,
            retryable = snap.state != HidProbeState.UNAVAILABLE && snap.state != HidProbeState.UNSUPPORTED,
            allowWaitForWindows =
              snap.appRegistered &&
                snap.proxyAcquired &&
                snap.state in
                  setOf(
                    HidProbeState.CONNECTION_REJECTED,
                    HidProbeState.CONNECTION_TIMED_OUT,
                    HidProbeState.VERIFICATION_FAILED,
                  ),
          )
          return
        }

        // Handle unexpected drop after connect() was already dispatched.
        if (
          connectDispatchedForAddress == targetAddress &&
            snap.state in setOf(HidProbeState.READY_DISCONNECTED, HidProbeState.DISCONNECTED) &&
            current.stage in
              setOf(
                PairingVerificationStage.WAITING_WINDOWS_CONNECTION,
                PairingVerificationStage.CONNECTING_HOST,
              )
        ) {
          enterFailure(
            code = "HID_DISCONNECTED_DURING_VERIFY",
            message =
              "$targetName disconnected before completing keyboard setup. Your existing Bluetooth pairing and Microsoft Phone Link were not modified. Try again or select Connect in Windows Bluetooth Settings.",
            retryable = true,
            allowWaitForWindows = snap.appRegistered && snap.proxyAcquired,
          )
          return
        }

        if (
          !snap.appRegistered &&
            snap.state == HidProbeState.IDLE &&
            current.stage in
              setOf(
                PairingVerificationStage.REGISTERING_HID,
                PairingVerificationStage.HID_REGISTERED,
                PairingVerificationStage.WAITING_WINDOWS_CONNECTION,
                PairingVerificationStage.CONNECTING_HOST,
              )
        ) {
          enterFailure(
            code = "HID_UNREGISTERED",
            message = "Bluetooth connection was interrupted. Please try again.",
            retryable = true,
          )
          return
        }

        // Connected to a DIFFERENT host than the intended Windows PC.
        if (
          snap.appRegistered &&
            snap.state == HidProbeState.CONNECTED &&
            snap.connectedHostAddress != null &&
            snap.connectedHostAddress != targetAddress
        ) {
          val otherName = snap.connectedHostName ?: "another device"
          enterFailure(
            code = "HID_HOST_MISMATCH",
            message =
              "Connected to $otherName instead of $targetName. Disconnect $otherName and try again.",
            retryable = true,
          )
          return
        }

        // Map live HID snapshot states to explicit UI stages.
        when (snap.state) {
          HidProbeState.INITIALIZING -> {
            _uiState.update {
              it.copy(
                stage = PairingVerificationStage.INITIALIZING_BT,
                statusMessage = defaultMessageForStage(PairingVerificationStage.INITIALIZING_BT, targetName),
              )
            }
          }
          HidProbeState.CONNECTING_PROXY -> {
            _uiState.update {
              it.copy(
                stage = PairingVerificationStage.REQUESTING_HID_PROFILE,
                statusMessage =
                  defaultMessageForStage(PairingVerificationStage.REQUESTING_HID_PROFILE, targetName),
              )
            }
          }
          HidProbeState.REGISTERING -> {
            _uiState.update {
              it.copy(
                stage = PairingVerificationStage.REGISTERING_HID,
                statusMessage = defaultMessageForStage(PairingVerificationStage.REGISTERING_HID, targetName),
              )
            }
          }
          HidProbeState.READY_DISCONNECTED -> {
            val stateAllowsConnect =
              snap.actualProfileStateLabel == null ||
                snap.actualProfileStateLabel == "STATE_DISCONNECTED"
            if (
              snap.appRegistered &&
                stateAllowsConnect &&
                connectDispatchedForAddress != targetAddress &&
                pendingConnectJob == null
            ) {
              cancelRegistrationTimeout()
              _uiState.update {
                it.copy(
                  stage = PairingVerificationStage.HID_REGISTERED,
                  statusMessage = "Preparing keyboard link to $targetName…",
                )
              }
              if (connectSettleDelayMs > 0L) {
                pendingConnectJob =
                  viewModelScope.launch {
                    delay(connectSettleDelayMs)
                    pendingConnectJob = null
                    val latest = hidPort.snapshot.value
                    val latestUi = _uiState.value
                    val latestAllowsConnect =
                      latest.actualProfileStateLabel == null ||
                        latest.actualProfileStateLabel == "STATE_DISCONNECTED"
                    if (
                      latestUi.verifyingHostAddress == targetAddress &&
                        latestUi.stage == PairingVerificationStage.HID_REGISTERED &&
                        latest.appRegistered &&
                        latest.bluetoothEnabled &&
                        latestAllowsConnect &&
                        latest.state == HidProbeState.READY_DISCONNECTED
                    ) {
                      dispatchConnect(targetAddress, targetName)
                    }
                  }
              } else {
                dispatchConnect(targetAddress, targetName)
              }
            }
          }
          HidProbeState.DISCONNECTING_HOST -> {
            cancelRegistrationTimeout()
            cancelPendingConnect()
            _uiState.update {
              it.copy(
                stage = PairingVerificationStage.HID_REGISTERED,
                statusMessage = "Waiting for previous connection with $targetName to finish closing…",
              )
            }
          }
          HidProbeState.WAITING_WINDOWS_CONNECTION -> {
            cancelRegistrationTimeout()
            _uiState.update {
              it.copy(
                stage = PairingVerificationStage.WAITING_WINDOWS_CONNECTION,
                statusMessage =
                  if (snap.waitingForWindowsPull) {
                    "Open Bluetooth Settings on $targetName and select Connect on this phone."
                  } else {
                    defaultMessageForStage(
                      PairingVerificationStage.WAITING_WINDOWS_CONNECTION,
                      targetName,
                    )
                  },
              )
            }
          }
          HidProbeState.CONNECTING_HOST -> {
            cancelRegistrationTimeout()
            cancelPendingConnect()
            connectDispatchedForAddress = targetAddress
            _uiState.update {
              it.copy(
                stage = PairingVerificationStage.CONNECTING_HOST,
                statusMessage = defaultMessageForStage(PairingVerificationStage.CONNECTING_HOST, targetName),
              )
            }
          }
          else -> Unit
        }
      }
    }
  }

  private fun defaultMessageForStage(stage: PairingVerificationStage, hostName: String): String =
    when (stage) {
      PairingVerificationStage.INITIALIZING_BT,
      PairingVerificationStage.REQUESTING_HID_PROFILE,
      PairingVerificationStage.REGISTERING_HID -> "Preparing connection…"
      PairingVerificationStage.HID_REGISTERED -> "Connecting to $hostName…"
      PairingVerificationStage.WAITING_WINDOWS_CONNECTION ->
        "Waiting for $hostName… You can also select Connect in Windows Bluetooth Settings."
      PairingVerificationStage.CONNECTING_HOST -> "Connecting to $hostName…"
      PairingVerificationStage.CONNECTED -> "Connected to $hostName."
      else -> "Preparing connection…"
    }

  override fun onCleared() {
    cancelTimeouts()
    super.onCleared()
  }

  companion object {
    private const val KEY_MODE = "pairing_mode"
    const val DEFAULT_REGISTRATION_TIMEOUT_MS = 12_000L
    const val DEFAULT_CONNECTION_TIMEOUT_MS = HidProbeSnapshot.DEFAULT_CONNECTION_TIMEOUT_MS
    const val DEFAULT_CONNECT_SETTLE_DELAY_MS = 300L
    const val DEFAULT_RETRY_COOLDOWN_MS = 400L

    private val FORCE_RESET_RETRY_CODES =
      setOf(
        "HID_DISCONNECTED_DURING_VERIFY",
        "HID_CONNECT_REJECTED",
        "HID_CONNECT_EXCEPTION",
        "HID_CONNECT_BUSY",
        "HID_CONNECT_TIMEOUT",
        "HID_PROXY_DISCONNECTED",
        "HID_PROXY_UNAVAILABLE",
        "HID_PROXY_TIMEOUT",
        "HID_PROXY_REJECTED",
        "HID_UNREGISTERED",
        "HID_REGISTER_REJECTED",
        "HID_REGISTER_TIMEOUT",
        "HID_REGISTER_EXCEPTION",
        "HID_VIRTUAL_CABLE_UNPLUG",
      )

    fun isCompatibleWindowsClass(deviceClassLabel: String, isLikelyComputer: Boolean): Boolean =
      isLikelyComputer || deviceClassLabel == "Other"

    fun classifyBondedHost(
      host: BondedBtHost,
      snapshot: HidProbeSnapshot,
      verifyingAddress: String?,
      isPreviouslyVerified: Boolean,
      confirmedUnsupportedAddresses: Set<String> = emptySet(),
    ): DeviceCompatibilityStatus =
      when {
        verifyingAddress == host.address -> DeviceCompatibilityStatus.CHECKING
        snapshot.appRegistered &&
          snapshot.state == HidProbeState.CONNECTED &&
          snapshot.connectedHostAddress == host.address -> DeviceCompatibilityStatus.CONNECTED
        isPreviouslyVerified -> DeviceCompatibilityStatus.VERIFIED_DISCONNECTED
        host.address in confirmedUnsupportedAddresses ->
          DeviceCompatibilityStatus.CONFIRMED_UNSUPPORTED
        !isCompatibleWindowsClass(host.deviceClassLabel, host.isLikelyComputer) ->
          DeviceCompatibilityStatus.CONFIRMED_UNSUPPORTED
        else -> DeviceCompatibilityStatus.UNKNOWN
      }
  }
}
