package com.example.hid

/**
 * Pure Kotlin USB HID keyboard descriptor and safe US QWERTY scancode mapper.
 *
 * Strictly for Milestone 1 harmless hardware probe testing:
 * - No Report ID prefix (use reportId = 0 with BluetoothHidDevice.sendReport).
 * - Standard 8-byte input report: [modifier, reserved(0), key0, key1, key2, key3, key4, key5].
 * - Supports 1-byte LED output report so Windows LED queries (Num/Caps/Scroll Lock) stay valid.
 * - Rejects unmappable characters explicitly instead of silently dropping keystrokes.
 */
object HidKeymap {

  const val REPORT_ID = 0
  const val REPORT_LENGTH = 8
  const val MAX_TEST_TEXT_LENGTH = 32
  const val PRESET_TEST_TEXT = "wallet test"

  const val MOD_NONE: Byte = 0x00
  const val MOD_LEFT_SHIFT: Byte = 0x02

  /** Always sent in `finally` blocks so no key can remain stuck down on disconnect/error. */
  val RELEASE_REPORT: ByteArray
    get() = ByteArray(REPORT_LENGTH)

  /**
   * Standard USB HID 1.11 Keyboard Report Descriptor (Boot-compatible, no Report ID).
   */
  val KEYBOARD_REPORT_DESCRIPTOR: ByteArray =
    byteArrayOf(
      0x05, 0x01, // Usage Page (Generic Desktop)
      0x09, 0x06, // Usage (Keyboard)
      0xA1.toByte(), 0x01, // Collection (Application)
      // Modifier keys (8 bits)
      0x05, 0x07, //   Usage Page (Key Codes)
      0x19, 0xE0.toByte(), //   Usage Minimum (224 - Left Control)
      0x29, 0xE7.toByte(), //   Usage Maximum (231 - Right GUI)
      0x15, 0x00, //   Logical Minimum (0)
      0x25, 0x01, //   Logical Maximum (1)
      0x75, 0x01, //   Report Size (1)
      0x95.toByte(), 0x08, //   Report Count (8)
      0x81.toByte(), 0x02, //   Input (Data, Variable, Absolute)
      // Reserved byte
      0x95.toByte(), 0x01, //   Report Count (1)
      0x75, 0x08, //   Report Size (8)
      0x81.toByte(), 0x01, //   Input (Constant)
      // LEDs output report (5 bits + 3 padding bits)
      0x95.toByte(), 0x05, //   Report Count (5)
      0x75, 0x01, //   Report Size (1)
      0x05, 0x08, //   Usage Page (LEDs)
      0x19, 0x01, //   Usage Minimum (1 - Num Lock)
      0x29, 0x05, //   Usage Maximum (5 - Kana)
      0x91.toByte(), 0x02, //   Output (Data, Variable, Absolute)
      0x95.toByte(), 0x01, //   Report Count (1)
      0x75, 0x03, //   Report Size (3)
      0x91.toByte(), 0x01, //   Output (Constant)
      // 6-key rollover array
      0x95.toByte(), 0x06, //   Report Count (6)
      0x75, 0x08, //   Report Size (8)
      0x15, 0x00, //   Logical Minimum (0)
      0x25, 0x65, //   Logical Maximum (101)
      0x05, 0x07, //   Usage Page (Key Codes)
      0x19, 0x00, //   Usage Minimum (0)
      0x29, 0x65, //   Usage Maximum (101)
      0x81.toByte(), 0x00, //   Input (Data, Array)
      0xC0.toByte(), // End Collection
    )

  data class KeyStroke(val modifier: Byte, val usageCode: Byte) {
    fun toPressReport(): ByteArray =
      byteArrayOf(modifier, 0x00, usageCode, 0x00, 0x00, 0x00, 0x00, 0x00)
  }

  sealed interface EncodeResult {
    data class Ready(val strokes: List<KeyStroke>) : EncodeResult

