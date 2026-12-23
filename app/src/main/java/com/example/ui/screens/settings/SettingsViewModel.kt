package com.example.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.model.ThemeMode
import com.example.core.model.WalletSettings
import com.example.data.repository.SettingsRepository
import com.example.data.repository.WalletRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

class SettingsViewModel(
  private val settingsRepository: SettingsRepository,
  private val walletRepository: WalletRepository,
  private val onThemeChanged: suspend () -> Unit = {},
) : ViewModel() {

  private val resetMutex = Mutex()
  private val _isProcessing = MutableStateFlow(false)
  val isProcessing: StateFlow<Boolean> = _isProcessing.asStateFlow()

  private val _feedbackMessage = MutableStateFlow<String?>(null)
  val feedbackMessage: StateFlow<String?> = _feedbackMessage.asStateFlow()

  val settings: StateFlow<WalletSettings> =
    settingsRepository.settingsFlow.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5000),
      initialValue = WalletSettings(),
    )

  fun setThemeMode(mode: ThemeMode) {
    viewModelScope.launch {
      settingsRepository.setThemeMode(mode)
      runCatching { onThemeChanged() }
    }
  }

  fun setMotionEnabled(enabled: Boolean) {
    viewModelScope.launch { settingsRepository.setMotionEnabled(enabled) }
  }

  fun setTiltSensitivity(value: Float) {
    viewModelScope.launch { settingsRepository.setTiltSensitivity(value) }
  }

  fun setHapticsEnabled(enabled: Boolean) {
    viewModelScope.launch { settingsRepository.setHapticsEnabled(enabled) }
  }

  fun setBiometricActionAuthEnabled(enabled: Boolean) {
    viewModelScope.launch { settingsRepository.setBiometricActionAuthEnabled(enabled) }
  }

  fun clearHistoryOnly() {
    if (!resetMutex.tryLock()) return
    viewModelScope.launch {
      _isProcessing.value = true
      try {
        walletRepository.clearHistoryOnly()
        _feedbackMessage.value = "Activity history cleared. Saved devices preserved."
      } finally {
        _isProcessing.value = false
        resetMutex.unlock()
      }
    }
  }

  fun resetAllData() {
    if (!resetMutex.tryLock()) return
    viewModelScope.launch {
      _isProcessing.value = true
      try {
        walletRepository.resetAllDataKeepingSettings()
        _feedbackMessage.value = "All devices and history cleared. Preferences preserved."
      } finally {
        _isProcessing.value = false
        resetMutex.unlock()
      }
    }
  }

  fun clearFeedback() {
    _feedbackMessage.value = null
  }
}
