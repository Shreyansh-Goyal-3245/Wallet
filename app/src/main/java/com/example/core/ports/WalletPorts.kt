package com.example.core.ports

import com.example.core.model.DeviceCard
import com.example.core.model.DeviceCategory
import com.example.core.model.PairingState
import com.example.core.model.SecurityState
import com.example.core.model.SensitiveAction
import java.security.Signature

/**
 * Honest capability snapshot reported by the device's biometric subsystem.
 */
enum class BiometricStatus(val displayLabel: String) {
  READY("Active"),
  DISABLED_BY_USER("Off"),
  NOT_ENROLLED("Not enrolled"),
  UNAVAILABLE("Unavailable"),
}

/**
 * Action-based user authorization boundary.
 *
 * Strictly separate from app launch (Wallet never locks on open) and cryptographic signing
 * ([CredentialVaultPort]).
 */
interface ActionAuthorizer {
  sealed interface AuthorizationResult {
    data class Authorized(val method: String = "BIOMETRIC_STRONG") : AuthorizationResult

    data class PermittedPassThrough(val mode: String = "DISABLED_BY_SETTING") :
      AuthorizationResult

    data class Denied(val reason: String) : AuthorizationResult

    data class Lockout(val permanent: Boolean, val reason: String) : AuthorizationResult

    data class BiometricNotEnrolled(val reason: String) : AuthorizationResult

    data class Unavailable(val reason: String) : AuthorizationResult

    data object Cancelled : AuthorizationResult

    val isPermitted: Boolean
      get() = this is Authorized || this is PermittedPassThrough
  }

  sealed interface CryptoAuthorizationResult {
    data class Authorized(val signature: Signature) : CryptoAuthorizationResult

    data class Cancelled(val reason: String = "Cancelled by user.") : CryptoAuthorizationResult

    data class Lockout(val permanent: Boolean, val reason: String) : CryptoAuthorizationResult

    data class Unavailable(val reason: String) : CryptoAuthorizationResult

    data class Failed(val reason: String) : CryptoAuthorizationResult
  }

  suspend fun authorize(action: SensitiveAction): AuthorizationResult

  suspend fun authorizeSignature(
    action: SensitiveAction,
    deviceName: String,
    signature: Signature,
  ): CryptoAuthorizationResult =
    CryptoAuthorizationResult.Unavailable("Biometric signing is unavailable in this environment.")

  suspend fun currentStatus(): BiometricStatus =
    if (isBiometricActive) BiometricStatus.READY else BiometricStatus.UNAVAILABLE

  val isBiometricActive: Boolean
}

class NoOpActionAuthorizer : ActionAuthorizer {
  override val isBiometricActive: Boolean = false

  override suspend fun authorize(action: SensitiveAction): ActionAuthorizer.AuthorizationResult =
    ActionAuthorizer.AuthorizationResult.PermittedPassThrough()

  override suspend fun currentStatus(): BiometricStatus = BiometricStatus.UNAVAILABLE
}

/**
 * Pairing mode options for the Windows-only Bluetooth Classic HID pairing flow.
 */
enum class PairingMode {
  EXISTING_DEVICE,
  NEW_DEVICE,
}

sealed interface PairingTransportResult {
  data class Unavailable(val mode: PairingMode, val reason: String) : PairingTransportResult

  data class WaitingForPeer(val mode: PairingMode, val targetName: String) : PairingTransportResult

  data class Paired(
    val mode: PairingMode,
    val targetName: String,
    val category: DeviceCategory,
    val transportAddress: String,
    val peerFingerprintHex: String? = null,
  ) : PairingTransportResult

  data class Failed(val mode: PairingMode, val reason: String) : PairingTransportResult

  data object Cancelled : PairingTransportResult
}

interface PairingTransport {
  val isAvailable: Boolean
  val unavailableReason: String

  suspend fun startPairing(
    mode: PairingMode,
    targetName: String,
    category: DeviceCategory,
  ): PairingTransportResult
}

class UnavailablePairingTransport : PairingTransport {
  override val isAvailable: Boolean = false
  override val unavailableReason: String =
    "Device pairing transport is not available in this environment."

  override suspend fun startPairing(
    mode: PairingMode,
    targetName: String,
    category: DeviceCategory,
  ): PairingTransportResult =
    PairingTransportResult.Unavailable(mode = mode, reason = unavailableReason)
}

/**
 * Honest runtime status of the Android BLE hardware/permissions subsystem.
 */
enum class BleStatus(val displayLabel: String) {
  READY("Ready"),
  PERMISSION_REQUIRED("Permission needed"),
  BLUETOOTH_OFF("Bluetooth off"),
  UNAVAILABLE("Unavailable"),
}

data class DiscoveredCompanion(
  val name: String,
  val address: String,
  val rssi: Int,
)

/**
 * Contract for real Android BLE GATT local communication.
 */
interface BleTransportPort {
  val isHardwareTransportAvailable: Boolean

  fun currentStatus(): BleStatus

  fun statusDetail(): String

  suspend fun scanForCompanions(timeoutMs: Long = 8_000L): Result<List<DiscoveredCompanion>> =
    Result.failure(IllegalStateException(statusDetail()))

  suspend fun requestChallenge(
    deviceAddress: String,
    deviceId: String,
    timeoutMs: Long = 10_000L,
  ): Result<ByteArray> = Result.failure(IllegalStateException(statusDetail()))

