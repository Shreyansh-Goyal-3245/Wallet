package com.example.diagnostics

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class DiagnosticSeverity(val label: String) {
  INFO("INFO"),
  WARNING("WARNING"),
  ERROR("ERROR"),
  CRITICAL("CRITICAL"),
}

data class DiagnosticEvent(
  val id: String,
  val timestampMs: Long,
  val severity: DiagnosticSeverity,
  val component: String,
  val operation: String,
  val errorCode: String,
  val description: String,
  val exceptionDetails: String? = null,
  val stackTrace: String? = null,
  val connectionState: String? = null,
  val previousState: String? = null,
  val newState: String? = null,
  val deviceState: String? = null,
  val retrySafe: Boolean = true,
)

data class BluetoothCapabilitiesSnapshot(
  val hasClassicBluetoothFeature: Boolean = false,
  val hasBleFeature: Boolean = false,
  val hidDeviceApiSupported: Boolean = false,
  val connectPermissionGranted: Boolean = false,
  val scanPermissionGranted: Boolean = false,
  val advertisePermissionGranted: Boolean = false,
  val notificationPermissionGranted: Boolean = false,
  val bluetoothEnabled: Boolean = false,
  val hidProxyAcquired: Boolean = false,
  val hidAppRegistered: Boolean = false,
  val hidState: String = "IDLE",
)

data class DiagnosticsEnvironmentInfo(
  val appVersion: String,
  val buildNumber: Int,
  val androidVersion: String,
  val sdkInt: Int,
  val deviceManufacturer: String,
  val deviceModel: String,
  val bluetoothCapabilities: BluetoothCapabilitiesSnapshot,
  val hidHistory: List<String> = emptyList(),
)

interface DiagnosticsRecorder {
  val events: StateFlow<List<DiagnosticEvent>>

  fun record(
    severity: DiagnosticSeverity,
    component: String,
    operation: String,
    errorCode: String,
    description: String,
    throwable: Throwable? = null,
    exceptionDetails: String? = null,
    connectionState: String? = null,
    previousState: String? = null,
    newState: String? = null,
    deviceState: String? = null,
    retrySafe: Boolean = true,
  )

  fun clear()

  fun exportJsonReport(environment: DiagnosticsEnvironmentInfo): String
}

object NoOpDiagnosticsRecorder : DiagnosticsRecorder {
  private val empty = MutableStateFlow<List<DiagnosticEvent>>(emptyList())
  override val events: StateFlow<List<DiagnosticEvent>> = empty

  override fun record(
    severity: DiagnosticSeverity,
    component: String,
    operation: String,
    errorCode: String,
    description: String,
    throwable: Throwable?,
    exceptionDetails: String?,
    connectionState: String?,
    previousState: String?,
    newState: String?,
    deviceState: String?,
    retrySafe: Boolean,
  ) = Unit

  override fun clear() = Unit

  override fun exportJsonReport(environment: DiagnosticsEnvironmentInfo): String = "{}"
}
