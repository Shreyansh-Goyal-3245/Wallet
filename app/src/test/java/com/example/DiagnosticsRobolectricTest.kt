package com.example

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.model.DeviceCategory
import com.example.core.model.VisualType
import com.example.data.local.WalletDatabase
import com.example.data.repository.WalletRepository
import com.example.diagnostics.BluetoothCapabilitiesSnapshot
import com.example.diagnostics.DiagnosticSanitizer
import com.example.diagnostics.DiagnosticSeverity
import com.example.diagnostics.DiagnosticsEnvironmentInfo
import com.example.diagnostics.DiagnosticsManager
import com.example.ui.screens.history.HistorySection
import com.example.ui.screens.history.HistoryViewModel
import java.io.File
import java.util.concurrent.Executor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DiagnosticsRobolectricTest {

  private val dispatcher = StandardTestDispatcher()
  private lateinit var tempFile: File
  private lateinit var diagnostics: DiagnosticsManager
  private lateinit var database: WalletDatabase
  private lateinit var repository: WalletRepository

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
    val context = ApplicationProvider.getApplicationContext<Context>()
    tempFile = File(context.cacheDir, "test_wallet_diagnostics_${System.nanoTime()}.json")
    diagnostics = DiagnosticsManager(storageFile = tempFile, clockMs = { 1_700_000_000_000L })
    database =
      Room.inMemoryDatabaseBuilder(context, WalletDatabase::class.java)
        .allowMainThreadQueries()
        .setQueryExecutor(Executor { it.run() })
        .setTransactionExecutor(Executor { it.run() })
        .build()
    repository = WalletRepository(database.walletDao(), InMemorySettingsRepository(), diagnostics = diagnostics)
  }

  @After
  fun tearDown() {
    tempFile.delete()
    database.close()
    Dispatchers.resetMain()
  }

  @Test
  fun `diagnostic event creation persists locally and reloads cleanly`() {
    diagnostics.record(
      severity = DiagnosticSeverity.ERROR,
      component = "BluetoothHID",
      operation = "registerApp",
      errorCode = "HID_REGISTER_TIMEOUT",
      description = "Registration callback timed out.",
      throwable = IllegalStateException("Callback missing"),
      connectionState = "REGISTERING",
      previousState = "CONNECTING_PROXY",
      newState = "REGISTERING",
      deviceState = "bt=true,proxy=true,reg=false",
      retrySafe = true,
    )

    val recorded = diagnostics.events.value.single()
    assertTrue(recorded.id.isNotBlank())
    assertEquals(1_700_000_000_000L, recorded.timestampMs)
    assertEquals(DiagnosticSeverity.ERROR, recorded.severity)
    assertEquals("BluetoothHID", recorded.component)
    assertEquals("registerApp", recorded.operation)
    assertEquals("HID_REGISTER_TIMEOUT", recorded.errorCode)
    assertEquals("REGISTERING", recorded.connectionState)
    assertEquals("CONNECTING_PROXY", recorded.previousState)
    assertEquals("REGISTERING", recorded.newState)
    assertTrue(recorded.retrySafe)
    assertNotNull(recorded.exceptionDetails)
    assertNotNull(recorded.stackTrace)

    // Reload from disk into a fresh instance
    val reloaded = DiagnosticsManager(storageFile = tempFile)
    assertEquals(1, reloaded.events.value.size)
    assertEquals(recorded.id, reloaded.events.value.single().id)
    assertEquals("HID_REGISTER_TIMEOUT", reloaded.events.value.single().errorCode)
    assertEquals("CONNECTING_PROXY", reloaded.events.value.single().previousState)
    assertEquals("REGISTERING", reloaded.events.value.single().newState)
  }

  @Test
  fun `sensitive data sanitizer redacts pins passwords tokens keys emails and full MAC addresses`() {
    val raw =
      "User user@example.com failed with pin=123456 password=\"MySecret99\" " +
        "token=eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9 Bearer abcDEF123456 " +
        "on host AA:BB:CC:DD:EE:FF with pin 9876 and key=0123456789abcdef0123456789abcdef0123"
    val sanitized = DiagnosticSanitizer.sanitize(raw).orEmpty()

    assertFalse(sanitized.contains("123456"))
    assertFalse(sanitized.contains("MySecret99"))
    assertFalse(sanitized.contains("eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9"))
    assertFalse(sanitized.contains("abcDEF123456"))
    assertFalse(sanitized.contains("user@example.com"))
    assertFalse(sanitized.contains("9876"))
    assertFalse(sanitized.contains("AA:BB:CC:DD:EE:FF"))
    assertTrue(sanitized.contains("AA:BB:**:**:**:FF"))
    assertTrue(sanitized.contains("[REDACTED]"))
    assertTrue(sanitized.contains("[REDACTED_EMAIL]"))
  }

  @Test
  fun `export JSON report includes metadata capabilities history and redacted events`() {
    diagnostics.record(
      severity = DiagnosticSeverity.CRITICAL,
      component = "BluetoothHID",
      operation = "connect",
      errorCode = "HID_CONNECT_TIMEOUT",
      description = "Timed out with password=supersecret on AA:BB:CC:11:22:33",
      previousState = "WAITING_WINDOWS_CONNECTION",
      newState = "CONNECTION_TIMED_OUT",
      retrySafe = true,
    )

    val env =
      DiagnosticsEnvironmentInfo(
        appVersion = "0.5.0",
        buildNumber = 5,
        androidVersion = "16",
        sdkInt = 36,
        deviceManufacturer = "Xiaomi",
        deviceModel = "23090RA98G",
        bluetoothCapabilities =
          BluetoothCapabilitiesSnapshot(
            hasClassicBluetoothFeature = true,
            hasBleFeature = true,
            hidDeviceApiSupported = true,
            connectPermissionGranted = true,
            scanPermissionGranted = true,
            advertisePermissionGranted = true,
            notificationPermissionGranted = true,
            bluetoothEnabled = true,
            hidProxyAcquired = true,
            hidAppRegistered = false,
            hidState = "CONNECTION_TIMED_OUT",
          ),
        hidHistory = listOf("2026-12-23T00:00:00.000Z REG_START: Calling registerApp()"),
      )

    val json = diagnostics.exportJsonReport(env)
    assertFalse(json.contains("supersecret"))
    assertFalse(json.contains("AA:BB:CC:11:22:33"))

    val parsed = JSONObject(json)
    assertEquals("wallet-diagnostics-v1", parsed.getString("reportFormat"))
    assertEquals("0.5.0", parsed.getString("appVersion"))
    assertEquals(5, parsed.getInt("buildNumber"))
    assertEquals("16", parsed.getString("androidVersion"))
    assertEquals("Xiaomi", parsed.getString("deviceManufacturer"))
    assertEquals("23090RA98G", parsed.getString("deviceModel"))
    assertTrue(parsed.getJSONObject("bluetoothCapabilities").getBoolean("hidDeviceApiSupported"))
    assertEquals(1, parsed.getJSONArray("hidRegistrationAndConnectionHistory").length())
    assertEquals(1, parsed.getInt("hidHistoryCount"))
    assertEquals(1, parsed.getInt("eventCount"))
    val exportedEvent = parsed.getJSONArray("events").getJSONObject(0)
    assertEquals("HID_CONNECT_TIMEOUT", exportedEvent.getString("errorCode"))
    assertEquals("WAITING_WINDOWS_CONNECTION", exportedEvent.getString("previousState"))
    assertEquals("CONNECTION_TIMED_OUT", exportedEvent.getString("newState"))
  }

  @Test
  fun `clearing diagnostic history deletes stored diagnostics without touching activity history`() =
    runTest(dispatcher) {
      repository.createDevice("HP-LAPTOP", DeviceCategory.LAPTOP, VisualType.VECTOR_ICON, "laptop")
      diagnostics.record(
        severity = DiagnosticSeverity.WARNING,
        component = "BiometricAuth",
        operation = "authorize",
        errorCode = "BIOMETRIC_ERR_7",
        description = "Temporary lockout.",
      )
      val vm = HistoryViewModel(repository, SavedStateHandle(), diagnostics = diagnostics)
      advanceUntilIdle()

      vm.setSection(HistorySection.DIAGNOSTICS)
      val beforeClear =
        vm.uiState.first {
          it.section == HistorySection.DIAGNOSTICS && it.diagnosticEvents.size == 1
        }
      assertEquals(1, beforeClear.diagnosticIssueCount)
      assertTrue(beforeClear.totalCount > 0)

      vm.clearDiagnostics()
      advanceUntilIdle()

      val afterClear = vm.uiState.first { it.diagnosticEvents.isEmpty() }
      assertEquals(0, afterClear.diagnosticIssueCount)
      assertTrue(afterClear.totalCount > 0)
      assertFalse(tempFile.exists())
    }
}