  suspend fun submitSignedResponse(
    deviceAddress: String,
    framedPayload: ByteArray,
    timeoutMs: Long = 10_000L,
  ): Result<ByteArray> = Result.failure(IllegalStateException(statusDetail()))
}

class UnavailableBleTransportPort : BleTransportPort {
  override val isHardwareTransportAvailable: Boolean = false

  override fun currentStatus(): BleStatus = BleStatus.UNAVAILABLE

  override fun statusDetail(): String = "Bluetooth LE hardware is unavailable."
}

/**
 * Honest hardware backing tier reported by Android Keystore / KeyInfo.
 */
enum class VaultSecurityLevel(val displayLabel: String) {
  STRONGBOX("StrongBox backed"),
  HARDWARE_TEE("TEE backed"),
  SOFTWARE("Software keystore"),
  UNVERIFIED("Not yet verified"),
  UNAVAILABLE("Unavailable");

  fun toSecurityState(): SecurityState =
    when (this) {
      STRONGBOX -> SecurityState.STRONGBOX
      HARDWARE_TEE -> SecurityState.HARDWARE_TEE
      SOFTWARE -> SecurityState.SOFTWARE_ONLY
      UNVERIFIED, UNAVAILABLE -> SecurityState.LOCAL_ONLY
    }
}

data class DevicePublicKeyInfo(
  val deviceId: String,
  val alias: String,
  val algorithm: String,
  val spkiDerBase64: String,
  val sha256FingerprintHex: String,
  val shortVerificationCode: String,
  val securityLevel: VaultSecurityLevel,
  val requiresStrongBiometric: Boolean,
)

sealed interface KeyProvisionResult {
  data class Provisioned(val info: DevicePublicKeyInfo) : KeyProvisionResult

  data class Unavailable(val reason: String) : KeyProvisionResult

  data class Failed(val reason: String) : KeyProvisionResult
}

sealed interface PreparedSignatureResult {
  data class Ready(val signature: Signature, val requiresBiometric: Boolean) :
    PreparedSignatureResult

  data object KeyMissing : PreparedSignatureResult

  data class KeyInvalidated(val reason: String) : PreparedSignatureResult

  data class Failed(val reason: String) : PreparedSignatureResult
}

/**
 * Contract for Android Keystore-backed non-exportable ECDSA P-256 device keys.
 */
interface CredentialVaultPort {
  val isHardwareVaultActive: Boolean
  val vaultSecurityLevel: VaultSecurityLevel

  fun ensureDeviceKey(
    deviceId: String,
    requireStrongBiometric: Boolean = false,
  ): KeyProvisionResult = KeyProvisionResult.Unavailable("Keystore vault unavailable.")

  fun getPublicKeyInfo(deviceId: String): DevicePublicKeyInfo? = null

  fun deleteDeviceKey(deviceId: String): Boolean = false

  fun deleteAllDeviceKeys(): Int = 0

  fun rotateDeviceKey(
    deviceId: String,
    requireStrongBiometric: Boolean = false,
  ): KeyProvisionResult = KeyProvisionResult.Unavailable("Keystore vault unavailable.")

  fun prepareSigningSignature(deviceId: String): PreparedSignatureResult =
    PreparedSignatureResult.Failed("Keystore vault unavailable.")

  fun signWithAuthorizedSignature(signature: Signature, transcript: ByteArray): Result<ByteArray> =
    Result.failure(IllegalStateException("Keystore vault unavailable."))

  fun listProvisionedDeviceIds(): Set<String> = emptySet()
}

class UnavailableCredentialVaultPort : CredentialVaultPort {
  override val isHardwareVaultActive: Boolean = false
  override val vaultSecurityLevel: VaultSecurityLevel = VaultSecurityLevel.UNAVAILABLE
}

/**
 * Full real-product authentication UX state machine.
 *
 * [Succeeded] is emitted ONLY after a real peer companion cryptographically verifies
 * a fresh ECDSA signature over a non-expired, single-use challenge.
 */
sealed interface AuthFlowState {
  data object SelectDevice : AuthFlowState

  data class Initiating(val device: DeviceCard) : AuthFlowState

  data class WaitingForRequest(val device: DeviceCard) : AuthFlowState

  data class PhoneAuthorization(
    val device: DeviceCard,
    val biometricPlanned: Boolean = true,
  ) : AuthFlowState

  data class BiometricRequired(val device: DeviceCard) : AuthFlowState

  data class Succeeded(val device: DeviceCard, val timestampMs: Long) : AuthFlowState

  data class Failed(val device: DeviceCard, val reason: String) : AuthFlowState

  data class Cancelled(val device: DeviceCard) : AuthFlowState

  data class ConnectionUnavailable(val device: DeviceCard, val reason: String) : AuthFlowState

  data class DeviceNotPaired(val device: DeviceCard) : AuthFlowState
}

interface DeviceAuthenticator {
  val isTransportAvailable: Boolean

  suspend fun requestAuthentication(device: DeviceCard): AuthFlowState
}

class UnavailableDeviceAuthenticator : DeviceAuthenticator {
  override val isTransportAvailable: Boolean = false

  override suspend fun requestAuthentication(device: DeviceCard): AuthFlowState =
    if (device.pairingState != PairingState.PAIRED) {
      AuthFlowState.DeviceNotPaired(device)
    } else {
      AuthFlowState.ConnectionUnavailable(
        device = device,
        reason = "No live Windows companion transport is available.",
      )
    }
}

