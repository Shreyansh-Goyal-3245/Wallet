package com.example.ui.screens.security

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.model.PairingState
import com.example.core.ports.ActionAuthorizer
import com.example.core.ports.BiometricStatus
import com.example.core.ports.BleStatus
import com.example.core.ports.BleTransportPort
import com.example.core.ports.CredentialVaultPort
import com.example.core.ports.DeviceAuthenticator
import com.example.core.ports.UnavailableBleTransportPort
import com.example.core.ports.VaultSecurityLevel
import com.example.data.repository.WalletRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class SecuritySummaryState(
  val totalDevices: Int = 0,
  val unpairedDevices: Int = 0,
  val pairedDevices: Int = 0,
  val provisionedKeys: Int = 0,
  val biometricStatus: BiometricStatus = BiometricStatus.UNAVAILABLE,
  val bleStatus: BleStatus = BleStatus.UNAVAILABLE,
  val vaultLevel: VaultSecurityLevel = VaultSecurityLevel.UNAVAILABLE,
  val isBiometricActive: Boolean = false,
  val isTransportAvailable: Boolean = false,
  val isHardwareVaultActive: Boolean = false,
)

class SecurityViewModel(
  repository: WalletRepository,
  actionAuthorizer: ActionAuthorizer,
  deviceAuthenticator: DeviceAuthenticator,
  credentialVaultPort: CredentialVaultPort,
  bleTransportPort: BleTransportPort = UnavailableBleTransportPort(),
) : ViewModel() {
  val uiState: StateFlow<SecuritySummaryState> =
    repository.devicesFlow
      .map { list ->
        val bioStatus = actionAuthorizer.currentStatus()
        val vaultLevel = credentialVaultPort.vaultSecurityLevel
        val bleStatus = bleTransportPort.currentStatus()
        SecuritySummaryState(
          totalDevices = list.size,
          unpairedDevices = list.count { it.pairingState == PairingState.UNPAIRED },
          pairedDevices = list.count { it.pairingState == PairingState.PAIRED },
          provisionedKeys = credentialVaultPort.listProvisionedDeviceIds().size,
          biometricStatus = bioStatus,
          bleStatus = bleStatus,
          vaultLevel = vaultLevel,
          isBiometricActive = bioStatus == BiometricStatus.READY,
          isTransportAvailable = deviceAuthenticator.isTransportAvailable,
          isHardwareVaultActive = credentialVaultPort.isHardwareVaultActive,
        )
      }
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue =
          SecuritySummaryState(
            bleStatus = bleTransportPort.currentStatus(),
            vaultLevel = credentialVaultPort.vaultSecurityLevel,
            isBiometricActive = actionAuthorizer.isBiometricActive,
            isTransportAvailable = deviceAuthenticator.isTransportAvailable,
            isHardwareVaultActive = credentialVaultPort.isHardwareVaultActive,
          ),
      )
}
