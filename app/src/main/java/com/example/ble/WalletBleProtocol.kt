package com.example.ble

import com.example.security.WalletCryptoEngine
import java.util.UUID

/**
 * Wallet v1 Offline BLE GATT Protocol definition and MTU-safe frame codec.
 *
 * Frame wire layout (works down to 23-byte ATT MTU / 20-byte characteristic write):
 * `[MAGIC:1B=0x57][VER:1B=0x01][TYPE:1B][FLAGS:1B][SEQ:1B][TOTAL:1B][LEN:1B][PAYLOAD:LEN][CRC8:1B]`
 * Overhead = 8 bytes. Minimum usable payload per chunk at MTU 23 = 12 bytes.
 */
object WalletBleProtocol {

  val SERVICE_UUID: UUID = UUID.fromString("8e2f0001-4a7b-4f10-9c31-6d4b7a2c1001")
  val CHAR_TX_UUID: UUID = UUID.fromString("8e2f0002-4a7b-4f10-9c31-6d4b7a2c1001") // Phone -> PC
  val CHAR_RX_UUID: UUID = UUID.fromString("8e2f0003-4a7b-4f10-9c31-6d4b7a2c1001") // PC -> Phone

  const val FRAME_MAGIC: Byte = 0x57 // 'W'
  const val PROTOCOL_VERSION: Byte = 0x01
  const val HEADER_BYTES = 7
  const val CRC_BYTES = 1
  const val OVERHEAD_BYTES = HEADER_BYTES + CRC_BYTES
  const val MIN_ATT_PAYLOAD_BYTES = 20 // 23-byte MTU minus 3-byte ATT header
  const val MAX_TOTAL_FRAMES = 64
  const val MAX_MESSAGE_BYTES = 8_192

  enum class MessageType(val code: Byte) {
    PAIR_HELLO(0x01),
    PAIR_ACK(0x02),
    AUTH_CHALLENGE(0x10),
    AUTH_RESPONSE(0x11),
    AUTH_RESULT(0x12),
    ERROR(0x7E),
    CLOSE(0x7F);

    companion object {
      fun fromCode(code: Byte): MessageType? = entries.firstOrNull { it.code == code }
    }
  }

  data class DecodedMessage(val type: MessageType, val payload: ByteArray) {
    override fun equals(other: Any?): Boolean {
      if (this === other) return true
      if (other !is DecodedMessage) return false
      return type == other.type && payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int = 31 * type.hashCode() + payload.contentHashCode()
  }

  fun encodeFrames(
    type: MessageType,
    payload: ByteArray,
    maxAttPayloadBytes: Int = MIN_ATT_PAYLOAD_BYTES,
  ): List<ByteArray> {
    require(payload.size <= MAX_MESSAGE_BYTES) {
      "Payload exceeds maximum protocol size ($MAX_MESSAGE_BYTES bytes)"
    }
    require(maxAttPayloadBytes >= OVERHEAD_BYTES + 1) {
      "ATT payload size too small for Wallet frame header"
    }
    val chunkCapacity = (maxAttPayloadBytes - OVERHEAD_BYTES).coerceAtMost(255)
    val totalChunks =
      if (payload.isEmpty()) 1 else (payload.size + chunkCapacity - 1) / chunkCapacity
    require(totalChunks <= MAX_TOTAL_FRAMES) { "Message requires too many frames ($totalChunks)" }

    val frames = ArrayList<ByteArray>(totalChunks)
    for (seq in 0 until totalChunks) {
      val start = seq * chunkCapacity
      val end = (start + chunkCapacity).coerceAtMost(payload.size)
      val sliceLen = (end - start).coerceAtLeast(0)
      val frame = ByteArray(HEADER_BYTES + sliceLen + CRC_BYTES)
      frame[0] = FRAME_MAGIC
      frame[1] = PROTOCOL_VERSION
      frame[2] = type.code
      frame[3] = 0x00 // reserved flags
      frame[4] = seq.toByte()
      frame[5] = totalChunks.toByte()
      frame[6] = sliceLen.toByte()
      if (sliceLen > 0) {
        System.arraycopy(payload, start, frame, HEADER_BYTES, sliceLen)
      }
      frame[frame.lastIndex] = crc8(frame, 0, frame.lastIndex)
      frames.add(frame)
    }
    return frames
  }

  /**
   * CRC-8 (polynomial 0x07) for lightweight per-frame corruption detection.
   * Cryptographic integrity is enforced separately by AES-256-GCM + ECDSA P-256.
   */
  fun crc8(data: ByteArray, offset: Int, length: Int): Byte {
    var crc = 0
    for (i in offset until offset + length) {
      crc = crc xor (data[i].toInt() and 0xFF)
      repeat(8) {
        crc = if ((crc and 0x80) != 0) ((crc shl 1) xor 0x07) and 0xFF else (crc shl 1) and 0xFF
      }
    }
    return crc.toByte()
  }

  class FrameAssembler {
    private var expectedType: MessageType? = null
    private var expectedTotal: Int = 0
    private var nextSeq: Int = 0
    private val buffer = ArrayList<Byte>(64)

    sealed interface Result {
      data object Incomplete : Result

      data class Complete(val message: DecodedMessage) : Result

      data class Error(val reason: String) : Result
    }

    fun reset() {
      expectedType = null
      expectedTotal = 0
      nextSeq = 0
      buffer.clear()
    }

    fun accept(frame: ByteArray): Result {
      if (frame.size < OVERHEAD_BYTES) {
        reset()
        return Result.Error("Frame too short.")
      }
      if (frame[0] != FRAME_MAGIC) {
        reset()
        return Result.Error("Invalid frame magic byte.")
      }
      if (frame[1] != PROTOCOL_VERSION) {
        reset()
        return Result.Error("Unsupported protocol version.")
      }
      val type =
        MessageType.fromCode(frame[2])
          ?: run {
            reset()
            return Result.Error("Unknown message type.")
          }
      val seq = frame[4].toInt() and 0xFF
      val total = frame[5].toInt() and 0xFF
      val len = frame[6].toInt() and 0xFF
      if (total == 0 || total > MAX_TOTAL_FRAMES || seq >= total) {
        reset()
        return Result.Error("Frame sequence bounds invalid.")
      }
      if (frame.size != HEADER_BYTES + len + CRC_BYTES) {
        reset()
        return Result.Error("Frame length mismatch.")
      }
      val expectedCrc = crc8(frame, 0, frame.lastIndex)
      if (frame[frame.lastIndex] != expectedCrc) {
        reset()
        return Result.Error("Frame CRC check failed.")
      }

      if (seq == 0) {
        reset()
        expectedType = type
        expectedTotal = total
        nextSeq = 0
      } else if (expectedType != type || expectedTotal != total || seq != nextSeq) {
        reset()
        return Result.Error("Out-of-order or unexpected frame sequence.")
      }

      if (buffer.size + len > MAX_MESSAGE_BYTES) {
        reset()
        return Result.Error("Assembled message exceeded maximum allowed size.")
      }

      for (i in 0 until len) {
        buffer.add(frame[HEADER_BYTES + i])
      }
      nextSeq++

      return if (nextSeq == expectedTotal) {
        val complete = DecodedMessage(type = type, payload = buffer.toByteArray())
        reset()
        Result.Complete(complete)
      } else {
        Result.Incomplete
      }
    }
  }
}
