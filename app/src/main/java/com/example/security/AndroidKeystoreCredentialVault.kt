package com.example.security

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import com.example.core.model.WalletLogger
import com.example.core.ports.CredentialVaultPort
import com.example.core.ports.DevicePublicKeyInfo
import com.example.core.ports.KeyProvisionResult
import com.example.core.ports.PreparedSignatureResult
import com.example.core.ports.VaultSecurityLevel
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec

/**
 * Hardware-backed Android Keystore vault storing one non-exportable ECDSA P-256 key pair
 * per saved device.
 *
 * - Prefers StrongBox when available on API 28+.
 * - Gracefully falls back to ARM TrustZone TEE (e.g., Redmi Note 13 Pro+ / Dimensity 7200-Ultra).
 * - Reports honest security level via [KeyInfo] — never pretends TEE/Software is StrongBox.
 * - Supports auth-per-use `BIOMETRIC_STRONG` binding and invalidation detection.
 */
class AndroidKeystoreCredentialVault(context: Context) : CredentialVaultPort {
  private val appContext = context.applicationContext

  private fun openKeyStore(): KeyStore =
    KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

  private fun hasStrongBoxFeature(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
      appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)

  override val isHardwareVaultActive: Boolean
    get() =
      vaultSecurityLevel == VaultSecurityLevel.STRONGBOX ||
        vaultSecurityLevel == VaultSecurityLevel.HARDWARE_TEE

  override val vaultSecurityLevel: VaultSecurityLevel
    get() =
      runCatching {
          val ks = openKeyStore()
          val existingAlias = ks.aliases().toList().firstOrNull { it.startsWith(ALIAS_PREFIX) }
          if (existingAlias != null) {
            val privateKey = ks.getKey(existingAlias, null) as? PrivateKey
            if (privateKey != null) return@runCatching readKeySecurityLevel(privateKey)
          }
          // Never assume StrongBox or TEE before verifying an actual key via KeyInfo.
          VaultSecurityLevel.UNVERIFIED
        }
        .getOrDefault(VaultSecurityLevel.UNAVAILABLE)

  override fun ensureDeviceKey(
    deviceId: String,
    requireStrongBiometric: Boolean,
  ): KeyProvisionResult {
    if (deviceId.isBlank()) {
      return KeyProvisionResult.Failed("Invalid device identifier.")
    }
    return runCatching {
        val alias = aliasFor(deviceId)
        val ks = openKeyStore()
        if (!ks.containsAlias(alias)) {
          generateDeviceKeyPair(alias = alias, requireStrongBiometric = requireStrongBiometric)
        }
        val info =
          getPublicKeyInfo(deviceId)
            ?: return KeyProvisionResult.Failed("Failed to read generated device public key.")
        KeyProvisionResult.Provisioned(info)
      }
      .getOrElse { error ->
        WalletLogger.warn("KeystoreVault", "Key provisioning failed: ${error.javaClass.simpleName}")
        KeyProvisionResult.Failed("Could not create hardware-backed key on this device.")
      }
  }

  override fun rotateDeviceKey(
    deviceId: String,
    requireStrongBiometric: Boolean,
  ): KeyProvisionResult {
    deleteDeviceKey(deviceId)
    return ensureDeviceKey(deviceId = deviceId, requireStrongBiometric = requireStrongBiometric)
  }

  override fun getPublicKeyInfo(deviceId: String): DevicePublicKeyInfo? =
    runCatching {
        val alias = aliasFor(deviceId)
        val ks = openKeyStore()
        if (!ks.containsAlias(alias)) return null
        val cert = ks.getCertificate(alias) ?: return null
        val privateKey = ks.getKey(alias, null) as? PrivateKey ?: return null
        val spkiDer = cert.publicKey.encoded
        val keyInfo = readKeyInfo(privateKey)
        DevicePublicKeyInfo(
          deviceId = deviceId,
          alias = alias,
          algorithm = "ECDSA P-256",
          spkiDerBase64 = WalletCryptoEngine.base64UrlEncode(spkiDer),
          sha256FingerprintHex = WalletCryptoEngine.formatFingerprintHex(spkiDer),
          shortVerificationCode = WalletCryptoEngine.formatShortVerificationCode(spkiDer),
          securityLevel = keyInfo.toVaultSecurityLevel(),
          requiresStrongBiometric = keyInfo?.isUserAuthenticationRequired ?: false,
        )
      }
      .getOrNull()

  override fun deleteDeviceKey(deviceId: String): Boolean =
    runCatching {
        val alias = aliasFor(deviceId)
        val ks = openKeyStore()
        if (!ks.containsAlias(alias)) return false
        ks.deleteEntry(alias)
        true
      }
      .getOrDefault(false)

