package com.example.security

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure JVM/Android cryptographic primitives for Wallet v1 offline authentication.
 *
 * Uses standard platform algorithms exclusively:
 * - ECDSA P-256 (`SHA256withECDSA`) for authenticator signatures
 * - ECDH P-256 + HKDF-SHA256 (RFC 5869) + AES-256-GCM for session transport encryption
 * - SHA-256 for public key fingerprints & short verification codes
 * - CSPRNG (`SecureRandom`) for 32-byte challenges, session IDs, and 12-byte GCM IVs
 */
object WalletCryptoEngine {

  const val PROTOCOL_DOMAIN_AUTH = "WALLET-V1-AUTH"
  const val PROTOCOL_DOMAIN_PAIR = "WALLET-V1-PAIR"
  const val HKDF_INFO_SESSION_C2P = "WALLET-V1-C2P-AES256GCM"
  const val HKDF_INFO_SESSION_P2C = "WALLET-V1-P2C-AES256GCM"

  const val MIN_CHALLENGE_BYTES = 32
  const val DEFAULT_CHALLENGE_TTL_MS = 30_000L
  const val MAX_CLOCK_SKEW_MS = 5_000L
  const val GCM_IV_BYTES = 12
  const val GCM_TAG_BITS = 128

  private val secureRandom = SecureRandom()

  fun randomBytes(length: Int): ByteArray {
    require(length > 0) { "Length must be positive" }
    return ByteArray(length).also(secureRandom::nextBytes)
  }

  fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

  fun formatFingerprintHex(spkiDer: ByteArray): String {
    val digest = sha256(spkiDer)
    return digest.joinToString(":") { byte -> "%02X".format(byte) }
  }

  /**
   * Compact 8-hex-character verification code (`XXXX-XXXX`) derived from SHA-256(SPKI)
   * for visual comparison between Android Wallet and the Windows 11 companion.
   */
  fun formatShortVerificationCode(spkiDer: ByteArray): String {
    val digest = sha256(spkiDer)
    val hex = digest.take(4).joinToString("") { byte -> "%02X".format(byte) }
    return "${hex.substring(0, 4)}-${hex.substring(4, 8)}"
  }

  fun base64UrlEncode(bytes: ByteArray): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

  fun base64UrlDecode(encoded: String): ByteArray = Base64.getUrlDecoder().decode(encoded)

  fun generateEphemeralEcKeyPair(): KeyPair {
    val generator = KeyPairGenerator.getInstance("EC")
    generator.initialize(ECGenParameterSpec("secp256r1"), secureRandom)
    return generator.generateKeyPair()
  }

  fun decodeEcPublicKey(spkiDer: ByteArray): PublicKey {
    val factory = KeyFactory.getInstance("EC")
    return factory.generatePublic(X509EncodedKeySpec(spkiDer))
  }

  /**
   * Builds a deterministic, domain-separated, length-prefixed transcript so signatures
   * cannot be replayed across pairing, unlock, devices, or origins.
   */
  fun buildCanonicalTranscript(
    domain: String,
    deviceId: String,
    keyId: String,
    sessionId: ByteArray,
    challenge: ByteArray,
    issuedAtMs: Long,
    expiresAtMs: Long,
    rpOrigin: String,
  ): ByteArray {
    require(domain == PROTOCOL_DOMAIN_AUTH || domain == PROTOCOL_DOMAIN_PAIR) {
      "Unsupported transcript domain"
    }
    require(challenge.size >= MIN_CHALLENGE_BYTES) {
      "Challenge must be at least $MIN_CHALLENGE_BYTES bytes"
    }
    require(expiresAtMs > issuedAtMs) { "Challenge expiration must exceed issue timestamp" }

    val out = ByteArrayOutputStream(256)
    writeLengthPrefixedUtf8(out, domain)
    writeLengthPrefixedUtf8(out, deviceId)
    writeLengthPrefixedUtf8(out, keyId)
    writeLengthPrefixedBytes(out, sessionId)
    writeLengthPrefixedBytes(out, challenge)
    writeLongBE(out, issuedAtMs)
    writeLongBE(out, expiresAtMs)
    writeLengthPrefixedUtf8(out, rpOrigin)
    return out.toByteArray()
  }

  fun verifyEcdsaP256(
    spkiDer: ByteArray,
    transcript: ByteArray,
    signatureDer: ByteArray,
  ): Boolean =
    runCatching {
        val publicKey = decodeEcPublicKey(spkiDer)
        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(publicKey)
        verifier.update(transcript)
        verifier.verify(signatureDer)
      }
      .getOrDefault(false)

