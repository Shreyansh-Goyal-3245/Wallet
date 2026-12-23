package com.example.ui.screens.details

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.model.DeviceCard
import com.example.core.model.SensitiveAction
import com.example.core.ports.ActionAuthorizer
import com.example.core.ports.CredentialVaultPort
import com.example.core.ports.DevicePublicKeyInfo
import com.example.core.ports.UnavailableCredentialVaultPort
import com.example.data.repository.WalletRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

sealed interface DetailsUiState {
  data object Loading : DetailsUiState

  data class Ready(val device: DeviceCard, val keyInfo: DevicePublicKeyInfo? = null) : DetailsUiState

  data object Missing : DetailsUiState
}

class DeviceDetailsViewModel(
  private val deviceId: String,
  private val repository: WalletRepository,
  private val actionAuthorizer: ActionAuthorizer,
  private val credentialVaultPort: CredentialVaultPort = UnavailableCredentialVaultPort(),
) : ViewModel() {

  private val _uiState = MutableStateFlow<DetailsUiState>(DetailsUiState.Loading)
  val uiState: StateFlow<DetailsUiState> = _uiState.asStateFlow()

  private val _deleted = MutableStateFlow(false)
  val deleted: StateFlow<Boolean> = _deleted.asStateFlow()

  private val _isBusy = MutableStateFlow(false)
  val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

  private val _feedback = MutableStateFlow<String?>(null)
  val feedback: StateFlow<String?> = _feedback.asStateFlow()

  private val opMutex = Mutex()

  init {
    viewModelScope.launch {
      repository.observeDevice(deviceId).collect { card ->
        _uiState.value =
          if (card == null) {
            DetailsUiState.Missing
          } else {
            DetailsUiState.Ready(
              device = card,
              keyInfo = credentialVaultPort.getPublicKeyInfo(card.id),
            )
          }
      }
    }
  }

  fun removeCurrentDevice() {
    val device = (_uiState.value as? DetailsUiState.Ready)?.device ?: return
    if (!opMutex.tryLock()) return
    viewModelScope.launch {
      _isBusy.value = true
      _feedback.value = null
      try {
        val authorization = actionAuthorizer.authorize(SensitiveAction.REMOVE_DEVICE)
        if (authorization.isPermitted) {
          if (repository.removeDevice(device.id)) {
            _deleted.value = true
          }
        } else {
          _feedback.value = authorizationReason(authorization)
        }
      } finally {
        _isBusy.value = false
        opMutex.unlock()
      }
    }
  }

  fun clearFeedback() {
    _feedback.value = null
  }

  private fun authorizationReason(result: ActionAuthorizer.AuthorizationResult): String =
    when (result) {
      is ActionAuthorizer.AuthorizationResult.Cancelled -> "Removal cancelled."
      is ActionAuthorizer.AuthorizationResult.Lockout -> result.reason
      is ActionAuthorizer.AuthorizationResult.BiometricNotEnrolled -> result.reason
      is ActionAuthorizer.AuthorizationResult.Unavailable -> result.reason
      is ActionAuthorizer.AuthorizationResult.Denied -> result.reason
      else -> "Authorization required."
    }
}
