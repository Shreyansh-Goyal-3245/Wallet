package com.example.di

import android.content.Context
import com.example.ble.AndroidBleTransport
import com.example.ble.WalletDeviceAuthenticator
import com.example.ble.WalletPairingTransport
import com.example.core.ports.ActionAuthorizer
import com.example.core.ports.BleTransportPort
import com.example.core.ports.CredentialVaultPort
import com.example.core.ports.DeviceAuthenticator
import com.example.core.ports.PairingTransport
import com.example.data.local.WalletDatabase
import com.example.diagnostics.DiagnosticsManager
import com.example.diagnostics.DiagnosticsRecorder
import com.example.hid.HidKeyboardPort
import com.example.hid.HidManagerRegistry
import com.example.data.repository.DataStoreSettingsRepository
import com.example.data.repository.SettingsRepository
import com.example.data.repository.WalletRepository
import com.example.security.AndroidBiometricActionAuthorizer
import com.example.security.AndroidKeystoreCredentialVault
import com.example.widget.WalletWidgetUpdater

class WalletAppContainer(context: Context) {
  private val appContext = context.applicationContext

  val diagnosticsManager: DiagnosticsManager by lazy {
    DiagnosticsManager.create(appContext).also { it.installUncaughtExceptionHandler() }
  }
  val diagnosticsRecorder: DiagnosticsRecorder
    get() = diagnosticsManager

  val database: WalletDatabase by lazy { WalletDatabase.build(appContext) }
  val settingsRepository: SettingsRepository by lazy { DataStoreSettingsRepository(appContext) }

  // Stage 3 real hardware-backed ECDSA P-256 Keystore vault (StrongBox -> TEE fallback).
  val credentialVaultPort: CredentialVaultPort by lazy {
    AndroidKeystoreCredentialVault(appContext)
  }

  val walletRepository: WalletRepository by lazy {
    WalletRepository(
      dao = database.walletDao(),
      settingsRepository = settingsRepository,
      onDevicesChanged = { WalletWidgetUpdater.refreshAll(appContext) },
      credentialVault = credentialVaultPort,
      diagnostics = diagnosticsManager,
    )
  }

  // Stage 3 real action-based AndroidX BiometricPrompt authorizer (never locks app launch).
  val actionAuthorizer: ActionAuthorizer by lazy {
    AndroidBiometricActionAuthorizer(appContext, settingsRepository, diagnosticsManager)
  }

  // Stage 3 real offline Android BLE transport (strictly honest when permissions/radio/companion missing).
  val bleTransport: AndroidBleTransport by lazy { AndroidBleTransport(appContext) }
  val bleTransportPort: BleTransportPort
    get() = bleTransport

  val pairingTransport: PairingTransport by lazy { WalletPairingTransport(bleTransport) }

  // Real Bluetooth Classic HID keyboard manager (strictly credential-free in current build).
  val hidKeyboardPort: HidKeyboardPort by lazy {
    HidManagerRegistry.get(appContext).also { it.attachDiagnostics(diagnosticsManager) }
  }

  val deviceAuthenticator: DeviceAuthenticator by lazy {
    WalletDeviceAuthenticator(
      repository = walletRepository,
      bleTransport = bleTransport,
      credentialVault = credentialVaultPort,
      actionAuthorizer = actionAuthorizer,
    )
  }

  suspend fun refreshWidgets() {
    runCatching { WalletWidgetUpdater.refreshAll(appContext) }
  }

  companion object {
    @Volatile private var instance: WalletAppContainer? = null

    fun get(context: Context): WalletAppContainer =
      instance
        ?: synchronized(this) {
          instance ?: WalletAppContainer(context).also { instance = it }
        }
  }
}
