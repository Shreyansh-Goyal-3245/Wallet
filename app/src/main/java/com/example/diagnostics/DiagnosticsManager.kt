package com.example.diagnostics

import android.content.Context
import android.os.Build
import com.example.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Local-only centralized diagnostic recorder persisted atomically inside app-private storage.
 * Never transmits anything over the network and strictly sanitizes all stored/exported strings.
 */
class DiagnosticsManager(
  private val storageFile: File? = null,
  private val clockMs: () -> Long = { System.currentTimeMillis() },
  private val maxEvents: Int = MAX_EVENTS,
) : DiagnosticsRecorder {

  private val lock = Any()
  private val buffer = mutableListOf<DiagnosticEvent>()
  private val _events = MutableStateFlow<List<DiagnosticEvent>>(emptyList())
  override val events: StateFlow<List<DiagnosticEvent>> = _events.asStateFlow()

  @Volatile private var exceptionHandlerInstalled = false

  init {
    loadFromDisk()
  }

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
  ) {
    val (throwableDetails, stackTrace) = DiagnosticSanitizer.formatThrowable(throwable)
    val event =
      DiagnosticEvent(
        id = UUID.randomUUID().toString(),
        timestampMs = clockMs(),
        severity = severity,
        component = DiagnosticSanitizer.sanitize(component, 64) ?: "Unknown",
        operation = DiagnosticSanitizer.sanitize(operation, 96) ?: "Unknown",
        errorCode = DiagnosticSanitizer.sanitize(errorCode, 64) ?: "UNKNOWN",
        description =
          DiagnosticSanitizer.sanitize(description, DiagnosticSanitizer.MAX_DESCRIPTION_LENGTH)
            ?: "Diagnostic event recorded.",
        exceptionDetails =
          DiagnosticSanitizer.sanitize(exceptionDetails, DiagnosticSanitizer.MAX_EXCEPTION_LENGTH)
            ?: throwableDetails,
        stackTrace = stackTrace,
        connectionState = DiagnosticSanitizer.sanitize(connectionState, 128),
        previousState = DiagnosticSanitizer.sanitize(previousState, 96),
        newState = DiagnosticSanitizer.sanitize(newState, 96),
        deviceState = DiagnosticSanitizer.sanitize(deviceState, 160),
        retrySafe = retrySafe,
      )

    synchronized(lock) {
      buffer.add(0, event)
      if (buffer.size > maxEvents) {
        buffer.subList(maxEvents, buffer.size).clear()
      }
      val snapshot = buffer.toList()
      _events.value = snapshot
      persistToDiskLocked(snapshot)
    }
  }

  override fun clear() {
    synchronized(lock) {
      buffer.clear()
      _events.value = emptyList()
      runCatching {
        if (storageFile != null && storageFile.exists()) {
          storageFile.delete()
        }
      }
    }
  }

  override fun exportJsonReport(environment: DiagnosticsEnvironmentInfo): String {
    val snapshot = synchronized(lock) { buffer.toList() }
    val root = JSONObject()
    root.put("reportFormat", "wallet-diagnostics-v1")
    root.put("exportedAt", formatIsoUtc(clockMs()))
    root.put("privacyNotice", "Sanitized local-only diagnostics. No PINs, passwords, keys, tokens, or biometric data included.")
    root.put("appVersion", environment.appVersion)
    root.put("buildNumber", environment.buildNumber)
    root.put("androidVersion", environment.androidVersion)
    root.put("sdkInt", environment.sdkInt)
    root.put("deviceManufacturer", DiagnosticSanitizer.sanitize(environment.deviceManufacturer, 64) ?: "Unknown")
    root.put("deviceModel", DiagnosticSanitizer.sanitize(environment.deviceModel, 64) ?: "Unknown")

    val bt = environment.bluetoothCapabilities
    root.put(
      "bluetoothCapabilities",
      JSONObject().apply {
        put("hasClassicBluetoothFeature", bt.hasClassicBluetoothFeature)
        put("hasBleFeature", bt.hasBleFeature)
        put("hidDeviceApiSupported", bt.hidDeviceApiSupported)
        put("connectPermissionGranted", bt.connectPermissionGranted)
        put("scanPermissionGranted", bt.scanPermissionGranted)
        put("advertisePermissionGranted", bt.advertisePermissionGranted)
        put("notificationPermissionGranted", bt.notificationPermissionGranted)
        put("bluetoothEnabled", bt.bluetoothEnabled)
        put("hidProxyAcquired", bt.hidProxyAcquired)
        put("hidAppRegistered", bt.hidAppRegistered)
        put("hidState", bt.hidState)
      },
    )

    root.put("hidHistoryCount", environment.hidHistory.size)
    root.put(
      "hidRegistrationAndConnectionHistory",
      JSONArray().apply {
        environment.hidHistory.forEach { entry ->
          put(DiagnosticSanitizer.sanitize(entry, 240).orEmpty())
        }
      },
    )

    root.put("eventCount", snapshot.size)
    root.put(
      "events",
      JSONArray().apply {
        snapshot.forEach { event ->
          put(
            JSONObject().apply {
              put("id", event.id)
              put("timestampMs", event.timestampMs)
              put("timestampUtc", formatIsoUtc(event.timestampMs))
              put("severity", event.severity.name)
              put("component", DiagnosticSanitizer.sanitize(event.component, 64) ?: "Unknown")
              put("operation", DiagnosticSanitizer.sanitize(event.operation, 96) ?: "Unknown")
              put("errorCode", DiagnosticSanitizer.sanitize(event.errorCode, 64) ?: "UNKNOWN")
              put(
                "description",
                DiagnosticSanitizer.sanitize(event.description, DiagnosticSanitizer.MAX_DESCRIPTION_LENGTH)
                  .orEmpty(),
              )
              if (!event.exceptionDetails.isNullOrBlank()) {
                put(
                  "exceptionDetails",
                  DiagnosticSanitizer.sanitize(
                    event.exceptionDetails,
                    DiagnosticSanitizer.MAX_EXCEPTION_LENGTH,
                  ),
                )
              }
              if (!event.stackTrace.isNullOrBlank()) {
                put(
                  "stackTrace",
                  DiagnosticSanitizer.sanitize(
                    event.stackTrace,
                    DiagnosticSanitizer.MAX_STACK_TRACE_LENGTH,
                  ),
                )
              }
              if (!event.connectionState.isNullOrBlank()) {
                put("connectionState", DiagnosticSanitizer.sanitize(event.connectionState, 128))
              }
              if (!event.previousState.isNullOrBlank()) {
                put("previousState", DiagnosticSanitizer.sanitize(event.previousState, 96))
              }
              if (!event.newState.isNullOrBlank()) {
                put("newState", DiagnosticSanitizer.sanitize(event.newState, 96))
              }
              if (!event.deviceState.isNullOrBlank()) {
                put("deviceState", DiagnosticSanitizer.sanitize(event.deviceState, 160))
              }
              put("retrySafe", event.retrySafe)
            }
          )
        }
      },
    )
    return root.toString(2)
  }

  fun installUncaughtExceptionHandler() {
    if (exceptionHandlerInstalled) return
    synchronized(this) {
      if (exceptionHandlerInstalled) return
      val previous = Thread.getDefaultUncaughtExceptionHandler()
      Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
        runCatching {
          record(
            severity = DiagnosticSeverity.CRITICAL,
            component = "AppRuntime",
            operation = "UncaughtException(${thread.name})",
            errorCode = "UNCAUGHT_EXCEPTION",
            description = "Unexpected application exception caused termination.",
            throwable = throwable,
            retrySafe = false,
          )
        }
        previous?.uncaughtException(thread, throwable)
      }
      exceptionHandlerInstalled = true
    }
  }

  private fun loadFromDisk() {
    val file = storageFile ?: return
    if (!file.exists()) return
    runCatching {
      val text = file.readText()
      if (text.isBlank()) return
      val array = JSONArray(text)
      val loaded = mutableListOf<DiagnosticEvent>()
      for (i in 0 until minOf(array.length(), maxEvents)) {
        val obj = array.optJSONObject(i) ?: continue
        val severity =
          runCatching { DiagnosticSeverity.valueOf(obj.optString("severity", "INFO")) }
            .getOrDefault(DiagnosticSeverity.INFO)
        loaded.add(
          DiagnosticEvent(
            id = obj.optString("id", UUID.randomUUID().toString()),
            timestampMs = obj.optLong("timestampMs", 0L),
            severity = severity,
            component = obj.optString("component", "Unknown"),
            operation = obj.optString("operation", "Unknown"),
            errorCode = obj.optString("errorCode", "UNKNOWN"),
            description = obj.optString("description", ""),
            exceptionDetails = obj.optString("exceptionDetails").takeIf { it.isNotBlank() },
            stackTrace = obj.optString("stackTrace").takeIf { it.isNotBlank() },
            connectionState = obj.optString("connectionState").takeIf { it.isNotBlank() },
            previousState = obj.optString("previousState").takeIf { it.isNotBlank() },
            newState = obj.optString("newState").takeIf { it.isNotBlank() },
            deviceState = obj.optString("deviceState").takeIf { it.isNotBlank() },
            retrySafe = obj.optBoolean("retrySafe", true),
          )
        )
      }
      synchronized(lock) {
        buffer.clear()
        buffer.addAll(loaded)
        _events.value = loaded
      }
    }
  }

  private fun persistToDiskLocked(snapshot: List<DiagnosticEvent>) {
    val file = storageFile ?: return
    runCatching {
      val array = JSONArray()
      snapshot.forEach { event ->
        array.put(
          JSONObject().apply {
            put("id", event.id)
            put("timestampMs", event.timestampMs)
            put("severity", event.severity.name)
            put("component", event.component)
            put("operation", event.operation)
            put("errorCode", event.errorCode)
            put("description", event.description)
            event.exceptionDetails?.let { put("exceptionDetails", it) }
            event.stackTrace?.let { put("stackTrace", it) }
            event.connectionState?.let { put("connectionState", it) }
            event.previousState?.let { put("previousState", it) }
            event.newState?.let { put("newState", it) }
            event.deviceState?.let { put("deviceState", it) }
            put("retrySafe", event.retrySafe)
          }
        )
      }
      file.parentFile?.mkdirs()
      val tmp = File(file.parentFile, "${file.name}.tmp")
      tmp.writeText(array.toString())
      if (!tmp.renameTo(file)) {
        file.writeText(array.toString())
        tmp.delete()
      }
    }
  }

  companion object {
    const val FILE_NAME = "wallet_diagnostics.json"
    const val MAX_EVENTS = 200

    fun create(context: Context): DiagnosticsManager =
      DiagnosticsManager(storageFile = File(context.applicationContext.filesDir, FILE_NAME))

    fun formatIsoUtc(timestampMs: Long): String {
      val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
      sdf.timeZone = TimeZone.getTimeZone("UTC")
      return sdf.format(Date(timestampMs))
    }

    fun buildDefaultEnvironmentInfo(
      capabilities: BluetoothCapabilitiesSnapshot,
      hidHistory: List<String>,
    ): DiagnosticsEnvironmentInfo =
      DiagnosticsEnvironmentInfo(
        appVersion = BuildConfig.VERSION_NAME,
        buildNumber = BuildConfig.VERSION_CODE,
        androidVersion = Build.VERSION.RELEASE ?: "Unknown",
        sdkInt = Build.VERSION.SDK_INT,
        deviceManufacturer = Build.MANUFACTURER ?: "Unknown",
        deviceModel = Build.MODEL ?: "Unknown",
        bluetoothCapabilities = capabilities,
        hidHistory = hidHistory,
      )
  }
}
