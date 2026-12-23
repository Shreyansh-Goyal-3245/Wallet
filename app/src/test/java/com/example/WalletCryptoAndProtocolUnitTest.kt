package com.example

import com.example.ble.WalletBleProtocol
import com.example.security.AuthChallenge
import com.example.security.ChallengeReplayGuard
import com.example.security.WalletCryptoEngine
import java.nio.charset.StandardCharsets
import java.security.Signature
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WalletCryptoAndProtocolUnitTest {

  @Test
  fun `canonical transcript signs and verifies with ECDSA P-256 and rejects tampering`() {
    val pair = WalletCryptoEngine.generateEphemeralEcKeyPair()
    val spki = pair.public.encoded
    val challenge = WalletCryptoEngine.randomBytes(32)
    val sessionId = WalletCryptoEngine.randomBytes(16)
    val transcript =
      WalletCryptoEngine.buildCanonicalTranscript(
        domain = WalletCryptoEngine.PROTOCOL_DOMAIN_AUTH,
        deviceId = "dev-1",
        keyId = "key-1",
        sessionId = sessionId,
        challenge = challenge,
        issuedAtMs = 1_700_000_000_000L,
        expiresAtMs = 1_700_000_030_000L,
        rpOrigin = "windows://local-pc",
      )

    val signer = Signature.getInstance("SHA256withECDSA")
    signer.initSign(pair.private)
    signer.update(transcript)
    val signature = signer.sign()

    assertTrue(WalletCryptoEngine.verifyEcdsaP256(spki, transcript, signature))

    // Mutating domain (e.g., replay PAIR transcript as AUTH) must fail verification
    val wrongDomain =
      WalletCryptoEngine.buildCanonicalTranscript(
        domain = WalletCryptoEngine.PROTOCOL_DOMAIN_PAIR,
        deviceId = "dev-1",
        keyId = "key-1",
        sessionId = sessionId,
        challenge = challenge,
        issuedAtMs = 1_700_000_000_000L,
        expiresAtMs = 1_700_000_030_000L,
        rpOrigin = "windows://local-pc",
      )
    assertFalse(WalletCryptoEngine.verifyEcdsaP256(spki, wrongDomain, signature))
  }

  @Test
  fun `ECDH HKDF AES-256-GCM session channel encrypts decrypts and blocks tampering or wrong AAD`() {
    val phone = WalletCryptoEngine.generateEphemeralEcKeyPair()
    val pc = WalletCryptoEngine.generateEphemeralEcKeyPair()
    val salt = WalletCryptoEngine.randomBytes(32)

    val (phoneSend, phoneRecv) =
      WalletCryptoEngine.deriveSessionCipherPair(phone.private, pc.public, salt)
    val (pcRecv, pcSend) =
      WalletCryptoEngine.deriveSessionCipherPair(pc.private, phone.public, salt)

    val msg = "WALLET-V1-UNLOCK-PAYLOAD".toByteArray(StandardCharsets.UTF_8)
    val aad = "session-42".toByteArray(StandardCharsets.UTF_8)

    val encrypted = phoneSend.encrypt(msg, aad)
    // Wait: deriveSessionCipherPair returns (P2C, C2P), so PC decrypts phoneSend using its P2C cipher (pcSend? No: verify symmetric!)
    // Since ECDH is symmetric, phone.first (P2C) == pc.first (P2C) and phone.second (C2P) == pc.second (C2P).
    val decryptedByPc = pcRecv.decrypt(encrypted, aad)
    assertTrue(decryptedByPc.isSuccess)
    assertArrayEquals(msg, decryptedByPc.getOrThrow())

    // Wrong AAD fails authentication tag
    assertTrue(pcRecv.decrypt(encrypted, "wrong-session".toByteArray()).isFailure)

    // Single-bit ciphertext tamper fails authentication tag
    val tampered = encrypted.copyOf()
    tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0x01).toByte()
    assertTrue(pcRecv.decrypt(tampered, aad).isFailure)

    // Reverse direction (PC -> Phone) uses C2P channel key
    val reply = pcSend.encrypt("OK".toByteArray(), aad)
    assertArrayEquals("OK".toByteArray(), phoneRecv.decrypt(reply, aad).getOrThrow())
  }

  @Test
  fun `replay guard accepts fresh challenge once and blocks replay expiration and future skew`() {
    val guard = ChallengeReplayGuard()
    val now = 1_700_000_000_000L
    val fresh =
      AuthChallenge(
        deviceId = "pc-1",
        sessionId = WalletCryptoEngine.randomBytes(16),
        nonce = WalletCryptoEngine.randomBytes(32),
        issuedAtMs = now,
        expiresAtMs = now + 30_000L,
        rpOrigin = "windows://pc-1",
      )

    assertEquals(ChallengeReplayGuard.ValidationResult.Valid, guard.validateAndConsume(fresh, now))
    assertTrue(
      guard.validateAndConsume(fresh, now + 1_000L) is ChallengeReplayGuard.ValidationResult.Rejected
    )

    val expired = fresh.copy(nonce = WalletCryptoEngine.randomBytes(32), expiresAtMs = now - 10_000L, issuedAtMs = now - 40_000L)
    assertTrue(guard.validateAndConsume(expired, now) is ChallengeReplayGuard.ValidationResult.Rejected)

    val future = fresh.copy(nonce = WalletCryptoEngine.randomBytes(32), issuedAtMs = now + 20_000L, expiresAtMs = now + 50_000L)
    assertTrue(guard.validateAndConsume(future, now) is ChallengeReplayGuard.ValidationResult.Rejected)

    val shortNonce = fresh.copy(nonce = ByteArray(16))
    assertTrue(guard.validateAndConsume(shortNonce, now) is ChallengeReplayGuard.ValidationResult.Rejected)
  }

  @Test
  fun `BLE frame codec splits and reassembles at minimum 20-byte ATT payload and detects CRC errors`() {
    val payload = ByteArray(145) { (it * 7).toByte() }
    val frames =
      WalletBleProtocol.encodeFrames(
        type = WalletBleProtocol.MessageType.AUTH_RESPONSE,
        payload = payload,
        maxAttPayloadBytes = WalletBleProtocol.MIN_ATT_PAYLOAD_BYTES,
      )
    assertTrue(frames.size > 10)
    assertTrue(frames.all { it.size <= WalletBleProtocol.MIN_ATT_PAYLOAD_BYTES })

    val assembler = WalletBleProtocol.FrameAssembler()
    var completed: WalletBleProtocol.DecodedMessage? = null
    frames.forEachIndexed { idx, frame ->
      val result = assembler.accept(frame)
      if (idx < frames.lastIndex) {
        assertTrue(result is WalletBleProtocol.FrameAssembler.Result.Incomplete)
      } else {
        completed = (result as WalletBleProtocol.FrameAssembler.Result.Complete).message
      }
    }
    assertEquals(WalletBleProtocol.MessageType.AUTH_RESPONSE, completed?.type)
    assertArrayEquals(payload, completed?.payload)

    // Corrupt a payload byte — CRC-8 must catch it immediately
    val badFrame = frames.first().copyOf()
    badFrame[WalletBleProtocol.HEADER_BYTES] = (badFrame[WalletBleProtocol.HEADER_BYTES].toInt() xor 0xFF).toByte()
    assertTrue(assembler.accept(badFrame) is WalletBleProtocol.FrameAssembler.Result.Error)
  }
}