  override fun deleteAllDeviceKeys(): Int =
    runCatching {
        val ks = openKeyStore()
        val aliases = ks.aliases().toList().filter { it.startsWith(ALIAS_PREFIX) }
        aliases.forEach { ks.deleteEntry(it) }
        aliases.size
      }
      .getOrDefault(0)

  override fun listProvisionedDeviceIds(): Set<String> =
    runCatching {
        val ks = openKeyStore()
        ks
          .aliases()
          .toList()
          .filter { it.startsWith(ALIAS_PREFIX) }
          .map { it.removePrefix(ALIAS_PREFIX) }
          .toSet()
      }
      .getOrDefault(emptySet())

  override fun prepareSigningSignature(deviceId: String): PreparedSignatureResult =
    runCatching {
        val alias = aliasFor(deviceId)
        val ks = openKeyStore()
        if (!ks.containsAlias(alias)) return PreparedSignatureResult.KeyMissing
        val privateKey =
          ks.getKey(alias, null) as? PrivateKey ?: return PreparedSignatureResult.KeyMissing
        val requiresBio = readKeyInfo(privateKey)?.isUserAuthenticationRequired ?: false
        val signature = Signature.getInstance("SHA256withECDSA")
        signature.initSign(privateKey)
        PreparedSignatureResult.Ready(signature = signature, requiresBiometric = requiresBio)
      }
      .getOrElse { error ->
        when (error) {
          is KeyPermanentlyInvalidatedException ->
            PreparedSignatureResult.KeyInvalidated(
              "Device key was invalidated after a biometric change. Re-enroll this device key."
            )
          else ->
            PreparedSignatureResult.Failed(
              "Unable to initialize signing key (${error.javaClass.simpleName})."
            )
        }
      }

  override fun signWithAuthorizedSignature(
    signature: Signature,
    transcript: ByteArray,
  ): Result<ByteArray> =
    runCatching {
      signature.update(transcript)
      signature.sign()
    }

  private fun generateDeviceKeyPair(alias: String, requireStrongBiometric: Boolean) {
    val preferStrongBox = hasStrongBoxFeature()
    if (preferStrongBox) {
      try {
        generateWithSpec(
          alias = alias,
          useStrongBox = true,
          requireStrongBiometric = requireStrongBiometric,
        )
        return
      } catch (_: StrongBoxUnavailableException) {
        WalletLogger.warn("KeystoreVault", "StrongBox unavailable; falling back to TEE keystore.")
      } catch (_: Exception) {
        WalletLogger.warn("KeystoreVault", "StrongBox keygen failed; falling back to TEE keystore.")
      }
    }
    generateWithSpec(
      alias = alias,
      useStrongBox = false,
      requireStrongBiometric = requireStrongBiometric,
    )
  }

  private fun generateWithSpec(
    alias: String,
    useStrongBox: Boolean,
    requireStrongBiometric: Boolean,
  ) {
    val builder =
      KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
        .setDigests(KeyProperties.DIGEST_SHA256)

    if (requireStrongBiometric) {
      builder.setUserAuthenticationRequired(true)
      builder.setInvalidatedByBiometricEnrollment(true)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
      } else {
        @Suppress("DEPRECATION")
        builder.setUserAuthenticationValidityDurationSeconds(-1)
      }
    }

    if (useStrongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      builder.setIsStrongBoxBacked(true)
    }

    val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE)
    generator.initialize(builder.build())
    generator.generateKeyPair()
  }

  private fun readKeyInfo(privateKey: PrivateKey): KeyInfo? =
    runCatching {
        val factory = KeyFactory.getInstance(privateKey.algorithm, ANDROID_KEYSTORE)
        factory.getKeySpec(privateKey, KeyInfo::class.java)
      }
      .getOrNull()

  private fun readKeySecurityLevel(privateKey: PrivateKey): VaultSecurityLevel =
    readKeyInfo(privateKey).toVaultSecurityLevel()

  private fun KeyInfo?.toVaultSecurityLevel(): VaultSecurityLevel {
    if (this == null) return VaultSecurityLevel.UNAVAILABLE
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      when (securityLevel) {
        KeyProperties.SECURITY_LEVEL_STRONGBOX -> VaultSecurityLevel.STRONGBOX
        KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> VaultSecurityLevel.HARDWARE_TEE
        KeyProperties.SECURITY_LEVEL_SOFTWARE -> VaultSecurityLevel.SOFTWARE
        else -> VaultSecurityLevel.UNAVAILABLE
      }
    } else {
      @Suppress("DEPRECATION")
      if (isInsideSecureHardware) VaultSecurityLevel.HARDWARE_TEE else VaultSecurityLevel.SOFTWARE
    }
  }

  companion object {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val ALIAS_PREFIX = "wallet_dev_"

    fun aliasFor(deviceId: String): String {
      val safeId = deviceId.replace(Regex("[^A-Za-z0-9_\\-]"), "_")
      return "$ALIAS_PREFIX$safeId"
    }
  }
}
