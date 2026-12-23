package com.example.hid

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppQosSettings
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.example.R
import com.example.core.model.WalletLogger
import com.example.diagnostics.BluetoothCapabilitiesSnapshot
import com.example.diagnostics.DiagnosticSeverity
import com.example.diagnostics.DiagnosticsManager
import com.example.diagnostics.DiagnosticsRecorder
import com.example.diagnostics.NoOpDiagnosticsRecorder
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Process-local real controller managing Android's Bluetooth Classic [BluetoothHidDevice]
 * profile proxy with explicit registration/connection states, strict timeouts, duplicate-session
 * guards, full resource cleanup, and privacy-safe diagnostic logging.
 *
 * Strictly safe & honest:
 * - Zero credential storage, PIN/password inputs, or automatic login.
 * - Never treats BLE connectivity or ordinary Bluetooth bonding as Classic HID success.
 * - Always transmits [HidKeymap.RELEASE_REPORT] in `finally` to prevent stuck keys.
 */
class AndroidHidKeyboardManager(
  context: Context,
  initialDiagnostics: DiagnosticsRecorder = NoOpDiagnosticsRecorder,
) : HidKeyboardPort {
  private val appContext = context.applicationContext
  private val sendMutex = Mutex()
  private val stateLock = Any()
  private val callbackExecutor = Executors.newSingleThreadExecutor()
  private val mainHandler = Handler(Looper.getMainLooper())

  @Volatile private var diagnostics: DiagnosticsRecorder = initialDiagnostics

  private val _snapshot = MutableStateFlow(HidProbeSnapshot())
  override val snapshot: StateFlow<HidProbeSnapshot> = _snapshot.asStateFlow()

  @Volatile private var hidDevice: BluetoothHidDevice? = null
  @Volatile private var connectedDevice: BluetoothDevice? = null
  @Volatile private var serviceStartRequested: Boolean = false
  @Volatile private var proxyRequested: Boolean = false
  @Volatile private var registrationInFlight: Boolean = false
  @Volatile private var discoveryReceiverRegistered: Boolean = false
  @Volatile private var pendingBondAddress: String? = null
  @Volatile private var pendingConnectAddress: String? = null
  @Volatile private var pendingConnectName: String? = null
  @Volatile private var lastTimedOutAddress: String? = null
  @Volatile private var lastTimedOutAtMs: Long = 0L
  @Volatile private var lastConnectDispatchedAtMs: Long = 0L
  @Volatile private var lastConnectingAtMs: Long = 0L
  @Volatile private var lastPluggedDevicePresent: Boolean = false
  @Volatile private var cleanupInProgress: Boolean = false
  @Volatile private var retryResetInProgress: Boolean = false
  @Volatile private var attemptGeneration: Long = 0L
  @Volatile private var pendingCloseProxy: BluetoothHidDevice? = null

  private var serviceStartTimeoutRunnable: Runnable? = null
  private var proxyTimeoutRunnable: Runnable? = null
  private var registrationTimeoutRunnable: Runnable? = null
  private var connectionTimeoutRunnable: Runnable? = null
  private var pendingCloseProxyRunnable: Runnable? = null

  private val lastCallbackStateByAddress = HashMap<String, Int>()
  private val discoveredMap = LinkedHashMap<String, BluetoothDevice>()
  private val hidHistoryBuffer = ArrayDeque<String>(MAX_HID_HISTORY)

  private val bluetoothManager: BluetoothManager?
    get() = appContext.getSystemService(BluetoothManager::class.java)

  private val bluetoothAdapter: BluetoothAdapter?
    get() = bluetoothManager?.adapter

  fun attachDiagnostics(recorder: DiagnosticsRecorder) {
    diagnostics = recorder
  }

  override fun requiredRuntimePermissions(): Array<String> =
    buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
          add(Manifest.permission.BLUETOOTH_SCAN)
          add(Manifest.permission.BLUETOOTH_CONNECT)
          add(Manifest.permission.BLUETOOTH_ADVERTISE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          add(Manifest.permission.POST_NOTIFICATIONS)
        }
      }
      .toTypedArray()

  override fun hasBluetoothPermissions(): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
    return hasPermission(Manifest.permission.BLUETOOTH_CONNECT) &&
      hasPermission(Manifest.permission.BLUETOOTH_ADVERTISE)
  }

  override fun hasScanPermission(): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
    return hasPermission(Manifest.permission.BLUETOOTH_SCAN)
  }

  private fun hasPermission(permission: String): Boolean =
    ContextCompat.checkSelfPermission(appContext, permission) == PackageManager.PERMISSION_GRANTED

  private fun hasNotificationPermission(): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      hasPermission(Manifest.permission.POST_NOTIFICATIONS)
    } else {
      true
    }

  private fun isHidApiSupported(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
      appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH) &&
      bluetoothAdapter != null

  override fun capabilitiesSnapshot(): BluetoothCapabilitiesSnapshot {
    val snap = _snapshot.value
    val pm = appContext.packageManager
    return BluetoothCapabilitiesSnapshot(
      hasClassicBluetoothFeature = pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH),
      hasBleFeature = pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE),
      hidDeviceApiSupported = isHidApiSupported(),
      connectPermissionGranted =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) true
        else hasPermission(Manifest.permission.BLUETOOTH_CONNECT),
      scanPermissionGranted = hasScanPermission(),
      advertisePermissionGranted =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) true
        else hasPermission(Manifest.permission.BLUETOOTH_ADVERTISE),
      notificationPermissionGranted = hasNotificationPermission(),
      bluetoothEnabled = snap.bluetoothEnabled,
      hidProxyAcquired = snap.proxyAcquired,
      hidAppRegistered = snap.appRegistered,
      hidState = snap.state.name,
    )
  }

  @SuppressLint("MissingPermission")
  override fun refreshEnvironment() {
    val apiOk = isHidApiSupported()
    val btPermOk = hasBluetoothPermissions()
    val scanPermOk = hasScanPermission()
    val notifPermOk = hasNotificationPermission()
    val btEnabled =
      if (apiOk) runCatching { bluetoothAdapter?.isEnabled == true }.getOrDefault(false) else false
    val btStateLabel =
      if (apiOk) adapterStateLabel(runCatching { bluetoothAdapter?.state }.getOrNull()) else "UNAVAILABLE"
    val bonded = if (apiOk && btPermOk && btEnabled) readBondedHosts() else emptyList()

    _snapshot.update { current ->
      val nextState =
        when {
          !apiOk -> HidProbeState.UNAVAILABLE
          !btPermOk -> HidProbeState.PERMISSION_REQUIRED
          !btEnabled -> HidProbeState.BLUETOOTH_OFF
          current.state in
            setOf(
              HidProbeState.UNAVAILABLE,
              HidProbeState.PERMISSION_REQUIRED,
              HidProbeState.BLUETOOTH_OFF,
            ) -> HidProbeState.IDLE
          else -> current.state
        }
      val nextDetail =
        when (nextState) {
          HidProbeState.UNAVAILABLE ->
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
              "Bluetooth HID Device API requires Android 9 (API 28) or newer."
            } else {
              "This device does not expose Classic Bluetooth hardware."
            }
          HidProbeState.PERMISSION_REQUIRED ->
            "Grant Bluetooth Connect and Advertise permissions to verify Classic HID."
          HidProbeState.BLUETOOTH_OFF ->
            "Turn on Bluetooth to verify Classic HID and connect to a bonded Windows PC."
          HidProbeState.IDLE ->
            "Ready to verify Bluetooth Classic HID on this phone."
          else -> current.detail
        }
      current.copy(
        state = nextState,
        detail = nextDetail,
        apiSupported = apiOk,
        permissionsGranted = btPermOk,
        scanPermissionGranted = scanPermOk,
        notificationPermissionGranted = notifPermOk,
        bluetoothEnabled = btEnabled,
        btAdapterStateLabel = btStateLabel,
        bondedHosts = bonded,
      )
    }
  }

  override fun startProbe() {
    refreshEnvironment()
    val current = _snapshot.value
    if (!current.apiSupported) {
      logDiagnostic(
        severity = DiagnosticSeverity.ERROR,
        operation = "startProbe",
        errorCode = "HID_API_UNAVAILABLE",
        description = current.detail,
        retrySafe = false,
      )
      return
    }
    if (!current.permissionsGranted) {
      logDiagnostic(
        severity = DiagnosticSeverity.WARNING,
        operation = "startProbe",
        errorCode = "BT_PERMISSION_DENIED",
        description = "Bluetooth Connect/Advertise permission missing before HID probe.",
        retrySafe = true,
      )
      return
    }
    if (!current.bluetoothEnabled) {
      logDiagnostic(
        severity = DiagnosticSeverity.WARNING,
        operation = "startProbe",
        errorCode = "BT_DISABLED",
        description = "Bluetooth radio is turned off.",
        retrySafe = true,
      )
      return
    }

    val gen: Long
    synchronized(stateLock) {
      if (retryResetInProgress || registrationInFlight || proxyRequested || serviceStartRequested) {
        return
      }
      if (hidDevice != null && _snapshot.value.appRegistered) {
        // Already acquired and registered — avoid duplicate registerApp().
        return
      }
      attemptGeneration += 1L
      gen = attemptGeneration
      serviceStartRequested = true
    }

    val previous = _snapshot.value.state
    appendHistory("INIT: Initializing Bluetooth HID service (attempt #$gen)")
    _snapshot.update {
      it.copy(
        state = HidProbeState.INITIALIZING,
        previousState = previous,
        detail = "Initializing Bluetooth HID service…",
        lastErrorCode = null,
        waitingForWindowsPull = false,
        registrationInFlight = false,
        lastCheckedAtMs = System.currentTimeMillis(),
        hidEventHistory = snapshotHistory(),
      )
    }
    logDiagnostic(
      severity = DiagnosticSeverity.INFO,
      operation = "startProbe",
      errorCode = "HID_INIT",
      description = "Initializing Bluetooth Classic HID service (attempt #$gen).",
      connectionState = HidProbeState.INITIALIZING.name,
      previousState = previous.name,
      newState = HidProbeState.INITIALIZING.name,
      retrySafe = true,
    )
    scheduleServiceStartTimeout(gen)

    runCatching {
        val intent =
          Intent(appContext, WalletHidForegroundService::class.java).apply {
            action = WalletHidForegroundService.ACTION_START_PROBE
          }
        ContextCompat.startForegroundService(appContext, intent)
      }
      .onFailure { err ->
        cancelAllTimeouts()
        synchronized(stateLock) { serviceStartRequested = false }
        WalletLogger.warn("HidProbe", "Foreground service launch failed: ${err.javaClass.simpleName}")
        val msg =
          "Could not start HID foreground service (${err.javaClass.simpleName}). " +
            "Keep Wallet open and check Battery Saver restrictions."
        failVerification(
          errorCode = "HID_FGS_LAUNCH_FAILED",
          detail = msg,
          throwable = err,
          releaseResources = true,
        )
      }
  }

  override fun stopProbe() {
    cancelAllTimeouts()
    runCatching {
      val intent =
        Intent(appContext, WalletHidForegroundService::class.java).apply {
          action = WalletHidForegroundService.ACTION_STOP_PROBE
        }
      appContext.startService(intent)
    }
    val previous = _snapshot.value.state
    releaseProxyInternal()
    appendHistory("STOP: HID service stopped by user/cleanup")
    _snapshot.update {
      it.copy(
        state = HidProbeState.IDLE,
        previousState = previous,
        detail = "HID probe service stopped.",
        proxyAcquired = false,
        appRegistered = false,
        registrationInFlight = false,
        serviceRunning = false,
        waitingForWindowsPull = false,
        targetHostAddress = null,
        targetHostName = null,
        connectedHostAddress = null,
        connectedHostName = null,
        lastAttemptStartedAtMs = null,
        lastEventSummary = "Service stopped.",
        hidEventHistory = snapshotHistory(),
      )
    }
    logDiagnostic(
      severity = DiagnosticSeverity.INFO,
      operation = "stopProbe",
      errorCode = "HID_STOP",
      description = "Bluetooth HID service stopped and resources released.",
      connectionState = HidProbeState.IDLE.name,
      previousState = previous.name,
      newState = HidProbeState.IDLE.name,
      retrySafe = true,
    )
  }

  override fun releaseForRetry(): HidRetryResetResult {
    val previous = _snapshot.value.state
    var inProgress = false
    val resetAllowed =
      synchronized(stateLock) {
        inProgress = retryResetInProgress
        val current = _snapshot.value
        val actualProfileState =
          HidConnectionStatePolicy.fromLabel(current.actualProfileStateLabel)
        val allowed =
          !retryResetInProgress &&
            !cleanupInProgress &&
            HidConnectionStatePolicy.canReleaseForRetry(
              pendingConnectAddress = pendingConnectAddress,
              probeState = current.state,
              profileState = actualProfileState,
              connectedDevicePresent = connectedDevice != null,
            )
        if (allowed) {
          // Reserve the lifecycle while cleanup runs so a concurrent connect cannot start.
          retryResetInProgress = true
          attemptGeneration += 1L
          lastTimedOutAddress = null
          lastConnectDispatchedAtMs = 0L
          lastConnectingAtMs = 0L
        }
        allowed
      }

    if (inProgress) {
      appendHistory("RESET_SKIPPED: another retry reset is already in progress")
      return HidRetryResetResult.RESET_ALREADY_IN_PROGRESS
    }
    if (!resetAllowed) {
      val current = _snapshot.value
      val pending = synchronized(stateLock) { pendingConnectAddress != null }
      val message = "Kept HID registration and proxy because a connection is still pending or active."
      appendHistory(
        "RESET_SKIPPED: $message (state=${current.state}, profile=${current.actualProfileStateLabel ?: "unknown"}, pending=$pending)"
      )
      _snapshot.update {
        it.copy(
          lastEventSummary = message,
          lastCheckedAtMs = System.currentTimeMillis(),
          hidEventHistory = snapshotHistory(),
        )
      }
      logDiagnostic(
        severity = DiagnosticSeverity.WARNING,
        operation = "releaseForRetry",
        errorCode = "HID_RETRY_RESET_BLOCKED",
        description =
          "$message Current state=${current.state}, profile=${current.actualProfileStateLabel ?: "unknown"}, pending=$pending.",
        connectionState = current.state.name,
        previousState = current.previousState?.name,
        newState = current.state.name,
        retrySafe = true,
      )
      return HidRetryResetResult.RESET_BLOCKED_ACTIVE_CONNECTION
    }

    try {
      cancelAllTimeouts()
      releaseProxyInternal(deferCloseProxy = true)
      stopForegroundNotificationOnly()
      appendHistory("RESET: Released HID registration and proxy for clean retry")
      _snapshot.update {
        it.copy(
          state = HidProbeState.IDLE,
          previousState = previous,
          detail = "Resetting Bluetooth connection for retry…",
          proxyAcquired = false,
          appRegistered = false,
          registrationInFlight = false,
          serviceRunning = false,
          waitingForWindowsPull = false,
          hasPluggedDevice = false,
          targetHostAddress = null,
          targetHostName = null,
          connectedHostAddress = null,
          connectedHostName = null,
          lastAttemptStartedAtMs = null,
          lastErrorCode = null,
          lastEventSummary = "Released HID resources for retry.",
          hidEventHistory = snapshotHistory(),
        )
      }
      logDiagnostic(
        severity = DiagnosticSeverity.INFO,
        operation = "releaseForRetry",
        errorCode = "HID_RETRY_RESET",
        description = "Released stale HID registration and proxy after confirming no HID connection was pending or active.",
        connectionState = HidProbeState.IDLE.name,
        previousState = previous.name,
        newState = HidProbeState.IDLE.name,
        retrySafe = true,
      )
    } catch (err: Throwable) {
      appendHistory("RESET_FAILED: ${err.javaClass.simpleName}")
      return HidRetryResetResult.RESET_FAILED
    } finally {
      synchronized(stateLock) { retryResetInProgress = false }
    }
    return HidRetryResetResult.RESET_COMPLETED
  }

  override fun cancelPendingVerification() {
    cancelConnectionTimeout()
    val previous = _snapshot.value.state
    val wasRegisteringOrStarting =
      synchronized(stateLock) {
        val pending = serviceStartRequested || proxyRequested || registrationInFlight
        pendingConnectAddress = null
        pendingConnectName = null
        pendingBondAddress = null
        lastTimedOutAddress = null
        attemptGeneration += 1L
        pending
      }
    if (wasRegisteringOrStarting) {
      appendHistory("CANCEL: Cancelled pending HID registration/startup; releasing proxy")
      releaseProxyInternal()
      _snapshot.update {
        it.copy(
          state = HidProbeState.IDLE,
          previousState = previous,
          detail = "Connection cancelled.",
          proxyAcquired = false,
          appRegistered = false,
          registrationInFlight = false,
          waitingForWindowsPull = false,
          targetHostAddress = null,
          targetHostName = null,
          connectedHostAddress = null,
          connectedHostName = null,
          lastAttemptStartedAtMs = null,
          lastErrorCode = null,
          bondingStatus = BondingStatus.IDLE,
          bondingHostAddress = null,
          bondingHostName = null,
          bondingFeedback = null,
          hidEventHistory = snapshotHistory(),
        )
      }
      logDiagnostic(
        severity = DiagnosticSeverity.INFO,
        operation = "cancelPendingVerification",
        errorCode = "HID_CANCEL",
        description = "Cancelled pending HID initialization/registration and released proxy.",
        connectionState = HidProbeState.IDLE.name,
        previousState = previous.name,
        newState = HidProbeState.IDLE.name,
        retrySafe = true,
      )
    } else {
      val nextState = if (_snapshot.value.appRegistered) HidProbeState.READY_DISCONNECTED else HidProbeState.IDLE
      appendHistory("CANCEL: Cancelled pending host connection attempt")
      _snapshot.update {
        it.copy(
          state = nextState,
          previousState = previous,
          detail =
            if (it.appRegistered) "Ready to connect to your Windows laptop."
            else "Connection cancelled.",
          waitingForWindowsPull = false,
          targetHostAddress = null,
          targetHostName = null,
          lastAttemptStartedAtMs = null,
          lastErrorCode = null,
          bondingStatus = BondingStatus.IDLE,
          bondingHostAddress = null,
          bondingHostName = null,
          bondingFeedback = null,
          hidEventHistory = snapshotHistory(),
        )
      }
      logDiagnostic(
        severity = DiagnosticSeverity.INFO,
        operation = "cancelPendingVerification",
        errorCode = "HID_CANCEL",
        description = "Cancelled pending host connection attempt (HID registration retained=${_snapshot.value.appRegistered}).",
        connectionState = nextState.name,
        previousState = previous.name,
        newState = nextState.name,
        retrySafe = true,
      )
    }
  }

  internal fun onServiceStarted() {
    cancelServiceStartTimeout()
    synchronized(stateLock) { serviceStartRequested = false }
    ensureBluetoothReceiverRegistered()
    _snapshot.update { it.copy(serviceRunning = true) }
    acquireHidProxyAndRegister()
  }

  internal fun onServiceStartForegroundFailed(throwable: Throwable) {
    cancelAllTimeouts()
    synchronized(stateLock) { serviceStartRequested = false }
    failVerification(
      errorCode = "HID_FGS_START_FOREGROUND_FAILED",
      detail =
        "Android refused to start the connected-device foreground service " +
          "(${throwable.javaClass.simpleName}). Check Bluetooth permissions and retry.",
      throwable = throwable,
      releaseResources = true,
    )
  }

  internal fun onServiceDestroyed() {
    cancelAllTimeouts()
    releaseProxyInternal()
    _snapshot.update {
      it.copy(
        serviceRunning = false,
        proxyAcquired = false,
        appRegistered = false,
        registrationInFlight = false,
        connectedHostAddress = null,
        connectedHostName = null,
        targetHostAddress = null,
        targetHostName = null,
      )
    }
  }

  @SuppressLint("MissingPermission")
  private fun acquireHidProxyAndRegister() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
    val adapter = bluetoothAdapter ?: run {
      failVerification(
        errorCode = "BT_ADAPTER_NULL",
        detail = "Bluetooth adapter is unavailable on this device.",
        releaseResources = true,
        targetState = HidProbeState.UNAVAILABLE,
      )
      return
    }

    val existingProxy = hidDevice
    if (existingProxy != null) {
      if (_snapshot.value.appRegistered || registrationInFlight) {
        return
      }
      registerSdpApp(existingProxy)
      return
    }

    val gen: Long
    synchronized(stateLock) {
      if (proxyRequested) return
      proxyRequested = true
      gen = attemptGeneration
    }

    val previous = _snapshot.value.state
    appendHistory("PROXY: Requesting BluetoothProfile.HID_DEVICE proxy (attempt #$gen)")
    _snapshot.update {
      it.copy(
        state = HidProbeState.CONNECTING_PROXY,
        previousState = previous,
        detail = "Requesting HID profile from Android Bluetooth service…",
        lastErrorCode = null,
        lastCheckedAtMs = System.currentTimeMillis(),
        hidEventHistory = snapshotHistory(),
      )
    }
    logDiagnostic(
      severity = DiagnosticSeverity.INFO,
      operation = "acquireHidProxy",
      errorCode = "HID_PROXY_REQUESTED",
      description = "Requested BluetoothProfile.HID_DEVICE proxy (attempt #$gen).",
      connectionState = HidProbeState.CONNECTING_PROXY.name,
      previousState = previous.name,
      newState = HidProbeState.CONNECTING_PROXY.name,
      retrySafe = true,
    )
    scheduleProxyTimeout(gen)

    val requested =
      runCatching {
          adapter.getProfileProxy(appContext, profileListener, BluetoothProfile.HID_DEVICE)
        }
        .getOrElse { err ->
          cancelProxyTimeout()
          synchronized(stateLock) { proxyRequested = false }
          failVerification(
            errorCode = "HID_PROXY_EXCEPTION",
            detail = "getProfileProxy(HID_DEVICE) threw ${err.javaClass.simpleName}.",
            throwable = err,
            releaseResources = true,
            targetState = HidProbeState.PROXY_UNAVAILABLE,
          )
          return
        }
    if (!requested) {
      cancelProxyTimeout()
      synchronized(stateLock) { proxyRequested = false }
      failVerification(
        errorCode = "HID_PROXY_REJECTED",
        detail =
          "getProfileProxy(HID_DEVICE) returned false. This phone's Bluetooth stack may not expose the HID Device role.",
        releaseResources = true,
        targetState = HidProbeState.PROXY_UNAVAILABLE,
      )
    }
  }

  private val profileListener =
    object : BluetoothProfile.ServiceListener {
      override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
        if (profile != BluetoothProfile.HID_DEVICE) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        cancelProxyTimeout()
        synchronized(stateLock) { proxyRequested = false }
        val device = proxy as? BluetoothHidDevice
        if (device == null) {
          runCatching { bluetoothAdapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, proxy) }
          failVerification(
            errorCode = "HID_PROXY_TYPE_MISMATCH",
            detail = "Android returned an unexpected Bluetooth profile proxy instead of HID_DEVICE.",
            releaseResources = true,
            targetState = HidProbeState.PROXY_UNAVAILABLE,
          )
          return
        }
        cancelPendingCloseProxyIfSame(device)
        hidDevice = device
        appendHistory("PROXY_OK: HID_DEVICE profile proxy acquired")
        _snapshot.update {
          it.copy(
            proxyAcquired = true,
            proxyLostAtMs = null,
            bondedHosts = if (hasBluetoothPermissions()) readBondedHosts() else emptyList(),
            lastEventSummary = "HID_DEVICE proxy acquired.",
            lastCheckedAtMs = System.currentTimeMillis(),
            hidEventHistory = snapshotHistory(),
          )
        }
        logDiagnostic(
          severity = DiagnosticSeverity.INFO,
          operation = "onServiceConnected",
          errorCode = "HID_PROXY_ACQUIRED",
          description = "BluetoothProfile.HID_DEVICE proxy acquired successfully.",
          connectionState = _snapshot.value.state.name,
          previousState = _snapshot.value.previousState?.name,
          newState = _snapshot.value.state.name,
          retrySafe = true,
        )
        registerSdpApp(device)
      }

      @SuppressLint("MissingPermission")
      override fun onServiceDisconnected(profile: Int) {
        if (profile != BluetoothProfile.HID_DEVICE) return
        cancelAllTimeouts()
        val nowMs = System.currentTimeMillis()
        val previous = _snapshot.value.state
        val btStateInt = runCatching { bluetoothAdapter?.state }.getOrNull()
        val btStateLabel = adapterStateLabel(btStateInt)
        val btStillOn = btStateInt == BluetoothAdapter.STATE_ON
        val elapsedSinceConnect =
          if (lastConnectDispatchedAtMs > 0L) (nowMs - lastConnectDispatchedAtMs).coerceAtLeast(0L)
          else null
        synchronized(stateLock) {
          serviceStartRequested = false
          proxyRequested = false
          registrationInFlight = false
          pendingConnectAddress = null
          pendingConnectName = null
          lastConnectDispatchedAtMs = 0L
          lastConnectingAtMs = 0L
          lastPluggedDevicePresent = false
          lastCallbackStateByAddress.clear()
        }
        hidDevice = null
        connectedDevice = null
        stopForegroundNotificationOnly()
        val causeHint =
          if (!btStillOn) {
            "bt_radio_${btStateLabel.lowercase()}"
          } else {
            "unexpected_stack_proxy_drop"
          }
        val nextState =
          if (!btStillOn) HidProbeState.BLUETOOTH_OFF else HidProbeState.PROXY_UNAVAILABLE
        val nextErrorCode =
          if (!btStillOn) "BT_DISABLED" else "HID_PROXY_DISCONNECTED"
        val detailMsg =
          if (!btStillOn) {
            "Bluetooth was turned off while the keyboard service was active."
          } else {
            "Android disconnected the Bluetooth HID service unexpectedly. Keep Battery Saver set to No restrictions and try again."
          }
        appendHistory("PROXY_LOST: HID_DEVICE disconnected (bt=$btStateLabel, reason=$causeHint)")
        _snapshot.update {
          it.copy(
            state = nextState,
            previousState = previous,
            detail = detailMsg,
            bluetoothEnabled = btStillOn,
            btAdapterStateLabel = btStateLabel,
            proxyAcquired = false,
            appRegistered = false,
            registrationInFlight = false,
            serviceRunning = false,
            waitingForWindowsPull = false,
            hasPluggedDevice = false,
            connectedHostAddress = null,
            connectedHostName = null,
            targetHostAddress = null,
            targetHostName = null,
            lastAttemptStartedAtMs = null,
            proxyLostAtMs = nowMs,
            lastDisconnectElapsedMs = elapsedSinceConnect,
            lastErrorCode = nextErrorCode,
            lastEventSummary =
              if (!btStillOn) "HID proxy closed because Bluetooth turned off."
              else "HID_DEVICE proxy disconnected unexpectedly.",
            lastCheckedAtMs = nowMs,
            hidEventHistory = snapshotHistory(),
          )
        }
        logDiagnostic(
          severity = if (!btStillOn) DiagnosticSeverity.WARNING else DiagnosticSeverity.ERROR,
          operation = "onServiceDisconnected",
          errorCode = nextErrorCode,
          description =
            "HID_DEVICE profile disconnected (btState=$btStateLabel, reason=$causeHint" +
              (elapsedSinceConnect?.let { ", elapsedSinceConnectMs=$it" } ?: "") +
              ").",
          connectionState = nextState.name,
          previousState = previous.name,
          newState = nextState.name,
          retrySafe = true,
        )
      }
    }

  @SuppressLint("MissingPermission")
  private fun registerSdpApp(device: BluetoothHidDevice) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
    if (!hasBluetoothPermissions()) {
      failVerification(
        errorCode = "BT_PERMISSION_REVOKED",
        detail = "Bluetooth permissions were revoked before HID registration.",
        releaseResources = true,
        targetState = HidProbeState.PERMISSION_REQUIRED,
      )
      return
    }
    val gen: Long
    synchronized(stateLock) {
      if (registrationInFlight) return
      if (_snapshot.value.appRegistered) return
      registrationInFlight = true
      gen = attemptGeneration
    }

    val previous = _snapshot.value.state
    appendHistory("REG_START: Calling registerApp() for HID keyboard SDP")
    _snapshot.update {
      it.copy(
        state = HidProbeState.REGISTERING,
        previousState = previous,
        detail = "Registering HID keyboard with Android Bluetooth stack…",
        registrationInFlight = true,
        lastErrorCode = null,
        lastCheckedAtMs = System.currentTimeMillis(),
        hidEventHistory = snapshotHistory(),
      )
    }
    logDiagnostic(
      severity = DiagnosticSeverity.INFO,
      operation = "registerSdpApp",
      errorCode = "HID_REGISTER_STARTED",
      description =
        "Called BluetoothHidDevice.registerApp() for Boot Keyboard SDP (SUBCLASS1_KEYBOARD, qos=best_effort, reportId=0, bondPreserved=true).",
      connectionState = HidProbeState.REGISTERING.name,
      previousState = previous.name,
      newState = HidProbeState.REGISTERING.name,
      retrySafe = true,
    )
    scheduleRegistrationTimeout(gen)

    val sdp =
      BluetoothHidDeviceAppSdpSettings(
        "Wallet HID Keyboard",
        "Bluetooth Classic HID keyboard",
        "Wallet",
        BluetoothHidDevice.SUBCLASS1_KEYBOARD,
        HidKeymap.KEYBOARD_REPORT_DESCRIPTOR,
      )
    val bestEffortQos =
      BluetoothHidDeviceAppQosSettings(
        BluetoothHidDeviceAppQosSettings.SERVICE_BEST_EFFORT,
        800,
        9,
        0,
        11250,
        BluetoothHidDeviceAppQosSettings.MAX,
      )
    val accepted =
      runCatching {
          device.registerApp(sdp, bestEffortQos, bestEffortQos, callbackExecutor, hidCallback)
        }
        .getOrElse { err ->
          cancelRegistrationTimeout()
          synchronized(stateLock) { registrationInFlight = false }
          WalletLogger.warn("HidProbe", "registerApp threw ${err.javaClass.simpleName}")
          failVerification(
            errorCode = "HID_REGISTER_EXCEPTION",
            detail = "registerApp() threw ${err.javaClass.simpleName}. Release and retry.",
            throwable = err,
            releaseResources = true,
          )
          return
        }
    if (!accepted) {
      cancelRegistrationTimeout()
      synchronized(stateLock) { registrationInFlight = false }
      failVerification(
        errorCode = "HID_REGISTER_REJECTED",
        detail =
          "registerApp() returned false. Another Bluetooth keyboard app may hold the HID slot, or HyperOS rejected registration.",
        releaseResources = true,
      )
    }
  }

  private val hidCallback =
    object : BluetoothHidDevice.Callback() {
      @SuppressLint("MissingPermission")
      override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
        cancelRegistrationTimeout()
        val previous = _snapshot.value.state
        synchronized(stateLock) { registrationInFlight = false }
        val bonded = if (hasBluetoothPermissions()) readBondedHosts() else emptyList()
        if (registered) {
          val active = pluggedDevice
          val hasPlugged = active != null
          lastPluggedDevicePresent = hasPlugged
          val pluggedAddr = if (active != null && hasBluetoothPermissions()) runCatching { active.address }.getOrNull() else null
          val pluggedName = if (active != null && hasBluetoothPermissions()) runCatching { active.name }.getOrNull() else null
          val actualPluggedState =
            if (active != null && hasBluetoothPermissions()) {
              HidConnectionStatePolicy.fromProfileState(
                runCatching { hidDevice?.getConnectionState(active) }.getOrNull()
              )
            } else {
              HidProfileConnectionState.DISCONNECTED
            }
          val adoptedProbeState =
            when (actualPluggedState) {
              HidProfileConnectionState.CONNECTED -> {
                connectedDevice = active
                HidProbeState.CONNECTED
              }
              HidProfileConnectionState.CONNECTING -> HidProbeState.CONNECTING_HOST
              HidProfileConnectionState.DISCONNECTING -> HidProbeState.DISCONNECTING_HOST
              HidProfileConnectionState.DISCONNECTED,
              HidProfileConnectionState.UNKNOWN -> HidProbeState.READY_DISCONNECTED
            }
          appendHistory(
            if (pluggedAddr != null) {
              "REG_OK: HID app registered (plugged=${pluggedName ?: "host"}, actualState=${actualPluggedState.label})"
            } else {
              "REG_OK: HID app registered (plugged=false, actualState=${actualPluggedState.label})"
            }
          )
          // Update snapshot FIRST so diagnostics captures reg=true and real plugged state accurately.
          _snapshot.update {
            it.copy(
              state = adoptedProbeState,
              previousState = previous,
              detail =
                when (adoptedProbeState) {
                  HidProbeState.CONNECTED -> "Connected to ${pluggedName ?: "Windows Host"} via Bluetooth Classic HID."
                  HidProbeState.CONNECTING_HOST -> "Connecting to ${pluggedName ?: "Windows Host"}…"
                  HidProbeState.DISCONNECTING_HOST -> "Waiting for previous connection to finish closing…"
                  else -> "HID keyboard registered on this phone. Select your Windows laptop to connect."
                },
              appRegistered = true,
              registrationInFlight = false,
              hasPluggedDevice = hasPlugged,
              actualProfileStateLabel = actualPluggedState.label,
              connectedHostAddress =
                if (adoptedProbeState == HidProbeState.CONNECTED) pluggedAddr else it.connectedHostAddress,
              connectedHostName =
                if (adoptedProbeState == HidProbeState.CONNECTED) (pluggedName ?: "Windows Host") else it.connectedHostName,
              lastErrorCode = null,
              bondedHosts = bonded,
              lastEventSummary =
                if (pluggedAddr != null) {
                  "HID registered (plugged: ${pluggedName ?: "host"}, ${actualPluggedState.label})."
                } else {
                  "HID keyboard registered."
                },
              lastCheckedAtMs = System.currentTimeMillis(),
              hidEventHistory = snapshotHistory(),
            )
          }
          logDiagnostic(
            severity = DiagnosticSeverity.INFO,
            operation = "onAppStatusChanged",
            errorCode = "HID_REGISTERED",
            description =
              "Bluetooth Classic HID keyboard application registered successfully " +
                "(plugged=$hasPlugged, actualProfileState=${actualPluggedState.label}).",
            connectionState = adoptedProbeState.name,
            previousState = previous.name,
            newState = adoptedProbeState.name,
            retrySafe = true,
          )
        } else {
          cancelConnectionTimeout()
          val wasConnecting = pendingConnectAddress != null
          val wasRegistered = _snapshot.value.appRegistered
          synchronized(stateLock) {
            pendingConnectAddress = null
            pendingConnectName = null
            lastCallbackStateByAddress.clear()
          }
          connectedDevice = null
          val nextState = if (wasConnecting) HidProbeState.VERIFICATION_FAILED else HidProbeState.IDLE
          appendHistory("REG_LOST: HID app unregistered by Bluetooth stack")
          _snapshot.update {
            it.copy(
              state = nextState,
              previousState = previous,
              detail =
                if (wasConnecting) "Bluetooth connection was interrupted while preparing. Tap Try Again."
                else "HID app unregistered from the Bluetooth stack.",
              appRegistered = false,
              registrationInFlight = false,
              waitingForWindowsPull = false,
              targetHostAddress = null,
              targetHostName = null,
              connectedHostAddress = null,
              connectedHostName = null,
              lastAttemptStartedAtMs = null,
              lastErrorCode = if (wasConnecting) "HID_UNREGISTERED" else it.lastErrorCode,
              bondedHosts = bonded,
              lastEventSummary = "HID app unregistered.",
              lastCheckedAtMs = System.currentTimeMillis(),
              hidEventHistory = snapshotHistory(),
            )
          }
          if (wasConnecting || wasRegistered) {
            logDiagnostic(
              severity = DiagnosticSeverity.WARNING,
              operation = "onAppStatusChanged",
              errorCode = "HID_UNREGISTERED",
              description = "HID keyboard app was unregistered by the Android Bluetooth stack.",
              connectionState = nextState.name,
              previousState = previous.name,
              newState = nextState.name,
              retrySafe = true,
            )
          }
        }
      }

      @SuppressLint("MissingPermission")
      override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
        val name =
          if (device != null && hasBluetoothPermissions()) {
            runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Windows Host"
          } else {
            "Host"
          }
        val addr =
          if (device != null && hasBluetoothPermissions()) runCatching { device.address }.getOrNull()
          else null
        val addrKey = addr ?: "unknown"
        val previousProbeState = _snapshot.value.state

        // BUG 2 FIX: Deduplicate repeated identical Bluetooth stack callbacks per host.
        val isDuplicateCallback =
          synchronized(stateLock) {
            val prevBtState = lastCallbackStateByAddress[addrKey]
            lastCallbackStateByAddress[addrKey] = state
            prevBtState == state
          }
        if (isDuplicateCallback && state == BluetoothProfile.STATE_DISCONNECTED) {
          return
        }

        when (state) {
          BluetoothProfile.STATE_CONNECTED -> {
            cancelConnectionTimeout()
            val expectedAddr =
              synchronized(stateLock) {
                val expected = pendingConnectAddress
                lastTimedOutAddress = null
                if (expected == null || addr == expected) {
                  pendingConnectAddress = null
                  pendingConnectName = null
                }
                expected
              }
            val mismatch = expectedAddr != null && addr != null && addr != expectedAddr
            connectedDevice = device
            if (mismatch) {
              appendHistory("CONN_MISMATCH: Connected to unexpected host ($name) instead of expected host")
            }
            appendHistory("CONN_OK: HID connected to $name (actualProfileState=STATE_CONNECTED)")
            _snapshot.update {
              it.copy(
                state = HidProbeState.CONNECTED,
                previousState = previousProbeState,
                actualProfileStateLabel = HidProfileConnectionState.CONNECTED.label,
                detail = "Connected to $name via Bluetooth Classic HID.",
                waitingForWindowsPull = false,
                connectedHostAddress = addr,
                connectedHostName = name,
                lastAttemptStartedAtMs = null,
                lastErrorCode = null,
                lastEventSummary = "Connected to $name.",
                lastCheckedAtMs = System.currentTimeMillis(),
                hidEventHistory = snapshotHistory(),
              )
            }
            if (mismatch) {
              logDiagnostic(
                severity = DiagnosticSeverity.WARNING,
                operation = "onConnectionStateChanged",
                errorCode = "HID_HOST_MISMATCH",
                description = "Received HID connection from $name instead of the selected Windows host.",
                connectionState = HidProbeState.CONNECTED.name,
                previousState = previousProbeState.name,
                newState = HidProbeState.CONNECTED.name,
                retrySafe = true,
              )
            }
            val coexistence = _snapshot.value.targetBondCoexistence
            logDiagnostic(
              severity = DiagnosticSeverity.INFO,
              operation = "onConnectionStateChanged",
              errorCode = "HID_CONNECTED",
              description =
                "Classic HID connection established with $name over existing bond " +
                  "(bondPreserved=true" +
                  (coexistence?.let { ", ${it.toDiagnosticSummary()}" } ?: "") +
                  ").",
              connectionState = HidProbeState.CONNECTED.name,
              previousState = previousProbeState.name,
              newState = HidProbeState.CONNECTED.name,
              retrySafe = true,
            )
            if (!mismatch && coexistence?.likelySharedWithPhoneLink == true) {
              appendHistory(
                "COEX_OK: HID connected alongside Phone Link profiles (${coexistence.phoneLinkRelatedProfiles.joinToString("|")})"
              )
              logDiagnostic(
                severity = DiagnosticSeverity.INFO,
                operation = "onConnectionStateChanged",
                errorCode = "HID_COEXISTENCE_OK",
                description =
                  "HID connected over the existing Bluetooth bond alongside Phone Link Classic profiles " +
                    "(${coexistence.phoneLinkRelatedProfiles.joinToString("|")}). Verify calls and notifications remain active.",
                connectionState = HidProbeState.CONNECTED.name,
                previousState = previousProbeState.name,
                newState = HidProbeState.CONNECTED.name,
                retrySafe = true,
              )
            }
          }

          BluetoothProfile.STATE_CONNECTING -> {
            if (isDuplicateCallback) return
            val nowMs = System.currentTimeMillis()
            lastConnectingAtMs = nowMs
            val elapsedSinceStart =
              if (lastConnectDispatchedAtMs > 0L) (nowMs - lastConnectDispatchedAtMs).coerceAtLeast(0L)
              else null
            appendHistory(
              "CONN_PROGRESS: Connecting to $name" +
                (elapsedSinceStart?.let { " (+${it}ms)" } ?: "")
            )
            _snapshot.update {
              it.copy(
                state = HidProbeState.CONNECTING_HOST,
                previousState = previousProbeState,
                actualProfileStateLabel = HidProfileConnectionState.CONNECTING.label,
                detail = "Connecting to $name…",
                lastEventSummary = "Connecting to $name…",
                lastCheckedAtMs = nowMs,
                hidEventHistory = snapshotHistory(),
              )
            }
            logDiagnostic(
              severity = DiagnosticSeverity.INFO,
              operation = "onConnectionStateChanged",
              errorCode = "HID_CONNECTING",
              description =
                "Bluetooth Classic HID stack reported STATE_CONNECTING for $name" +
                  (elapsedSinceStart?.let { " (elapsedSinceConnectMs=$it)." } ?: "."),
              connectionState = HidProbeState.CONNECTING_HOST.name,
              previousState = previousProbeState.name,
              newState = HidProbeState.CONNECTING_HOST.name,
              retrySafe = true,
            )
          }

          BluetoothProfile.STATE_DISCONNECTING -> {
            if (isDuplicateCallback) return
            val nowMs = System.currentTimeMillis()
            appendHistory("CONN_CLOSING: Disconnecting from $name (actualProfileState=STATE_DISCONNECTING)")
            _snapshot.update {
              it.copy(
                state = HidProbeState.DISCONNECTING_HOST,
                previousState = previousProbeState,
                actualProfileStateLabel = HidProfileConnectionState.DISCONNECTING.label,
                detail = "Waiting for previous connection with $name to finish closing…",
                lastEventSummary = "Disconnecting from $name…",
                lastCheckedAtMs = nowMs,
                hidEventHistory = snapshotHistory(),
              )
            }
            logDiagnostic(
              severity = DiagnosticSeverity.INFO,
              operation = "onConnectionStateChanged",
              errorCode = "HID_DISCONNECTING",
              description =
                "Bluetooth Classic HID stack reported STATE_DISCONNECTING for $name. Waiting for STATE_DISCONNECTED before allowing another connect attempt.",
              connectionState = HidProbeState.DISCONNECTING_HOST.name,
              previousState = previousProbeState.name,
              newState = HidProbeState.DISCONNECTING_HOST.name,
              retrySafe = true,
            )
          }

          BluetoothProfile.STATE_DISCONNECTED -> {
            val nowMs = System.currentTimeMillis()
            val (wasPendingForThisHost, targetLabel, wasLateAfterTimeout) =
              synchronized(stateLock) {
                val pending = pendingConnectAddress != null && (addr == null || addr == pendingConnectAddress)
                val label = pendingConnectName ?: name
                val lateTimeout =
                  !pending &&
                    lastTimedOutAddress != null &&
                    (addr == null || addr == lastTimedOutAddress) &&
                    (nowMs - lastTimedOutAtMs) <= LATE_DISCONNECT_SUPPRESS_WINDOW_MS
                if (pending) {
                  pendingConnectAddress = null
                  pendingConnectName = null
                }
                if (lateTimeout) {
                  lastTimedOutAddress = null
                }
                Triple(pending, label, lateTimeout)
              }
            val elapsedSinceConnect =
              if (lastConnectDispatchedAtMs > 0L) (nowMs - lastConnectDispatchedAtMs).coerceAtLeast(0L)
              else null
            val elapsedSinceConnecting =
              if (lastConnectingAtMs > 0L) (nowMs - lastConnectingAtMs).coerceAtLeast(0L)
              else null
            val btStateLabel = adapterStateLabel(runCatching { bluetoothAdapter?.state }.getOrNull())
            if (connectedDevice?.address == addr || addr == null) {
              connectedDevice = null
            }

            // Suppress trailing disconnect event emitted right after HID_CONNECT_TIMEOUT cleanup.
            if (wasLateAfterTimeout) {
              return
            }

            if (wasPendingForThisHost) {
              cancelConnectionTimeout()
              val dropPattern =
                when {
                  elapsedSinceConnecting != null && elapsedSinceConnecting < 2_000L -> "rapid_drop_lt_2s"
                  elapsedSinceConnect != null && elapsedSinceConnect < 2_000L -> "rapid_drop_lt_2s"
                  else -> "mid_verify_drop"
                }
              val bondStateLabel =
                if (device != null && hasBluetoothPermissions()) {
                  bondStateLabel(runCatching { device.bondState }.getOrDefault(BluetoothDevice.BOND_NONE))
                } else {
                  "unknown"
                }
              val coexistence = _snapshot.value.targetBondCoexistence
              val phoneLinkSummary =
                coexistence?.phoneLinkRelatedProfiles?.takeIf { it.isNotEmpty() }?.joinToString("|") ?: "none"
              appendHistory(
                "CONN_DROPPED: Disconnected from $targetLabel during verification ($dropPattern, connectMs=${elapsedSinceConnect ?: -1}, connectingMs=${elapsedSinceConnecting ?: -1}, bt=$btStateLabel, phoneLink=$phoneLinkSummary, bondPreserved=true)"
              )
              _snapshot.update {
                it.copy(
                  state = HidProbeState.VERIFICATION_FAILED,
                  previousState = previousProbeState,
                  actualProfileStateLabel = HidProfileConnectionState.DISCONNECTED.label,
                  detail =
                    "$targetLabel disconnected before completing keyboard setup. Your existing Bluetooth pairing and Microsoft Phone Link were left untouched. Try again or select Connect in Windows Bluetooth Settings.",
                  waitingForWindowsPull = false,
                  connectedHostAddress = null,
                  connectedHostName = null,
                  lastAttemptStartedAtMs = null,
                  lastDisconnectElapsedMs = elapsedSinceConnect,
                  btAdapterStateLabel = btStateLabel,
                  lastErrorCode = "HID_DISCONNECTED_DURING_VERIFY",
                  lastEventSummary = "Disconnected from $targetLabel during verification ($dropPattern).",
                  lastCheckedAtMs = nowMs,
                  hidEventHistory = snapshotHistory(),
                )
              }
              logDiagnostic(
                severity = DiagnosticSeverity.ERROR,
                operation = "onConnectionStateChanged",
                errorCode = "HID_DISCONNECTED_DURING_VERIFY",
                description =
                  "$targetLabel dropped before STATE_CONNECTED (pattern=$dropPattern, " +
                    "elapsedSinceConnectMs=${elapsedSinceConnect ?: -1}, " +
                    "elapsedSinceConnectingMs=${elapsedSinceConnecting ?: -1}, " +
                    "btState=$btStateLabel, bond=$bondStateLabel, plugged=$lastPluggedDevicePresent, " +
                    "phoneLinkProfiles=$phoneLinkSummary, bondPreserved=true). " +
                    "Existing bond was preserved. This callback alone cannot identify which endpoint terminated the HID link; absence of a cached HID UUID does not prove re-pairing is required.",
                connectionState = HidProbeState.VERIFICATION_FAILED.name,
                previousState = previousProbeState.name,
                newState = HidProbeState.VERIFICATION_FAILED.name,
                retrySafe = true,
              )
              synchronized(stateLock) {
                lastConnectDispatchedAtMs = 0L
                lastConnectingAtMs = 0L
              }
            } else {
              val nextState =
                if (_snapshot.value.appRegistered) HidProbeState.DISCONNECTED else HidProbeState.IDLE
              appendHistory("CONN_CLOSED: Disconnected from $name (actualProfileState=STATE_DISCONNECTED)")
              _snapshot.update {
                it.copy(
                  state = nextState,
                  previousState = previousProbeState,
                  actualProfileStateLabel = HidProfileConnectionState.DISCONNECTED.label,
                  detail =
                    if (it.appRegistered) {
                      "Disconnected from $name. Ready to reconnect."
                    } else {
                      "Disconnected from $name."
                    },
                  waitingForWindowsPull = false,
                  connectedHostAddress = null,
                  connectedHostName = null,
                  lastAttemptStartedAtMs = null,
                  lastEventSummary = "Disconnected from $name.",
                  lastCheckedAtMs = nowMs,
                  hidEventHistory = snapshotHistory(),
                )
              }
              logDiagnostic(
                severity = DiagnosticSeverity.INFO,
                operation = "onConnectionStateChanged",
                errorCode = "HID_DISCONNECTED",
                description = "Classic HID disconnected from $name.",
                connectionState = nextState.name,
                previousState = previousProbeState.name,
                newState = nextState.name,
                retrySafe = true,
              )
            }
          }
        }
      }

      @SuppressLint("MissingPermission")
      override fun onGetReport(device: BluetoothDevice?, type: Byte, id: Byte, bufferSize: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || device == null) return
        if (!hasBluetoothPermissions()) return
        val proxy = hidDevice ?: return
        runCatching {
          when (type) {
            BluetoothHidDevice.REPORT_TYPE_INPUT ->
              proxy.replyReport(device, type, id, HidKeymap.RELEASE_REPORT)
            BluetoothHidDevice.REPORT_TYPE_OUTPUT ->
              // 1-byte LED status report matching HidKeymap.KEYBOARD_REPORT_DESCRIPTOR.
              proxy.replyReport(device, type, id, byteArrayOf(0x00))
            else ->
              proxy.reportError(device, BluetoothHidDevice.ERROR_RSP_UNSUPPORTED_REQ)
          }
        }
      }

      @SuppressLint("MissingPermission")
      override fun onSetReport(device: BluetoothDevice?, type: Byte, id: Byte, data: ByteArray?) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || device == null) return
        if (!hasBluetoothPermissions()) return
        val proxy = hidDevice ?: return
        runCatching { proxy.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS) }
      }

      @SuppressLint("MissingPermission")
      override fun onSetProtocol(device: BluetoothDevice?, protocol: Byte) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || device == null) return
        if (!hasBluetoothPermissions()) return
        val proxy = hidDevice ?: return
        runCatching { proxy.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS) }
      }

      override fun onVirtualCableUnplug(device: BluetoothDevice?) {
        cancelConnectionTimeout()
        val wasVerifying = pendingConnectAddress != null
        synchronized(stateLock) {
          pendingConnectAddress = null
          pendingConnectName = null
        }
        connectedDevice = null
        appendHistory("UNPLUG: Virtual HID cable unplugged by host")
        logDiagnostic(
          severity = DiagnosticSeverity.WARNING,
          operation = "onVirtualCableUnplug",
          errorCode = "HID_VIRTUAL_CABLE_UNPLUG",
          description = "Host unplugged the virtual HID cable. Re-pair from Windows Bluetooth Settings if needed.",
          connectionState = "UNPLUGGED",
          retrySafe = true,
        )
        _snapshot.update {
          it.copy(
            state =
              when {
                wasVerifying -> HidProbeState.VERIFICATION_FAILED
                it.appRegistered -> HidProbeState.READY_DISCONNECTED
                else -> HidProbeState.IDLE
              },
            detail = "Host unplugged virtual HID cable. Re-pair from Windows Bluetooth Settings if needed.",
            connectedHostAddress = null,
            connectedHostName = null,
            lastErrorCode = if (wasVerifying) "HID_VIRTUAL_CABLE_UNPLUG" else it.lastErrorCode,
            lastEventSummary = "Virtual cable unplug received.",
            lastCheckedAtMs = System.currentTimeMillis(),
            hidEventHistory = snapshotHistory(),
          )
        }
      }
    }

  @SuppressLint("MissingPermission")
  override fun connectToBondedHost(address: String): Result<Unit> {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
      val msg = "HID Device API requires Android 9 (API 28) or newer."
      logDiagnostic(DiagnosticSeverity.ERROR, "connectToBondedHost", "HID_API_UNAVAILABLE", msg, retrySafe = false)
      return Result.failure(IllegalStateException(msg))
    }
    if (!hasBluetoothPermissions()) {
      val msg = "Bluetooth Connect/Advertise permissions are required."
      logDiagnostic(DiagnosticSeverity.WARNING, "connectToBondedHost", "BT_PERMISSION_DENIED", msg, retrySafe = true)
      return Result.failure(IllegalStateException(msg))
    }
    val proxy =
      hidDevice
        ?: run {
          val msg = "HID profile is not ready yet. Retry verification."
          logDiagnostic(DiagnosticSeverity.WARNING, "connectToBondedHost", "HID_PROXY_NULL", msg, retrySafe = true)
          return Result.failure(IllegalStateException(msg))
        }
    if (!_snapshot.value.appRegistered) {
      val msg = "HID keyboard is not registered yet."
      logDiagnostic(DiagnosticSeverity.WARNING, "connectToBondedHost", "HID_NOT_REGISTERED", msg, retrySafe = true)
      return Result.failure(IllegalStateException(msg))
    }
    val target =
      runCatching { bluetoothAdapter?.bondedDevices?.firstOrNull { it.address == address } }
        .getOrNull()
        ?: run {
          val msg = "Selected Windows PC is not bonded in Android Bluetooth Settings."
          logDiagnostic(DiagnosticSeverity.ERROR, "connectToBondedHost", "HOST_NOT_BONDED", msg, retrySafe = false)
          return Result.failure(IllegalStateException(msg))
        }
    if (runCatching { target.bondState }.getOrDefault(BluetoothDevice.BOND_NONE) !=
      BluetoothDevice.BOND_BONDED
    ) {
      val msg = "Selected Windows PC is no longer bonded."
      logDiagnostic(DiagnosticSeverity.ERROR, "connectToBondedHost", "HOST_BOND_LOST", msg, retrySafe = false)
      return Result.failure(IllegalStateException(msg))
    }

    val targetName =
      runCatching { target.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Windows PC"

    // Avoid conflicting concurrent connection attempts and ALWAYS check the real HID profile state first.
    val previous = _snapshot.value.state
    val actualProfileState =
      HidConnectionStatePolicy.fromProfileState(
        runCatching { proxy.getConnectionState(target) }.getOrNull()
      )
    val decision = HidConnectionStatePolicy.decide(actualProfileState)
    appendHistory("PRECHECK: $targetName actualProfileState=${actualProfileState.label} -> $decision")
    logDiagnostic(
      severity = DiagnosticSeverity.INFO,
      operation = "connectToBondedHost",
      errorCode = "HID_PRECHECK_STATE",
      description =
        "Checked BluetoothHidDevice.getConnectionState() for $targetName before connect(): " +
          "actualProfileState=${actualProfileState.label}, decision=$decision.",
      connectionState = previous.name,
      previousState = previous.name,
      newState = previous.name,
      retrySafe = true,
    )

    when (decision) {
      HidConnectDecision.ACCEPT_EXISTING_CONNECTION -> {
        cancelConnectionTimeout()
        synchronized(stateLock) {
          pendingConnectAddress = null
          pendingConnectName = null
          lastTimedOutAddress = null
        }
        connectedDevice = target
        _snapshot.update {
          it.copy(
            state = HidProbeState.CONNECTED,
            previousState = previous,
            actualProfileStateLabel = HidProfileConnectionState.CONNECTED.label,
            detail = "Connected to $targetName via existing Bluetooth Classic HID link.",
            waitingForWindowsPull = false,
            connectedHostAddress = address,
            connectedHostName = targetName,
            lastAttemptStartedAtMs = null,
            lastErrorCode = null,
            lastEventSummary = "Accepted existing HID connection to $targetName.",
            lastCheckedAtMs = System.currentTimeMillis(),
            hidEventHistory = snapshotHistory(),
          )
        }
        logDiagnostic(
          severity = DiagnosticSeverity.INFO,
          operation = "connectToBondedHost",
          errorCode = "HID_ALREADY_CONNECTED",
          description =
            "Host $targetName is already STATE_CONNECTED on BluetoothHidDevice; accepted existing link without calling connect().",
          connectionState = HidProbeState.CONNECTED.name,
          previousState = previous.name,
          newState = HidProbeState.CONNECTED.name,
          retrySafe = true,
        )
        return Result.success(Unit)
      }

      HidConnectDecision.WAIT_EXISTING_CONNECT -> {
        val gen =
          synchronized(stateLock) {
            pendingConnectAddress = address
            pendingConnectName = targetName
            lastTimedOutAddress = null
            attemptGeneration
          }
        _snapshot.update {
          it.copy(
            state = HidProbeState.CONNECTING_HOST,
            previousState = previous,
            actualProfileStateLabel = HidProfileConnectionState.CONNECTING.label,
            detail = "Waiting for existing connection attempt to $targetName…",
            targetHostAddress = address,
            targetHostName = targetName,
            lastErrorCode = null,
            lastEventSummary = "Waiting for existing STATE_CONNECTING on $targetName.",
            lastCheckedAtMs = System.currentTimeMillis(),
            hidEventHistory = snapshotHistory(),
          )
        }
        logDiagnostic(
          severity = DiagnosticSeverity.INFO,
          operation = "connectToBondedHost",
          errorCode = "HID_WAIT_EXISTING_CONNECT",
          description =
            "Host $targetName is already STATE_CONNECTING; waiting for completion without starting a duplicate connect().",
          connectionState = HidProbeState.CONNECTING_HOST.name,
          previousState = previous.name,
          newState = HidProbeState.CONNECTING_HOST.name,
          retrySafe = true,
        )
        scheduleConnectionTimeout(gen, targetName)
        return Result.success(Unit)
      }

      HidConnectDecision.WAIT_DISCONNECTING -> {
        _snapshot.update {
          it.copy(
            state = HidProbeState.DISCONNECTING_HOST,
            previousState = previous,
            actualProfileStateLabel = actualProfileState.label,
            detail = "Waiting for previous connection with $targetName to finish closing…",
            targetHostAddress = address,
            targetHostName = targetName,
            lastErrorCode = null,
            lastEventSummary = "Waiting for ${actualProfileState.label} to finish on $targetName.",
            lastCheckedAtMs = System.currentTimeMillis(),
            hidEventHistory = snapshotHistory(),
          )
        }
        logDiagnostic(
          severity = DiagnosticSeverity.INFO,
          operation = "connectToBondedHost",
          errorCode = "HID_WAIT_DISCONNECTING",
          description =
            "Host $targetName reported ${actualProfileState.label}; deferring connect() until STATE_DISCONNECTED.",
          connectionState = HidProbeState.DISCONNECTING_HOST.name,
          previousState = previous.name,
          newState = HidProbeState.DISCONNECTING_HOST.name,
          retrySafe = true,
        )
        return Result.success(Unit)
      }

      HidConnectDecision.CALL_CONNECT -> Unit
    }

    val currentAttempt =
      synchronized(stateLock) {
        if (retryResetInProgress) {
          val resetMsg = "HID resources are being reset for retry. Wait before connecting."
          logDiagnostic(
            severity = DiagnosticSeverity.WARNING,
            operation = "connectToBondedHost",
            errorCode = "HID_RETRY_RESET_IN_PROGRESS",
            description = resetMsg,
            retrySafe = true,
          )
          return Result.failure(IllegalStateException(resetMsg))
        }
        if (pendingConnectAddress == address) {
          return Result.success(Unit)
        }
        if (pendingConnectAddress != null && pendingConnectAddress != address) {
          val busyMsg = "Another connection attempt is already in progress. Cancel it before retrying."
          logDiagnostic(
            severity = DiagnosticSeverity.WARNING,
            operation = "connectToBondedHost",
            errorCode = "HID_CONNECT_BUSY",
            description = busyMsg,
            retrySafe = true,
          )
          return Result.failure(IllegalStateException(busyMsg))
        }
        lastTimedOutAddress = null
        lastCallbackStateByAddress.remove(address)
        pendingConnectAddress = address
        pendingConnectName = targetName
        lastConnectDispatchedAtMs = 0L
        lastConnectingAtMs = 0L
        attemptGeneration
      }

    // Privacy-safe read-only inspection of the existing bond (never modifies or deletes bonds).
    val majorClass = runCatching { target.bluetoothClass?.majorDeviceClass }.getOrNull()
    val minorClass = runCatching { target.bluetoothClass?.deviceClass }.getOrNull()
    val cachedUuids = runCatching { target.uuids?.mapNotNull { it?.uuid } }.getOrNull()
    val coexistence = BluetoothBondInspector.inspect(isBonded = true, uuids = cachedUuids)
    val bondLabel = bondStateLabel(runCatching { target.bondState }.getOrDefault(BluetoothDevice.BOND_NONE))

    _snapshot.update { it.copy(targetBondCoexistence = coexistence) }
    appendHistory("BOND_INSPECT: $targetName (${coexistence.toDiagnosticSummary()})")
    logDiagnostic(
      severity = DiagnosticSeverity.INFO,
      operation = "inspectExistingBond",
      errorCode = "HID_BOND_INSPECTED",
      description =
        "Inspected existing bond for $targetName without unpairing (${coexistence.toDiagnosticSummary()}).",
      connectionState = _snapshot.value.state.name,
      previousState = previous.name,
      newState = _snapshot.value.state.name,
      retrySafe = true,
    )

    // Cancel active inquiry scans before initiating Classic HID connection.
    stopDiscovery()
    val startedAtMs = System.currentTimeMillis()
    lastConnectDispatchedAtMs = startedAtMs
    appendHistory(
      "CONN_START: Calling connect() for $targetName (attempt=#$currentAttempt, class=${deviceClassLabel(majorClass)}, hasHidUuid=${coexistence.hasHidUuid}, bondPreserved=true)"
    )
    val started =
      runCatching { proxy.connect(target) }
        .getOrElse { err ->
          synchronized(stateLock) {
            pendingConnectAddress = null
            pendingConnectName = null
            lastConnectDispatchedAtMs = 0L
            lastConnectingAtMs = 0L
          }
          failVerification(
            errorCode = "HID_CONNECT_EXCEPTION",
            detail = "connect() threw ${err.javaClass.simpleName} for $targetName.",
            throwable = err,
            releaseResources = false,
            targetState = HidProbeState.CONNECTION_REJECTED,
          )
          return Result.failure(err)
        }
    return if (started) {
      val gen = synchronized(stateLock) { attemptGeneration }
      _snapshot.update {
        it.copy(
          state = HidProbeState.WAITING_WINDOWS_CONNECTION,
          previousState = previous,
          detail =
            "Waiting for $targetName to connect… You can also click Connect on your phone entry in Windows Bluetooth Settings.",
          waitingForWindowsPull = false,
          targetHostAddress = address,
          targetHostName = targetName,
          lastAttemptStartedAtMs = startedAtMs,
          connectionTimeoutMs = CONNECTION_TIMEOUT_MS,
          lastErrorCode = null,
          lastEventSummary = "connect() requested for $targetName.",
          lastCheckedAtMs = startedAtMs,
          hidEventHistory = snapshotHistory(),
        )
      }
      logDiagnostic(
        severity = DiagnosticSeverity.INFO,
        operation = "connectToBondedHost",
        errorCode = "HID_CONNECT_STARTED",
        description =
          "BluetoothHidDevice.connect() accepted for $targetName " +
            "(attempt=#$gen, bond=$bondLabel, major=${deviceClassLabel(majorClass)}, " +
            "minor=${minorClass ?: -1}, hasHidUuid=${coexistence.hasHidUuid}, " +
            "phoneLinkProfiles=${coexistence.phoneLinkRelatedProfiles.joinToString("|").ifEmpty { "none" }}, " +
            "bondPreserved=true, timeout=${CONNECTION_TIMEOUT_MS / 1000}s).",
        connectionState = HidProbeState.WAITING_WINDOWS_CONNECTION.name,
        previousState = previous.name,
        newState = HidProbeState.WAITING_WINDOWS_CONNECTION.name,
        retrySafe = true,
      )
      scheduleConnectionTimeout(gen, targetName)
      Result.success(Unit)
    } else {
      synchronized(stateLock) {
        pendingConnectAddress = null
        pendingConnectName = null
      }
      val msg =
        "Android connect() returned false for $targetName. Keep Wallet open and click Connect on your phone in Windows Bluetooth Settings, or try again."
      _snapshot.update {
        it.copy(
          state = HidProbeState.CONNECTION_REJECTED,
          previousState = previous,
          detail = msg,
          waitingForWindowsPull = false,
          targetHostAddress = address,
          targetHostName = targetName,
          lastAttemptStartedAtMs = null,
          lastErrorCode = "HID_CONNECT_REJECTED",
          lastEventSummary = "connect() returned false for $targetName.",
          lastCheckedAtMs = System.currentTimeMillis(),
          hidEventHistory = snapshotHistory(),
        )
      }
      logDiagnostic(
        severity = DiagnosticSeverity.ERROR,
        operation = "connectToBondedHost",
        errorCode = "HID_CONNECT_REJECTED",
        description = msg,
        connectionState = HidProbeState.CONNECTION_REJECTED.name,
        previousState = previous.name,
        newState = HidProbeState.CONNECTION_REJECTED.name,
        retrySafe = true,
      )
      Result.failure(IllegalStateException(msg))
    }
  }

  /**
   * Keeps the HID keyboard SDP registration active without issuing an outgoing `connect()`,
   * allowing Windows 11 to pull/initiate the Classic HID connection from Bluetooth Settings.
   */
  @SuppressLint("MissingPermission")
  override fun waitForWindowsConnection(address: String, name: String?): Result<Unit> {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
      return Result.failure(IllegalStateException("HID Device API requires Android 9+."))
    }
    if (!hasBluetoothPermissions()) {
      return Result.failure(IllegalStateException("Bluetooth permissions are required."))
    }
    if (hidDevice == null || !_snapshot.value.appRegistered) {
      return Result.failure(IllegalStateException("HID keyboard is not registered yet."))
    }
    val targetName = name?.takeIf { it.isNotBlank() } ?: "Windows PC"
    val previous = _snapshot.value.state
    val startedAtMs = System.currentTimeMillis()
    val gen =
      synchronized(stateLock) {
        if (retryResetInProgress) {
          return Result.failure(IllegalStateException("HID resources are being reset for retry."))
        }
        lastTimedOutAddress = null
        lastCallbackStateByAddress.remove(address)
        pendingConnectAddress = address
        pendingConnectName = targetName
        attemptGeneration
      }
    stopDiscovery()
    appendHistory("LISTEN: Waiting for $targetName to initiate Classic HID connection")
    _snapshot.update {
      it.copy(
        state = HidProbeState.WAITING_WINDOWS_CONNECTION,
        previousState = previous,
        detail =
          "Open Windows Bluetooth Settings on $targetName and select Connect on this phone.",
        waitingForWindowsPull = true,
        targetHostAddress = address,
        targetHostName = targetName,
        lastAttemptStartedAtMs = startedAtMs,
        connectionTimeoutMs = CONNECTION_TIMEOUT_MS,
        lastErrorCode = null,
        lastEventSummary = "Listening for $targetName…",
        lastCheckedAtMs = startedAtMs,
        hidEventHistory = snapshotHistory(),
      )
    }
    logDiagnostic(
      severity = DiagnosticSeverity.INFO,
      operation = "waitForWindowsConnection",
      errorCode = "HID_WAITING_WINDOWS",
      description = "Listening for Windows-initiated Classic HID connection from $targetName (${CONNECTION_TIMEOUT_MS / 1000}s).",
      connectionState = HidProbeState.WAITING_WINDOWS_CONNECTION.name,
      previousState = previous.name,
      newState = HidProbeState.WAITING_WINDOWS_CONNECTION.name,
      retrySafe = true,
    )
    scheduleConnectionTimeout(gen, targetName)
    return Result.success(Unit)
  }

  @SuppressLint("MissingPermission")
  override fun disconnectHost(): Result<Unit> {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
      return Result.failure(IllegalStateException("HID Device API requires Android 9+."))
    }
    cancelConnectionTimeout()
    val proxy = hidDevice ?: return Result.failure(IllegalStateException("HID proxy is not active."))
    val device =
      connectedDevice ?: return Result.failure(IllegalStateException("No host is connected."))
    if (!hasBluetoothPermissions()) {
      return Result.failure(IllegalStateException("Bluetooth permissions are required."))
    }
    val ok = runCatching { proxy.disconnect(device) }.getOrDefault(false)
    return if (ok) {
      Result.success(Unit)
    } else {
      logDiagnostic(
        severity = DiagnosticSeverity.WARNING,
        operation = "disconnectHost",
        errorCode = "HID_DISCONNECT_REJECTED",
        description = "disconnect() returned false.",
        retrySafe = true,
      )
      Result.failure(IllegalStateException("disconnect() returned false."))
    }
  }

  override suspend fun sendHarmlessText(text: String): HidSendResult =
    when (val encoded = HidKeymap.encodeTestText(text)) {
      is HidKeymap.EncodeResult.Invalid -> HidSendResult.Failed(encoded.reason)
      is HidKeymap.EncodeResult.Ready ->
        dispatchStrokes(encoded.strokes, label = "${encoded.strokes.size} test character(s)")
    }

  override suspend fun sendSingleKey(key: HidSpecialKey): HidSendResult =
    dispatchStrokes(listOf(HidKeymap.strokeForSpecialKey(key)), label = key.label)

  @SuppressLint("MissingPermission")
  private suspend fun dispatchStrokes(
    strokes: List<HidKeymap.KeyStroke>,
    label: String,
  ): HidSendResult =
    sendMutex.withLock {
      withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
          return@withContext HidSendResult.Failed("HID Device API requires Android 9+.")
        }
        if (!hasBluetoothPermissions()) {
          return@withContext HidSendResult.Failed("Bluetooth permissions are required.")
        }
        val proxy = hidDevice ?: return@withContext HidSendResult.Failed("HID service is not running.")
        val device =
          connectedDevice
            ?: return@withContext HidSendResult.Failed("Connect to a bonded laptop first.")
        if (runCatching { device.bondState }.getOrDefault(BluetoothDevice.BOND_NONE) !=
          BluetoothDevice.BOND_BONDED
        ) {
          return@withContext HidSendResult.Failed("Host is no longer bonded.")
        }

        try {
          for (stroke in strokes) {
            val downOk =
              runCatching { proxy.sendReport(device, HidKeymap.REPORT_ID, stroke.toPressReport()) }
                .getOrDefault(false)
            if (!downOk) {
              logDiagnostic(
                severity = DiagnosticSeverity.ERROR,
                operation = "sendReport(down)",
                errorCode = "HID_REPORT_REJECTED",
                description = "Bluetooth stack rejected a key-down HID report.",
                retrySafe = true,
              )
              return@withContext HidSendResult.Failed(
                "Bluetooth stack rejected a key-down report. Check if Windows dropped the connection."
              )
            }
            delay(KEY_HOLD_DELAY_MS)
            val upOk =
              runCatching {
                  proxy.sendReport(device, HidKeymap.REPORT_ID, HidKeymap.RELEASE_REPORT)
                }
                .getOrDefault(false)
            if (!upOk) {
              logDiagnostic(
                severity = DiagnosticSeverity.ERROR,
                operation = "sendReport(up)",
                errorCode = "HID_RELEASE_REJECTED",
                description = "Bluetooth stack rejected a key-release HID report.",
                retrySafe = true,
              )
              return@withContext HidSendResult.Failed(
                "Bluetooth stack rejected a key-release report."
              )
            }
            delay(KEY_GAP_DELAY_MS)
          }
          val summary = "Sent $label via Bluetooth HID. Check your laptop screen."
          _snapshot.update {
            it.copy(lastEventSummary = summary, lastCheckedAtMs = System.currentTimeMillis())
          }
          HidSendResult.InputSent(summary)
        } finally {
          // Always transmit all-keys-released so no key can stay stuck on interrupt/disconnect.
          runCatching {
            proxy.sendReport(device, HidKeymap.REPORT_ID, HidKeymap.RELEASE_REPORT)
          }
        }
      }
    }

  @SuppressLint("MissingPermission")
  private fun readBondedHosts(): List<BondedBtHost> =
    runCatching {
        bluetoothAdapter
          ?.bondedDevices
          .orEmpty()
          .filter { it.bondState == BluetoothDevice.BOND_BONDED }
          .map { device ->
            val name =
              runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() }
                ?: "Bluetooth Device"
            val major = runCatching { device.bluetoothClass?.majorDeviceClass }.getOrNull()
            val cachedUuids = runCatching { device.uuids?.mapNotNull { it?.uuid } }.getOrNull()
            val coexistence = BluetoothBondInspector.inspect(isBonded = true, uuids = cachedUuids)
            BondedBtHost(
              name = name,
              address = device.address.orEmpty(),
              deviceClassLabel = deviceClassLabel(major),
              coexistence = coexistence,
            )
          }
          .sortedWith(
            compareByDescending<BondedBtHost> { it.isLikelyComputer }
              .thenBy { it.name.lowercase() }
          )
      }
      .getOrDefault(emptyList())

  @SuppressLint("MissingPermission")
  override fun startDiscovery(): Result<Unit> {
    refreshEnvironment()
    val adapter =
      bluetoothAdapter
        ?: return Result.failure(IllegalStateException("Classic Bluetooth adapter is unavailable."))
    if (!hasBluetoothPermissions() || !hasScanPermission()) {
      return Result.failure(
        IllegalStateException("Allow Bluetooth permissions to discover nearby Windows PCs.")
      )
    }
    if (!runCatching { adapter.isEnabled }.getOrDefault(false)) {
      return Result.failure(IllegalStateException("Turn on Bluetooth to discover nearby PCs."))
    }

    ensureBluetoothReceiverRegistered()
    synchronized(discoveredMap) { discoveredMap.clear() }
    if (runCatching { adapter.isDiscovering }.getOrDefault(false)) {
      runCatching { adapter.cancelDiscovery() }
    }
    val started = runCatching { adapter.startDiscovery() }.getOrDefault(false)
    return if (started) {
      appendHistory("SCAN: Classic Bluetooth discovery started")
      _snapshot.update {
        it.copy(
          isDiscovering = true,
          discoveredHosts = emptyList(),
          bondingFeedback =
            "Scanning nearby Classic Bluetooth devices. Keep Bluetooth Settings open on your Windows PC so it stays discoverable.",
          lastEventSummary = "Classic Bluetooth discovery started.",
          lastCheckedAtMs = System.currentTimeMillis(),
          hidEventHistory = snapshotHistory(),
        )
      }
      Result.success(Unit)
    } else {
      logDiagnostic(
        severity = DiagnosticSeverity.ERROR,
        operation = "startDiscovery",
        errorCode = "BT_DISCOVERY_REJECTED",
        description = "adapter.startDiscovery() returned false.",
        retrySafe = true,
      )
      Result.failure(
        IllegalStateException(
          "Android could not start Classic Bluetooth discovery. You can also pair via Bluetooth Settings."
        )
      )
    }
  }

  @SuppressLint("MissingPermission")
  override fun stopDiscovery() {
    if (hasScanPermission()) {
      runCatching {
        if (bluetoothAdapter?.isDiscovering == true) {
          bluetoothAdapter?.cancelDiscovery()
        }
      }
    }
    _snapshot.update { if (it.isDiscovering) it.copy(isDiscovering = false) else it }
  }

  @SuppressLint("MissingPermission")
  override fun pairHost(address: String): Result<Unit> {
    if (!hasBluetoothPermissions() || !hasScanPermission()) {
      return Result.failure(IllegalStateException("Bluetooth permissions are required to pair."))
    }
    val adapter =
      bluetoothAdapter
        ?: return Result.failure(IllegalStateException("Bluetooth adapter is unavailable."))
    if (!runCatching { adapter.isEnabled }.getOrDefault(false)) {
      return Result.failure(IllegalStateException("Turn on Bluetooth before pairing."))
    }
    ensureBluetoothReceiverRegistered()
    // Per Android docs, always cancel discovery before calling createBond().
    stopDiscovery()

    val target =
      synchronized(discoveredMap) { discoveredMap[address] }
        ?: runCatching { adapter.bondedDevices?.firstOrNull { it.address == address } }.getOrNull()
        ?: runCatching { adapter.getRemoteDevice(address) }.getOrNull()
        ?: return Result.failure(IllegalStateException("Selected device is no longer reachable."))

    val targetName =
      runCatching { target.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Windows PC"
    if (runCatching { target.bondState }.getOrDefault(BluetoothDevice.BOND_NONE) ==
      BluetoothDevice.BOND_BONDED
    ) {
      pendingBondAddress = null
      _snapshot.update {
        it.copy(
          bondingStatus = BondingStatus.BONDED,
          bondingHostAddress = address,
          bondingHostName = targetName,
          bondingFeedback =
            "$targetName is already paired in Bluetooth. Verifying Classic HID support next.",
          bondedHosts = readBondedHosts(),
          lastCheckedAtMs = System.currentTimeMillis(),
        )
      }
      return Result.success(Unit)
    }

    pendingBondAddress = address
    val requested = runCatching { target.createBond() }.getOrDefault(false)
    return if (requested) {
      appendHistory("BOND_START: Initiated Bluetooth bonding with $targetName")
      _snapshot.update {
        it.copy(
          bondingStatus = BondingStatus.BONDING,
          bondingHostAddress = address,
          bondingHostName = targetName,
          bondingFeedback =
            "Confirm the pairing code on your phone and $targetName. Bonding alone does not verify HID yet.",
          lastEventSummary = "Pairing started with $targetName.",
          lastCheckedAtMs = System.currentTimeMillis(),
          hidEventHistory = snapshotHistory(),
        )
      }
      Result.success(Unit)
    } else {
      pendingBondAddress = null
      logDiagnostic(
        severity = DiagnosticSeverity.ERROR,
        operation = "pairHost",
        errorCode = "BT_CREATE_BOND_REJECTED",
        description = "createBond() returned false for $targetName.",
        retrySafe = true,
      )
      _snapshot.update {
        it.copy(
          bondingStatus = BondingStatus.FAILED,
          bondingHostAddress = address,
          bondingHostName = targetName,
          bondingFeedback =
            "Android could not start pairing with $targetName. Try pairing from Windows Bluetooth Settings instead.",
          lastCheckedAtMs = System.currentTimeMillis(),
        )
      }
      Result.failure(IllegalStateException("createBond() returned false for $targetName."))
    }
  }

  override fun clearBondingState() {
    pendingBondAddress = null
    _snapshot.update {
      it.copy(
        bondingStatus = BondingStatus.IDLE,
        bondingHostAddress = null,
        bondingHostName = null,
        bondingFeedback = null,
      )
    }
  }

  private fun ensureBluetoothReceiverRegistered() {
    if (discoveryReceiverRegistered) return
    val filter =
      IntentFilter().apply {
        addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
        addAction(BluetoothDevice.ACTION_FOUND)
        addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
        addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
      }
    runCatching {
      ContextCompat.registerReceiver(
        appContext,
        bluetoothReceiver,
        filter,
        ContextCompat.RECEIVER_EXPORTED,
      )
      discoveryReceiverRegistered = true
    }.onFailure { err ->
      logDiagnostic(
        severity = DiagnosticSeverity.ERROR,
        operation = "registerReceiver",
        errorCode = "BT_RECEIVER_FAILED",
        description = "Could not register Bluetooth discovery/bond receiver.",
        throwable = err,
        retrySafe = true,
      )
    }
  }

  private fun unregisterBluetoothReceiver() {
    if (!discoveryReceiverRegistered) return
    runCatching { appContext.unregisterReceiver(bluetoothReceiver) }
    discoveryReceiverRegistered = false
  }

  private val bluetoothReceiver =
    object : BroadcastReceiver() {
      @SuppressLint("MissingPermission")
      override fun onReceive(context: Context?, intent: Intent?) {
        when (intent?.action) {
          BluetoothAdapter.ACTION_STATE_CHANGED -> {
            val btState = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
            val label = adapterStateLabel(btState)
            when (btState) {
              BluetoothAdapter.STATE_TURNING_OFF -> {
                appendHistory("BT_STATE: Bluetooth turning off")
                _snapshot.update {
                  it.copy(
                    btAdapterStateLabel = label,
                    lastEventSummary = "Bluetooth turning off.",
                    lastCheckedAtMs = System.currentTimeMillis(),
                    hidEventHistory = snapshotHistory(),
                  )
                }
                logDiagnostic(
                  severity = DiagnosticSeverity.INFO,
                  operation = "onBluetoothStateChanged",
                  errorCode = "BT_STATE_TURNING_OFF",
                  description = "Bluetooth adapter is turning off (expected if toggled manually).",
                  retrySafe = true,
                )
              }
              BluetoothAdapter.STATE_OFF -> {
                cancelAllTimeouts()
                val previous = _snapshot.value.state
                synchronized(stateLock) {
                  serviceStartRequested = false
                  proxyRequested = false
                  registrationInFlight = false
                  pendingConnectAddress = null
                  pendingConnectName = null
                  lastConnectDispatchedAtMs = 0L
                  lastConnectingAtMs = 0L
                  lastPluggedDevicePresent = false
                  lastCallbackStateByAddress.clear()
                }
                connectedDevice = null
                hidDevice = null
                stopForegroundNotificationOnly()
                appendHistory("BT_STATE: Bluetooth turned off")
                _snapshot.update {
                  it.copy(
                    state = HidProbeState.BLUETOOTH_OFF,
                    previousState = previous,
                    detail = "Turn on Bluetooth to verify Classic HID and connect to a bonded Windows PC.",
                    bluetoothEnabled = false,
                    btAdapterStateLabel = label,
                    proxyAcquired = false,
                    appRegistered = false,
                    registrationInFlight = false,
                    serviceRunning = false,
                    isDiscovering = false,
                    waitingForWindowsPull = false,
                    hasPluggedDevice = false,
                    connectedHostAddress = null,
                    connectedHostName = null,
                    targetHostAddress = null,
                    targetHostName = null,
                    lastAttemptStartedAtMs = null,
                    lastErrorCode = "BT_DISABLED",
                    lastEventSummary = "Bluetooth turned off.",
                    lastCheckedAtMs = System.currentTimeMillis(),
                    hidEventHistory = snapshotHistory(),
                  )
                }
                logDiagnostic(
                  severity = DiagnosticSeverity.WARNING,
                  operation = "onBluetoothStateChanged",
                  errorCode = "BT_STATE_OFF",
                  description = "Bluetooth adapter turned off; cleared active HID state.",
                  connectionState = HidProbeState.BLUETOOTH_OFF.name,
                  previousState = previous.name,
                  newState = HidProbeState.BLUETOOTH_OFF.name,
                  retrySafe = true,
                )
              }
              BluetoothAdapter.STATE_ON -> {
                appendHistory("BT_STATE: Bluetooth turned on")
                _snapshot.update {
                  it.copy(
                    bluetoothEnabled = true,
                    btAdapterStateLabel = label,
                    state =
                      if (it.state == HidProbeState.BLUETOOTH_OFF) HidProbeState.IDLE else it.state,
                    detail =
                      if (it.state == HidProbeState.BLUETOOTH_OFF) "Ready to verify Bluetooth Classic HID on this phone."
                      else it.detail,
                    bondedHosts = if (hasBluetoothPermissions()) readBondedHosts() else emptyList(),
                    lastEventSummary = "Bluetooth turned on.",
                    lastCheckedAtMs = System.currentTimeMillis(),
                    hidEventHistory = snapshotHistory(),
                  )
                }
                logDiagnostic(
                  severity = DiagnosticSeverity.INFO,
                  operation = "onBluetoothStateChanged",
                  errorCode = "BT_STATE_ON",
                  description = "Bluetooth adapter turned on.",
                  retrySafe = true,
                )
              }
            }
          }

          BluetoothDevice.ACTION_FOUND -> {
            if (!hasBluetoothPermissions()) return
            val device =
              IntentCompat.getParcelableExtra(
                intent,
                BluetoothDevice.EXTRA_DEVICE,
                BluetoothDevice::class.java,
              ) ?: return
            val addr = runCatching { device.address }.getOrNull()?.takeIf { it.isNotBlank() }
              ?: return
            if (runCatching { device.bondState }.getOrDefault(BluetoothDevice.BOND_NONE) ==
              BluetoothDevice.BOND_BONDED
            ) {
              return
            }
            val name =
              runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() }
                ?: "Unnamed Bluetooth Device"
            val major = runCatching { device.bluetoothClass?.majorDeviceClass }.getOrNull()
            val rssi =
              if (intent.hasExtra(BluetoothDevice.EXTRA_RSSI)) {
                intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE).toInt()
              } else {
                null
              }
            synchronized(discoveredMap) { discoveredMap[addr] = device }
            val host =
              DiscoveredBtHost(
                name = name,
                address = addr,
                deviceClassLabel = deviceClassLabel(major),
                rssi = rssi,
              )
            _snapshot.update { current ->
              val updated =
                (current.discoveredHosts.filterNot { it.address == addr } + host)
                  .sortedWith(
                    compareByDescending<DiscoveredBtHost> { it.isLikelyComputer }
                      .thenByDescending { it.name != "Unnamed Bluetooth Device" }
                      .thenBy { it.name.lowercase() }
                  )
              current.copy(discoveredHosts = updated)
            }
          }

          BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
            _snapshot.update { current ->
              current.copy(
                isDiscovering = false,
                lastEventSummary =
                  if (current.discoveredHosts.isEmpty()) {
                    "Discovery finished — no new devices found."
                  } else {
                    "Discovery finished (${current.discoveredHosts.size} device(s))."
                  },
                lastCheckedAtMs = System.currentTimeMillis(),
              )
            }
          }

          BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
            if (!hasBluetoothPermissions()) return
            val device =
              IntentCompat.getParcelableExtra(
                intent,
                BluetoothDevice.EXTRA_DEVICE,
                BluetoothDevice::class.java,
              ) ?: return
            val addr = runCatching { device.address }.getOrNull() ?: return
            val newState =
              intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)
            val prevState =
              intent.getIntExtra(
                BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE,
                BluetoothDevice.BOND_NONE,
              )
            val name =
              runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Windows PC"
            val bondedList = readBondedHosts()
            val matchesPending = pendingBondAddress == addr

            when (newState) {
              BluetoothDevice.BOND_BONDING -> {
                _snapshot.update {
                  it.copy(
                    bondingStatus = BondingStatus.BONDING,
                    bondingHostAddress = addr,
                    bondingHostName = name,
                    bondingFeedback = "Pairing with $name… confirm on both devices.",
                    bondedHosts = bondedList,
                  )
                }
              }
              BluetoothDevice.BOND_BONDED -> {
                if (matchesPending) pendingBondAddress = null
                appendHistory("BOND_OK: Paired with $name (HID not verified yet)")
                _snapshot.update {
                  it.copy(
                    bondingStatus = BondingStatus.BONDED,
                    bondingHostAddress = addr,
                    bondingHostName = name,
                    bondingFeedback =
                      "Bluetooth paired with $name. Verifying Classic HID connection next…",
                    bondedHosts = bondedList,
                    discoveredHosts = it.discoveredHosts.filterNot { d -> d.address == addr },
                    lastEventSummary = "Bluetooth bonded with $name.",
                    lastCheckedAtMs = System.currentTimeMillis(),
                    hidEventHistory = snapshotHistory(),
                  )
                }
              }
              BluetoothDevice.BOND_NONE -> {
                if (matchesPending || prevState == BluetoothDevice.BOND_BONDING) {
                  pendingBondAddress = null
                  appendHistory("BOND_FAILED: Pairing failed/cancelled with $name")
                  logDiagnostic(
                    severity = DiagnosticSeverity.WARNING,
                    operation = "onBondStateChanged",
                    errorCode = "BT_BOND_FAILED",
                    description = "Bluetooth pairing with $name did not complete or was cancelled.",
                    retrySafe = true,
                  )
                  _snapshot.update {
                    it.copy(
                      bondingStatus = BondingStatus.FAILED,
                      bondingHostAddress = addr,
                      bondingHostName = name,
                      bondingFeedback =
                        "Pairing with $name did not complete or was cancelled. Try again or pair in Bluetooth Settings.",
                      bondedHosts = bondedList,
                      lastEventSummary = "Pairing failed/cancelled with $name.",
                      lastCheckedAtMs = System.currentTimeMillis(),
                      hidEventHistory = snapshotHistory(),
                    )
                  }
                } else {
                  _snapshot.update { it.copy(bondedHosts = bondedList) }
                }
              }
            }
          }
        }
      }
    }

  private fun scheduleServiceStartTimeout(gen: Long) {
    cancelServiceStartTimeout()
    val runnable = Runnable {
      val stale = synchronized(stateLock) { gen != attemptGeneration || !serviceStartRequested }
      if (stale) return@Runnable
      synchronized(stateLock) { serviceStartRequested = false }
      failVerification(
        errorCode = "HID_SERVICE_START_TIMEOUT",
        detail =
          "Android did not start the Bluetooth HID foreground service within ${SERVICE_START_TIMEOUT_MS / 1000}s. Check Battery Saver settings and tap Retry.",
        releaseResources = true,
      )
    }
    serviceStartTimeoutRunnable = runnable
    mainHandler.postDelayed(runnable, SERVICE_START_TIMEOUT_MS)
  }

  private fun scheduleProxyTimeout(gen: Long) {
    cancelProxyTimeout()
    val runnable = Runnable {
      val stale = synchronized(stateLock) { gen != attemptGeneration || !proxyRequested }
      if (stale) return@Runnable
      synchronized(stateLock) { proxyRequested = false }
      failVerification(
        errorCode = "HID_PROXY_TIMEOUT",
        detail =
          "Timed out waiting for Android's HID_DEVICE profile callback (${PROXY_ACQUIRE_TIMEOUT_MS / 1000}s). Toggle Bluetooth off/on and tap Retry.",
        releaseResources = true,
        targetState = HidProbeState.PROXY_UNAVAILABLE,
      )
    }
    proxyTimeoutRunnable = runnable
    mainHandler.postDelayed(runnable, PROXY_ACQUIRE_TIMEOUT_MS)
  }

  private fun scheduleRegistrationTimeout(gen: Long) {
    cancelRegistrationTimeout()
    val runnable = Runnable {
      val stale = synchronized(stateLock) { gen != attemptGeneration || !registrationInFlight }
      if (stale) return@Runnable
      synchronized(stateLock) { registrationInFlight = false }
      failVerification(
        errorCode = "HID_REGISTER_TIMEOUT",
        detail =
          "registerApp() callback never arrived within ${REGISTRATION_TIMEOUT_MS / 1000}s. Close other Bluetooth keyboard apps and tap Retry.",
        releaseResources = true,
      )
    }
    registrationTimeoutRunnable = runnable
    mainHandler.postDelayed(runnable, REGISTRATION_TIMEOUT_MS)
  }

  private fun scheduleConnectionTimeout(gen: Long, targetName: String) {
    cancelConnectionTimeout()
    val runnable = Runnable {
      val nowMs = System.currentTimeMillis()
      val previous = _snapshot.value.state
      val timedOutAddr =
        synchronized(stateLock) {
          if (gen != attemptGeneration || pendingConnectAddress == null) return@Runnable
          val addr = pendingConnectAddress
          lastTimedOutAddress = addr
          lastTimedOutAtMs = nowMs
          pendingConnectAddress = null
          pendingConnectName = null
          addr
        }
      appendHistory("CONN_TIMEOUT: Timed out waiting for $targetName (${CONNECTION_TIMEOUT_MS / 1000}s)")
      _snapshot.update {
        it.copy(
          state = HidProbeState.CONNECTION_TIMED_OUT,
          previousState = previous,
          detail =
            "Connection took too long for $targetName (${CONNECTION_TIMEOUT_MS / 1000}s). Make sure your laptop is awake, then try again or select Connect in Windows Bluetooth Settings.",
          waitingForWindowsPull = false,
          targetHostAddress = timedOutAddr,
          targetHostName = targetName,
          lastAttemptStartedAtMs = null,
          lastErrorCode = "HID_CONNECT_TIMEOUT",
          lastEventSummary = "Connection timeout waiting for $targetName.",
          lastCheckedAtMs = nowMs,
          hidEventHistory = snapshotHistory(),
        )
      }
      logDiagnostic(
        severity = DiagnosticSeverity.ERROR,
        operation = "connectToBondedHost",
        errorCode = "HID_CONNECT_TIMEOUT",
        description =
          "Timed out waiting for $targetName to establish Classic HID connection (${CONNECTION_TIMEOUT_MS / 1000}s). " +
            "Windows may require clicking Connect in Bluetooth Settings.",
        connectionState = HidProbeState.CONNECTION_TIMED_OUT.name,
        previousState = previous.name,
        newState = HidProbeState.CONNECTION_TIMED_OUT.name,
        retrySafe = true,
      )
    }
    connectionTimeoutRunnable = runnable
    mainHandler.postDelayed(runnable, CONNECTION_TIMEOUT_MS)
  }

  private fun cancelServiceStartTimeout() {
    serviceStartTimeoutRunnable?.let(mainHandler::removeCallbacks)
    serviceStartTimeoutRunnable = null
  }

  private fun cancelProxyTimeout() {
    proxyTimeoutRunnable?.let(mainHandler::removeCallbacks)
    proxyTimeoutRunnable = null
  }

  private fun cancelRegistrationTimeout() {
    registrationTimeoutRunnable?.let(mainHandler::removeCallbacks)
    registrationTimeoutRunnable = null
  }

  private fun cancelConnectionTimeout() {
    connectionTimeoutRunnable?.let(mainHandler::removeCallbacks)
    connectionTimeoutRunnable = null
  }

  private fun cancelAllTimeouts() {
    cancelServiceStartTimeout()
    cancelProxyTimeout()
    cancelRegistrationTimeout()
    cancelConnectionTimeout()
  }

  private fun failVerification(
    errorCode: String,
    detail: String,
    throwable: Throwable? = null,
    releaseResources: Boolean,
    targetState: HidProbeState = HidProbeState.VERIFICATION_FAILED,
  ) {
    val previous = _snapshot.value.state
    appendHistory("FAIL[$errorCode]: $detail")
    if (releaseResources) {
      releaseProxyInternal()
    }
    _snapshot.update {
      it.copy(
        state = targetState,
        previousState = previous,
        detail = detail,
        proxyAcquired = if (releaseResources) false else it.proxyAcquired,
        appRegistered = if (releaseResources) false else it.appRegistered,
        registrationInFlight = false,
        waitingForWindowsPull = false,
        lastAttemptStartedAtMs = null,
        lastErrorCode = errorCode,
        lastEventSummary = detail,
        lastCheckedAtMs = System.currentTimeMillis(),
        hidEventHistory = snapshotHistory(),
      )
    }
    logDiagnostic(
      severity = DiagnosticSeverity.ERROR,
      operation = "hidVerification",
      errorCode = errorCode,
      description = detail,
      throwable = throwable,
      connectionState = targetState.name,
      previousState = previous.name,
      newState = targetState.name,
      retrySafe = true,
    )
  }

  private fun logDiagnostic(
    severity: DiagnosticSeverity,
    operation: String,
    errorCode: String,
    description: String,
    throwable: Throwable? = null,
    connectionState: String? = _snapshot.value.state.name,
    previousState: String? = _snapshot.value.previousState?.name,
    newState: String? = connectionState,
    retrySafe: Boolean = true,
  ) {
    val snap = _snapshot.value
    val btState = snap.btAdapterStateLabel ?: adapterStateLabel(runCatching { bluetoothAdapter?.state }.getOrNull())
    val deviceState =
      "api=${snap.apiSupported},perm=${snap.permissionsGranted},bt=${snap.bluetoothEnabled}," +
        "btState=$btState,proxy=${snap.proxyAcquired},reg=${snap.appRegistered}," +
        "plugged=$lastPluggedDevicePresent,bonded=${snap.bondedHosts.size}"
    diagnostics.record(
      severity = severity,
      component = "BluetoothHID",
      operation = operation,
      errorCode = errorCode,
      description = description,
      throwable = throwable,
      connectionState = connectionState,
      previousState = previousState,
      newState = newState,
      deviceState = deviceState,
      retrySafe = retrySafe,
    )
  }

  private fun appendHistory(entry: String) {
    val line = "${DiagnosticsManager.formatIsoUtc(System.currentTimeMillis())} $entry"
    synchronized(hidHistoryBuffer) {
      if (hidHistoryBuffer.size >= MAX_HID_HISTORY) {
        hidHistoryBuffer.removeFirst()
      }
      hidHistoryBuffer.addLast(line)
    }
  }

  private fun snapshotHistory(): List<String> =
    synchronized(hidHistoryBuffer) { hidHistoryBuffer.toList() }

  private fun deviceClassLabel(majorClass: Int?): String =
    when (majorClass) {
      BluetoothClass.Device.Major.COMPUTER -> "Computer"
      BluetoothClass.Device.Major.PHONE -> "Phone"
      BluetoothClass.Device.Major.AUDIO_VIDEO -> "Audio / Video"
      BluetoothClass.Device.Major.PERIPHERAL -> "Peripheral"
      BluetoothClass.Device.Major.WEARABLE -> "Wearable"
      BluetoothClass.Device.Major.IMAGING -> "Imaging"
      BluetoothClass.Device.Major.TOY -> "Toy"
      BluetoothClass.Device.Major.HEALTH -> "Health"
      BluetoothClass.Device.Major.NETWORKING -> "Networking"
      BluetoothClass.Device.Major.MISC -> "Misc"
      else -> "Other"
    }

  private fun adapterStateLabel(state: Int?): String =
    when (state) {
      BluetoothAdapter.STATE_ON -> "ON"
      BluetoothAdapter.STATE_OFF -> "OFF"
      BluetoothAdapter.STATE_TURNING_ON -> "TURNING_ON"
      BluetoothAdapter.STATE_TURNING_OFF -> "TURNING_OFF"
      else -> "UNKNOWN"
    }

  private fun bondStateLabel(state: Int): String =
    when (state) {
      BluetoothDevice.BOND_BONDED -> "BONDED"
      BluetoothDevice.BOND_BONDING -> "BONDING"
      else -> "NONE"
    }

  private fun stopForegroundNotificationOnly() {
    runCatching {
      val intent =
        Intent(appContext, WalletHidForegroundService::class.java).apply {
          action = WalletHidForegroundService.ACTION_STOP_FOREGROUND_ONLY
        }
      appContext.startService(intent)
    }
  }

  private fun cancelPendingCloseProxyIfSame(newProxy: BluetoothHidDevice) {
    pendingCloseProxyRunnable?.let(mainHandler::removeCallbacks)
    val stale = pendingCloseProxy
    pendingCloseProxyRunnable = null
    pendingCloseProxy = null
    if (stale != null && stale !== newProxy) {
      runCatching { bluetoothAdapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, stale) }
    }
  }

  @SuppressLint("MissingPermission")
  private fun releaseProxyInternal(deferCloseProxy: Boolean = false) {
    val shouldRun =
      synchronized(stateLock) {
        if (cleanupInProgress) return
        cleanupInProgress = true
        true
      }
    if (!shouldRun) return
    try {
      cancelAllTimeouts()
      stopDiscovery()
      unregisterBluetoothReceiver()
      val proxyToClose = hidDevice
      val active = connectedDevice
      connectedDevice = null
      hidDevice = null
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && proxyToClose != null) {
        if (active != null && hasBluetoothPermissions()) {
          runCatching {
            proxyToClose.sendReport(active, HidKeymap.REPORT_ID, HidKeymap.RELEASE_REPORT)
          }
          runCatching { proxyToClose.disconnect(active) }
        }
        if (hasBluetoothPermissions()) {
          runCatching { proxyToClose.unregisterApp() }
        }
        if (deferCloseProxy) {
          // Give Android's Bluetooth stack time to process asynchronous unregisterApp()
          // before closing the profile proxy to avoid HyperOS / btif teardown races.
          pendingCloseProxyRunnable?.let(mainHandler::removeCallbacks)
          pendingCloseProxy = proxyToClose
          val closeRunnable = Runnable {
            val target = pendingCloseProxy
            pendingCloseProxy = null
            pendingCloseProxyRunnable = null
            if (target != null && target !== hidDevice) {
              runCatching {
                bluetoothAdapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, target)
              }
            }
          }
          pendingCloseProxyRunnable = closeRunnable
          mainHandler.postDelayed(closeRunnable, PROXY_CLOSE_DELAY_MS)
        } else {
          pendingCloseProxyRunnable?.let(mainHandler::removeCallbacks)
          pendingCloseProxy = null
          pendingCloseProxyRunnable = null
          runCatching {
            bluetoothAdapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, proxyToClose)
          }
        }
      }
      synchronized(stateLock) {
        serviceStartRequested = false
        proxyRequested = false
        registrationInFlight = false
        pendingBondAddress = null
        pendingConnectAddress = null
        pendingConnectName = null
        lastConnectDispatchedAtMs = 0L
        lastConnectingAtMs = 0L
        lastPluggedDevicePresent = false
        lastCallbackStateByAddress.clear()
      }
    } finally {
      synchronized(stateLock) { cleanupInProgress = false }
    }
  }

  companion object {
    private const val KEY_HOLD_DELAY_MS = 18L
    private const val KEY_GAP_DELAY_MS = 22L
    private const val MAX_HID_HISTORY = 40
    private const val LATE_DISCONNECT_SUPPRESS_WINDOW_MS = 4_000L
    private const val PROXY_CLOSE_DELAY_MS = 150L
    const val SERVICE_START_TIMEOUT_MS = 6_000L
    const val PROXY_ACQUIRE_TIMEOUT_MS = 8_000L
    const val REGISTRATION_TIMEOUT_MS = 10_000L
    const val CONNECTION_TIMEOUT_MS = HidProbeSnapshot.DEFAULT_CONNECTION_TIMEOUT_MS
  }
}

