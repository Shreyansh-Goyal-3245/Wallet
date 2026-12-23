package com.example.ui.screens.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.model.DeviceCard
import com.example.core.model.EventType
import com.example.core.model.ExecutionMode
import com.example.core.model.SensitiveAction
import com.example.core.ports.ActionAuthorizer
import com.example.data.repository.WalletRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

sealed interface HomeUiState {
  data object Loading : HomeUiState

  data object Empty : HomeUiState

  data class Ready(val devices: List<DeviceCard>) : HomeUiState

  data class Error(val message: String) : HomeUiState
}

class HomeViewModel(
  private val repository: WalletRepository,
  private val actionAuthorizer: ActionAuthorizer,
) : ViewModel() {

  private val _uiState = MutableStateFlow<HomeUiState>(HomeUiState.Loading)
  val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

  private val _isMutating = MutableStateFlow(false)
  val isMutating: StateFlow<Boolean> = _isMutating.asStateFlow()

  private val actionMutex = Mutex()

  init {
    observeDevices()
  }

  fun retryLoad() {
    _uiState.value = HomeUiState.Loading
    observeDevices()
  }

  private fun observeDevices() {
    viewModelScope.launch {
      runCatching { repository.ensureStarterSeeded() }
        .onFailure {
          _uiState.value =
            HomeUiState.Error("Local database could not be initialized. Please retry.")
          return@launch
        }
      repository.devicesFlow
        .catch {
          _uiState.value = HomeUiState.Error("Failed to read saved devices from local storage.")
        }
        .collect { devices ->
          _uiState.value =
            if (devices.isEmpty()) HomeUiState.Empty else HomeUiState.Ready(devices)
        }
    }
  }

  fun moveDeviceUp(deviceId: String) {
    if (!actionMutex.tryLock()) return
    viewModelScope.launch {
      _isMutating.value = true
      try {
        repository.moveDeviceUp(deviceId)
      } finally {
        _isMutating.value = false
        actionMutex.unlock()
      }
    }
  }

  fun moveDeviceDown(deviceId: String) {
    if (!actionMutex.tryLock()) return
    viewModelScope.launch {
      _isMutating.value = true
      try {
        repository.moveDeviceDown(deviceId)
      } finally {
        _isMutating.value = false
        actionMutex.unlock()
      }
    }
  }

  fun removeDevice(deviceId: String, deviceName: String) {
    if (!actionMutex.tryLock()) return
    viewModelScope.launch {
      _isMutating.value = true
      try {
        // Real action-based biometric gate (no app-launch lock).
        val auth = actionAuthorizer.authorize(SensitiveAction.REMOVE_DEVICE)
        if (auth.isPermitted) {
          repository.removeDevice(deviceId)
        } else {
          repository.logEvent(
            deviceId = deviceId,
            deviceNameSnapshot = deviceName,
            eventType = EventType.AUTH_CANCELLED,
            executionMode = ExecutionMode.LOCAL_REAL,
            summary = "Device removal did not proceed.",
          )
        }
      } finally {
        _isMutating.value = false
        actionMutex.unlock()
      }
    }
  }
}
