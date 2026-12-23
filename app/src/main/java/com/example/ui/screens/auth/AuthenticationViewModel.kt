package com.example.ui.screens.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.model.DeviceCard
import com.example.core.ports.ActionAuthorizer
import com.example.core.ports.AuthFlowState
import com.example.core.ports.DeviceAuthenticator
import com.example.data.repository.WalletRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class AuthenticationViewModel(
  private val initialDeviceId: String?,
  private val repository: WalletRepository,
  private val deviceAuthenticator: DeviceAuthenticator,
  private val actionAuthorizer: ActionAuthorizer,
) : ViewModel() {

  private val _availableDevices = MutableStateFlow<List<DeviceCard>>(emptyList())
  val availableDevices: StateFlow<List<DeviceCard>> = _availableDevices.asStateFlow()

  private val _flowState = MutableStateFlow<AuthFlowState>(AuthFlowState.SelectDevice)
  val flowState: StateFlow<AuthFlowState> = _flowState.asStateFlow()

  val isBiometricActive: Boolean
    get() = actionAuthorizer.isBiometricActive

  init {
    viewModelScope.launch {
      repository.devicesFlow.collect { devices ->
        _availableDevices.value = devices
        if (!initialDeviceId.isNullOrBlank() && _flowState.value is AuthFlowState.SelectDevice) {
          val target = devices.find { it.id == initialDeviceId }
          if (target != null) {
            beginForDevice(target)
          }
        }
      }
    }
  }

  fun selectDevice(device: DeviceCard) {
    viewModelScope.launch { beginForDevice(device) }
  }

  fun retryCurrent() {
    val device = currentDevice() ?: return
    viewModelScope.launch { beginForDevice(device) }
  }

  fun cancelCurrent() {
    val device = currentDevice()
    _flowState.value =
      if (device != null) AuthFlowState.Cancelled(device) else AuthFlowState.SelectDevice
  }

  fun backToDeviceSelection() {
    _flowState.value = AuthFlowState.SelectDevice
  }

  private suspend fun beginForDevice(device: DeviceCard) {
    _flowState.value = AuthFlowState.Initiating(device)
    // Honest Stage 2 check: returns DeviceNotPaired or ConnectionUnavailable.
    // Never fakes authentication success or logs false auth history.
    val result = deviceAuthenticator.requestAuthentication(device)
    _flowState.value = result
  }

  private fun currentDevice(): DeviceCard? =
    when (val state = _flowState.value) {
      AuthFlowState.SelectDevice -> null
      is AuthFlowState.Initiating -> state.device
      is AuthFlowState.WaitingForRequest -> state.device
      is AuthFlowState.PhoneAuthorization -> state.device
      is AuthFlowState.BiometricRequired -> state.device
      is AuthFlowState.Succeeded -> state.device
      is AuthFlowState.Failed -> state.device
      is AuthFlowState.Cancelled -> state.device
      is AuthFlowState.ConnectionUnavailable -> state.device
      is AuthFlowState.DeviceNotPaired -> state.device
    }
}