/**
 * Shared process-local holder so [WalletHidForegroundService] binds to the same
 * [AndroidHidKeyboardManager] instance used by Wallet UI and ViewModels.
 */
object HidManagerRegistry {
  @Volatile private var instance: AndroidHidKeyboardManager? = null

  fun get(context: Context): AndroidHidKeyboardManager =
    instance
      ?: synchronized(this) {
        instance ?: AndroidHidKeyboardManager(context.applicationContext).also { instance = it }
      }
}

/**
 * API 34+ compliant `connectedDevice` foreground service hosting the Bluetooth Classic HID
 * Device profile proxy so Android / HyperOS keeps registration alive during verification.
 */
class WalletHidForegroundService : Service() {
  private var skipDestroyCleanup = false

  override fun onCreate() {
    super.onCreate()
    ensureChannel()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    val manager = HidManagerRegistry.get(applicationContext)
    when (intent?.action) {
      ACTION_STOP_PROBE -> {
        skipDestroyCleanup = true
        manager.onServiceDestroyed()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        return START_NOT_STICKY
      }
      ACTION_STOP_FOREGROUND_ONLY -> {
        skipDestroyCleanup = true
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        return START_NOT_STICKY
      }
    }
    skipDestroyCleanup = false

    if (!manager.hasBluetoothPermissions()) {
      manager.onServiceStartForegroundFailed(
        SecurityException("Missing BLUETOOTH_CONNECT or BLUETOOTH_ADVERTISE permission.")
      )
      skipDestroyCleanup = true
      stopSelf()
      return START_NOT_STICKY
    }

    val notification = buildNotification()
    val startedForeground =
      runCatching {
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
              NOTIFICATION_ID,
              notification,
              ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            )
          } else {
            startForeground(NOTIFICATION_ID, notification)
          }
        }
        .onFailure { err ->
          manager.onServiceStartForegroundFailed(err)
          skipDestroyCleanup = true
          stopSelf()
        }
        .isSuccess

    if (startedForeground) {
      manager.onServiceStarted()
    }
    return START_NOT_STICKY
  }

  override fun onDestroy() {
    if (!skipDestroyCleanup) {
      HidManagerRegistry.get(applicationContext).onServiceDestroyed()
    }
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private fun ensureChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val channel =
        NotificationChannel(
          CHANNEL_ID,
          getString(R.string.hid_probe_title),
          NotificationManager.IMPORTANCE_LOW,
        ).apply {
          description = "Active only while verifying or testing Bluetooth Classic HID."
          setShowBadge(false)
        }
      getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }
  }

  private fun buildNotification(): Notification =
    NotificationCompat.Builder(this, CHANNEL_ID)
      .setContentTitle(getString(R.string.hid_probe_title))
      .setContentText("Verifying Bluetooth Classic HID keyboard (no credentials stored).")
      .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
      .setOngoing(true)
      .setPriority(NotificationCompat.PRIORITY_LOW)
      .build()

  companion object {
    const val ACTION_START_PROBE = "com.aistudio.wallet.action.START_HID_PROBE"
    const val ACTION_STOP_PROBE = "com.aistudio.wallet.action.STOP_HID_PROBE"
    const val ACTION_STOP_FOREGROUND_ONLY = "com.aistudio.wallet.action.STOP_HID_FOREGROUND_ONLY"
    private const val CHANNEL_ID = "wallet_hid_probe_channel"
    private const val NOTIFICATION_ID = 4101
  }
}
