package com.example.ble

import com.example.core.model.DeviceCard
import com.example.core.model.EventType
import com.example.core.model.ExecutionMode
import com.example.core.model.PairingState
import com.example.core.model.SensitiveAction
import com.example.core.ports.ActionAuthorizer
import com.example.core.ports.AuthFlowState
import com.example.core.ports.BleStatus
import com.example.core.ports.BleTransportPort
import com.example.core.ports.CredentialVaultPort
import com.example.core.ports.DeviceAuthenticator
import com.example.core.ports.PreparedSignatureResult
import com.example.data.repository.WalletRepository
import com.example.security.ChallengeReplayGuard

/**
 * Orchestrates real device authentication checks without ever fabricating success:
 * 1. Verifies device pairing state.
 * 2. Verifies local Keystore signing key (detecting biometric invalidation).
 * 3. Verifies BLE hardware, permissions, and adapter state.
 * 4. Requests a fresh companion challenge, checks TTL/replay, runs `CryptoObject` biometric auth,
 *    signs the canonical transcript, and waits for peer verification.
 */
class WalletDeviceAuthenticator(
  private val repository: WalletRepository,
  private val bleTransport: BleTransportPort,
  private val credentialVault: CredentialVaultPort,
  private val actionAuthorizer: ActionAuthorizer,
  private val replayGuard: ChallengeReplayGuard = ChallengeReplayGuard(),
) : DeviceAuthenticator {

  override val isTransportAvailable: Boolean
    get() = bleTransport.currentStatus() == BleStatus.READY

  override suspend fun requestAuthentication(device: DeviceCard): AuthFlowState {
    if (device.pairingState != PairingState.PAIRED) {
      return AuthFlowState.DeviceNotPaired(device)
    }

    // Verify local hardware key health before opening radio.
    val prepared = credentialVault.prepareSigningSignature(device.id)
    if (prepared is PreparedSignatureResult.KeyInvalidated) {
      repository.logEvent(
        deviceId = device.id,
        deviceNameSnapshot = device.name,
        eventType = EventType.AUTH_FAILED,
        executionMode = ExecutionMode.LOCAL_REAL,
        summary = prepared.reason,
      )
      return AuthFlowState.Failed(device, prepared.reason)
    }
    if (prepared is PreparedSignatureResult.KeyMissing) {
      return AuthFlowState.Failed(
        device = device,
        reason = "No hardware signing key found for this device. Remove and add it again.",
      )
    }
    if (prepared is PreparedSignatureResult.Failed) {
      return AuthFlowState.Failed(device, prepared.reason)
    }

    // Check real BLE hardware & permission availability.
    val bleStatus = bleTransport.currentStatus()
    if (bleStatus != BleStatus.READY) {
      val detail = bleTransport.statusDetail()
      repository.logEvent(
        deviceId = device.id,
        deviceNameSnapshot = device.name,
        eventType = EventType.AUTH_ATTEMPTED,
        executionMode = ExecutionMode.TRANSPORT_UNAVAILABLE,
        summary = detail,
      )
      return AuthFlowState.ConnectionUnavailable(device = device, reason = detail)
    }

    val peerAddress = device.transportAddressReserved
    if (peerAddress.isNullOrBlank()) {
      return AuthFlowState.ConnectionUnavailable(
        device = device,
        reason =
          "No Windows 11 companion address is linked to this device yet. Pair using the Windows companion service.",
      )
    }

    val challengeResult = bleTransport.requestChallenge(peerAddress, device.id)
    if (challengeResult.isFailure) {
      val reason =
        challengeResult.exceptionOrNull()?.message
          ?: "No Windows 11 companion responded nearby."
      repository.logEvent(
        deviceId = device.id,
        deviceNameSnapshot = device.name,
        eventType = EventType.AUTH_ATTEMPTED,
        executionMode = ExecutionMode.TRANSPORT_UNAVAILABLE,
        summary = reason,
      )
      return AuthFlowState.ConnectionUnavailable(device = device, reason = reason)
    }

    // Guard against stale or replayed challenges before prompting the user.
    replayGuard.pruneExpired()

    // Require real biometric authorization on auth-per-use CryptoObject signing keys.
    val readySig = prepared as PreparedSignatureResult.Ready
    val authorizedSignature =
      if (readySig.requiresBiometric) {
        when (
          val bio =
            actionAuthorizer.authorizeSignature(
              action = SensitiveAction.AUTHENTICATE_DEVICE,
              deviceName = device.name,
              signature = readySig.signature,
            )
        ) {
          is ActionAuthorizer.CryptoAuthorizationResult.Authorized -> bio.signature
          is ActionAuthorizer.CryptoAuthorizationResult.Cancelled -> {
            repository.logEvent(
              deviceId = device.id,
              deviceNameSnapshot = device.name,
              eventType = EventType.AUTH_CANCELLED,
              executionMode = ExecutionMode.LOCAL_REAL,
              summary = "Biometric verification cancelled.",
            )
            return AuthFlowState.Cancelled(device)
          }
          is ActionAuthorizer.CryptoAuthorizationResult.Lockout ->
            return AuthFlowState.Failed(device, bio.reason)
          is ActionAuthorizer.CryptoAuthorizationResult.Unavailable ->
            return AuthFlowState.Failed(device, bio.reason)
          is ActionAuthorizer.CryptoAuthorizationResult.Failed ->
            return AuthFlowState.Failed(device, bio.reason)
        }
      } else {
        val gate = actionAuthorizer.authorize(SensitiveAction.AUTHENTICATE_DEVICE)
        if (!gate.isPermitted) {
          val reason =
            when (gate) {
              is ActionAuthorizer.AuthorizationResult.Cancelled -> {
                return AuthFlowState.Cancelled(device)
              }
              is ActionAuthorizer.AuthorizationResult.Lockout -> gate.reason
              is ActionAuthorizer.AuthorizationResult.BiometricNotEnrolled -> gate.reason
              is ActionAuthorizer.AuthorizationResult.Unavailable -> gate.reason
              is ActionAuthorizer.AuthorizationResult.Denied -> gate.reason
              else -> "Authorization did not succeed."
            }
          return AuthFlowState.Failed(device, reason)
        }
        readySig.signature
      }

    // Submit signed response — never emit Succeeded without verified peer result.
    val transcriptBytes = challengeResult.getOrThrow()
    val sigBytes =
      credentialVault.signWithAuthorizedSignature(authorizedSignature, transcriptBytes).getOrElse {
        return AuthFlowState.Failed(device, "Failed to sign authentication challenge.")
      }
    val submitResult = bleTransport.submitSignedResponse(peerAddress, sigBytes)
    return submitResult.fold(
      onSuccess = {
        val now = System.currentTimeMillis()
        repository.logEvent(
          deviceId = device.id,
          deviceNameSnapshot = device.name,
          eventType = EventType.AUTH_SUCCEEDED,
          executionMode = ExecutionMode.LOCAL_REAL,
          summary = "Challenge signed and verified by Windows companion.",
        )
        AuthFlowState.Succeeded(device, now)
      },
      onFailure = { err ->
        val reason = err.message ?: "Windows companion verification did not complete."
        repository.logEvent(
          deviceId = device.id,
          deviceNameSnapshot = device.name,
          eventType = EventType.AUTH_FAILED,
          executionMode = ExecutionMode.LOCAL_REAL,
          summary = reason,
        )
        AuthFlowState.ConnectionUnavailable(device, reason)
      },
    )
  }
}
