package com.example.widget

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.MainActivity
import com.example.core.model.WalletSettings
import com.example.di.WalletAppContainer
import com.example.security.BiometricActivityHost
import com.example.ui.navigation.NavRoutes
import com.example.ui.screens.auth.AuthenticationScreen
import com.example.ui.screens.auth.AuthenticationViewModel
import com.example.ui.theme.WalletTheme

/**
 * Lightweight standalone authorization Activity launched directly from the home-screen widget.
 *
 * Hosts real biometric + Keystore + BLE authentication checks without opening the full app
 * and never exposes device removal controls.
 */
class WidgetAuthActivity : FragmentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    val container = WalletAppContainer.get(applicationContext)
    val deviceId = intent?.getStringExtra(EXTRA_DEVICE_ID)

    setContent {
      val settings by
        container.settingsRepository.settingsFlow.collectAsStateWithLifecycle(
          initialValue = WalletSettings()
        )
      WalletTheme(themeMode = settings.themeMode) {
        val vm: AuthenticationViewModel =
          viewModel(
            factory =
              viewModelFactory {
                initializer {
                  AuthenticationViewModel(
                    initialDeviceId = deviceId,
                    repository = container.walletRepository,
                    deviceAuthenticator = container.deviceAuthenticator,
                    actionAuthorizer = container.actionAuthorizer,
                  )
                }
              }
          )
        val flowState by vm.flowState.collectAsStateWithLifecycle()
        val devices by vm.availableDevices.collectAsStateWithLifecycle()

        AuthenticationScreen(
          flowState = flowState,
          availableDevices = devices,
          onBack = { finish() },
          onSelectDevice = vm::selectDevice,
          onOpenAddDevice = {
            startActivity(
              Intent(this@WidgetAuthActivity, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_START_ROUTE, NavRoutes.ADD)
              }
            )
            finish()
          },
          onRetry = vm::retryCurrent,
          onCancel = vm::cancelCurrent,
        )
      }
    }
  }

  override fun onResume() {
    super.onResume()
    BiometricActivityHost.attach(this)
  }

  override fun onPause() {
    BiometricActivityHost.detach(this)
    super.onPause()
  }

  companion object {
    const val EXTRA_DEVICE_ID = "com.aistudio.wallet.extra.DEVICE_ID"
  }
}