  /**
   * RFC 5869 HKDF-SHA256 key derivation.
   */
  fun hkdfSha256(
    ikm: ByteArray,
    salt: ByteArray,
    info: ByteArray,
    outputLength: Int = 32,
  ): ByteArray {
    require(outputLength in 1..(255 * 32)) { "Invalid HKDF output length" }
    val effectiveSalt = if (salt.isEmpty()) ByteArray(32) else salt
    val prk = hmacSha256(effectiveSalt, ikm)
    val okm = ByteArrayOutputStream(outputLength)
    var previous = ByteArray(0)
    var counter = 1
    while (okm.size() < outputLength) {
      val mac = Mac.getInstance("HmacSHA256")
      mac.init(SecretKeySpec(prk, "HmacSHA256"))
      mac.update(previous)
      mac.update(info)
      mac.update(counter.toByte())
      previous = mac.doFinal()
      okm.write(previous)
      counter++
    }
    return okm.toByteArray().copyOf(outputLength)
  }

  fun ecdhSharedSecret(privateKey: PrivateKey, peerPublicKey: PublicKey): ByteArray {
    val agreement = KeyAgreement.getInstance("ECDH")
    agreement.init(privateKey)
    agreement.doPhase(peerPublicKey, true)
    return agreement.generateSecret()
  }

  fun deriveSessionCipherPair(
    localPrivateKey: PrivateKey,
    peerPublicKey: PublicKey,
    sessionSalt: ByteArray,
  ): Pair<SessionCipher, SessionCipher> {
    val shared = ecdhSharedSecret(localPrivateKey, peerPublicKey)
    try {
      val phoneToPcKey =
        hkdfSha256(
          ikm = shared,
          salt = sessionSalt,
          info = HKDF_INFO_SESSION_P2C.toByteArray(StandardCharsets.UTF_8),
          outputLength = 32,
        )
      val pcToPhoneKey =
        hkdfSha256(
          ikm = shared,
          salt = sessionSalt,
          info = HKDF_INFO_SESSION_C2P.toByteArray(StandardCharsets.UTF_8),
          outputLength = 32,
        )
      return SessionCipher(phoneToPcKey) to SessionCipher(pcToPhoneKey)
    } finally {
      shared.fill(0)
    }
  }

  private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(key, "HmacSHA256"))
    return mac.doFinal(data)
  }

  private fun writeLengthPrefixedUtf8(out: ByteArrayOutputStream, value: String) {
    writeLengthPrefixedBytes(out, value.toByteArray(StandardCharsets.UTF_8))
  }

  private fun writeLengthPrefixedBytes(out: ByteArrayOutputStream, bytes: ByteArray) {
    val lenBuf = ByteBuffer.allocate(4).putInt(bytes.size).array()
    out.write(lenBuf)
    out.write(bytes)
  }

  private fun writeLongBE(out: ByteArrayOutputStream, value: Long) {
    out.write(ByteBuffer.allocate(8).putLong(value).array())
  }
}

/**
 * Authenticated AES-256-GCM session channel cipher.
 * Output wire format: `[12-byte IV][ciphertext + 16-byte GCM tag]`.
 */
class SessionCipher(rawKeyBytes: ByteArray) {
  private val keySpec: SecretKeySpec

  init {
    require(rawKeyBytes.size == 32) { "AES-256-GCM requires a 32-byte key" }
    keySpec = SecretKeySpec(rawKeyBytes.copyOf(), "AES")
  }

