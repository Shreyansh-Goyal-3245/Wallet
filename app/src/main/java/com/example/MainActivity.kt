package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.model.WalletSettings
import com.example.di.WalletAppContainer
import com.example.security.BiometricActivityHost
import com.example.ui.navigation.WalletAppShell
import com.example.ui.theme.WalletTheme

class MainActivity : FragmentActivity() {
  private var requestedStartRoute by mutableStateOf<String?>(null)

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    requestedStartRoute = intent?.getStringExtra(EXTRA_START_ROUTE)
    val container = WalletAppContainer.get(applicationContext)
    setContent {
      val settings by
        container.settingsRepository.settingsFlow.collectAsStateWithLifecycle(
          initialValue = WalletSettings()
        )
      WalletTheme(themeMode = settings.themeMode) {
        WalletAppShell(
          container = container,
          settings = settings,
          initialStartRoute = requestedStartRoute,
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

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    requestedStartRoute = intent.getStringExtra(EXTRA_START_ROUTE)
  }

  companion object {
    const val EXTRA_START_ROUTE = "com.aistudio.wallet.extra.START_ROUTE"
  }
}