    data class Invalid(val reason: String) : EncodeResult
  }

  private val specialMap: Map<HidSpecialKey, KeyStroke> =
    mapOf(
      HidSpecialKey.SPACE to KeyStroke(MOD_NONE, 0x2C),
      HidSpecialKey.ENTER to KeyStroke(MOD_NONE, 0x28),
      HidSpecialKey.BACKSPACE to KeyStroke(MOD_NONE, 0x2A),
      HidSpecialKey.TAB to KeyStroke(MOD_NONE, 0x2B),
      HidSpecialKey.ESCAPE to KeyStroke(MOD_NONE, 0x29),
    )

  private val unshiftedSymbols: Map<Char, Byte> =
    mapOf(
      ' ' to 0x2C,
      '-' to 0x2D,
      '=' to 0x2E,
      '[' to 0x2F,
      ']' to 0x30,
      '\\' to 0x31,
      ';' to 0x33,
      '\'' to 0x34,
      '`' to 0x35,
      ',' to 0x36,
      '.' to 0x37,
      '/' to 0x38,
    )

  private val shiftedSymbols: Map<Char, Byte> =
    mapOf(
      '!' to 0x1E,
      '@' to 0x1F,
      '#' to 0x20,
      '$' to 0x21,
      '%' to 0x22,
      '^' to 0x23,
      '&' to 0x24,
      '*' to 0x25,
      '(' to 0x26,
      ')' to 0x27,
      '_' to 0x2D,
      '+' to 0x2E,
      '{' to 0x2F,
      '}' to 0x30,
      '|' to 0x31,
      ':' to 0x33,
      '"' to 0x34,
      '~' to 0x35,
      '<' to 0x36,
      '>' to 0x37,
      '?' to 0x38,
    )

  fun strokeForSpecialKey(key: HidSpecialKey): KeyStroke =
    specialMap.getValue(key)

  fun strokeForChar(ch: Char): KeyStroke? =
    when (ch) {
      in 'a'..'z' -> KeyStroke(MOD_NONE, (0x04 + (ch - 'a')).toByte())
      in 'A'..'Z' -> KeyStroke(MOD_LEFT_SHIFT, (0x04 + (ch - 'A')).toByte())
      in '1'..'9' -> KeyStroke(MOD_NONE, (0x1E + (ch - '1')).toByte())
      '0' -> KeyStroke(MOD_NONE, 0x27)
      in unshiftedSymbols -> KeyStroke(MOD_NONE, unshiftedSymbols.getValue(ch))
      in shiftedSymbols -> KeyStroke(MOD_LEFT_SHIFT, shiftedSymbols.getValue(ch))
      else -> null
    }

  /**
   * Validates and encodes harmless test text into US QWERTY HID keystrokes.
   * Rejects empty text, strings over [MAX_TEST_TEXT_LENGTH], or unmappable/control characters.
   */
  fun encodeTestText(text: String): EncodeResult {
    if (text.isEmpty()) {
      return EncodeResult.Invalid("Enter harmless test text first.")
    }
    if (text.length > MAX_TEST_TEXT_LENGTH) {
      return EncodeResult.Invalid("Test text is limited to $MAX_TEST_TEXT_LENGTH characters.")
    }
    val strokes = ArrayList<KeyStroke>(text.length)
    for (ch in text) {
      val stroke =
        strokeForChar(ch)
          ?: return EncodeResult.Invalid(
            "Unsupported character detected. Use plain ASCII test text (US QWERTY)."
          )
      strokes.add(stroke)
    }
    return EncodeResult.Ready(strokes)
  }

  /**
   * Builds paired press + release reports for safe HID dispatch (guaranteed release after each key).
   */
  fun toReportPairs(strokes: List<KeyStroke>): List<ByteArray> =
    buildList(strokes.size * 2) {
      for (stroke in strokes) {
        add(stroke.toPressReport())
        add(RELEASE_REPORT)
      }
    }
}