  fun encrypt(plaintext: ByteArray, aad: ByteArray = ByteArray(0)): ByteArray {
    val iv = WalletCryptoEngine.randomBytes(WalletCryptoEngine.GCM_IV_BYTES)
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(WalletCryptoEngine.GCM_TAG_BITS, iv))
    if (aad.isNotEmpty()) cipher.updateAAD(aad)
    val ciphertext = cipher.doFinal(plaintext)
    return ByteArray(iv.size + ciphertext.size).apply {
      System.arraycopy(iv, 0, this, 0, iv.size)
      System.arraycopy(ciphertext, 0, this, iv.size, ciphertext.size)
    }
  }

  fun decrypt(ivAndCiphertext: ByteArray, aad: ByteArray = ByteArray(0)): Result<ByteArray> =
    runCatching {
      require(ivAndCiphertext.size > WalletCryptoEngine.GCM_IV_BYTES + 16) {
        "Ciphertext too short for AES-GCM"
      }
      val iv = ivAndCiphertext.copyOfRange(0, WalletCryptoEngine.GCM_IV_BYTES)
      val ciphertext =
        ivAndCiphertext.copyOfRange(WalletCryptoEngine.GCM_IV_BYTES, ivAndCiphertext.size)
      val cipher = Cipher.getInstance("AES/GCM/NoPadding")
      cipher.init(
        Cipher.DECRYPT_MODE,
        keySpec,
        GCMParameterSpec(WalletCryptoEngine.GCM_TAG_BITS, iv),
      )
      if (aad.isNotEmpty()) cipher.updateAAD(aad)
      cipher.doFinal(ciphertext)
    }
}

/**
 * Freshness & replay-protection store validating incoming authentication challenges.
 */
data class AuthChallenge(
  val deviceId: String,
  val sessionId: ByteArray,
  val nonce: ByteArray,
  val issuedAtMs: Long,
  val expiresAtMs: Long,
  val rpOrigin: String,
) {
  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is AuthChallenge) return false
    return deviceId == other.deviceId &&
      sessionId.contentEquals(other.sessionId) &&
      nonce.contentEquals(other.nonce) &&
      issuedAtMs == other.issuedAtMs &&
      expiresAtMs == other.expiresAtMs &&
      rpOrigin == other.rpOrigin
  }

  override fun hashCode(): Int {
    var result = deviceId.hashCode()
    result = 31 * result + sessionId.contentHashCode()
    result = 31 * result + nonce.contentHashCode()
    result = 31 * result + issuedAtMs.hashCode()
    result = 31 * result + expiresAtMs.hashCode()
    result = 31 * result + rpOrigin.hashCode()
    return result
  }
}

class ChallengeReplayGuard(
  private val maxEntries: Int = 256,
  private val maxTtlMs: Long = 120_000L,
  private val clockSkewMs: Long = WalletCryptoEngine.MAX_CLOCK_SKEW_MS,
) {
  private val consumedNonces = ConcurrentHashMap<String, Long>()

  sealed interface ValidationResult {
    data object Valid : ValidationResult

    data class Rejected(val reason: String) : ValidationResult
  }

  @Synchronized
  fun validateAndConsume(challenge: AuthChallenge, nowMs: Long = System.currentTimeMillis()): ValidationResult {
    pruneExpired(nowMs)

    if (challenge.deviceId.isBlank()) {
      return ValidationResult.Rejected("Missing target device identifier.")
    }
    if (challenge.nonce.size < WalletCryptoEngine.MIN_CHALLENGE_BYTES) {
      return ValidationResult.Rejected("Challenge nonce is too short.")
    }
    if (challenge.sessionId.isEmpty()) {
      return ValidationResult.Rejected("Missing session identifier.")
    }
    if (challenge.expiresAtMs <= challenge.issuedAtMs) {
      return ValidationResult.Rejected("Challenge timestamps are invalid.")
    }
    if (challenge.expiresAtMs - challenge.issuedAtMs > maxTtlMs) {
      return ValidationResult.Rejected("Challenge lifetime exceeds security policy.")
    }
    if (challenge.issuedAtMs > nowMs + clockSkewMs) {
      return ValidationResult.Rejected("Challenge timestamp is in the future.")
    }
    if (nowMs > challenge.expiresAtMs + clockSkewMs) {
      return ValidationResult.Rejected("Challenge has expired.")
    }

    val nonceKey = WalletCryptoEngine.base64UrlEncode(WalletCryptoEngine.sha256(challenge.nonce))
    if (consumedNonces.containsKey(nonceKey)) {
      return ValidationResult.Rejected("Challenge replay detected and blocked.")
    }

    if (consumedNonces.size >= maxEntries) {
      val oldest = consumedNonces.entries.minByOrNull { it.value }?.key
      if (oldest != null) consumedNonces.remove(oldest)
    }
    consumedNonces[nonceKey] = challenge.expiresAtMs + clockSkewMs
    return ValidationResult.Valid
  }

  fun pruneExpired(nowMs: Long = System.currentTimeMillis()) {
    val iterator = consumedNonces.entries.iterator()
    while (iterator.hasNext()) {
      if (iterator.next().value < nowMs) {
        iterator.remove()
      }
    }
  }
}
