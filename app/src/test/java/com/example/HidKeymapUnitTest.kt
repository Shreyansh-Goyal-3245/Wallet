package com.example

import com.example.hid.HidKeymap
import com.example.hid.HidSpecialKey
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HidKeymapUnitTest {

  @Test
  fun `keyboard report descriptor starts with Generic Desktop Keyboard and ends with End Collection`() {
    val desc = HidKeymap.KEYBOARD_REPORT_DESCRIPTOR
    assertTrue(desc.size > 40)
    assertEquals(0x05.toByte(), desc[0]) // Usage Page
    assertEquals(0x01.toByte(), desc[1]) // Generic Desktop
    assertEquals(0x09.toByte(), desc[2]) // Usage
    assertEquals(0x06.toByte(), desc[3]) // Keyboard
    assertEquals(0xC0.toByte(), desc.last()) // End Collection
  }

  @Test
  fun `lowercase uppercase digits and symbols map to valid US QWERTY HID reports`() {
    val lowerA = HidKeymap.strokeForChar('a')
    assertNotNull(lowerA)
    assertEquals(HidKeymap.MOD_NONE, lowerA!!.modifier)
    assertEquals(0x04.toByte(), lowerA.usageCode)

    val upperA = HidKeymap.strokeForChar('A')
    assertNotNull(upperA)
    assertEquals(HidKeymap.MOD_LEFT_SHIFT, upperA!!.modifier)
    assertEquals(0x04.toByte(), upperA.usageCode)

    val digit1 = HidKeymap.strokeForChar('1')
    assertEquals(0x1E.toByte(), digit1!!.usageCode)
    val digit0 = HidKeymap.strokeForChar('0')
    assertEquals(0x27.toByte(), digit0!!.usageCode)

    val space = HidKeymap.strokeForChar(' ')
    assertEquals(0x2C.toByte(), space!!.usageCode)
    val at = HidKeymap.strokeForChar('@')
    assertEquals(HidKeymap.MOD_LEFT_SHIFT, at!!.modifier)
    assertEquals(0x1F.toByte(), at.usageCode)
  }

  @Test
  fun `special keys map cleanly to HID keyboard usage codes`() {
    assertEquals(0x2C.toByte(), HidKeymap.strokeForSpecialKey(HidSpecialKey.SPACE).usageCode)
    assertEquals(0x28.toByte(), HidKeymap.strokeForSpecialKey(HidSpecialKey.ENTER).usageCode)
    assertEquals(0x2A.toByte(), HidKeymap.strokeForSpecialKey(HidSpecialKey.BACKSPACE).usageCode)
    assertEquals(0x2B.toByte(), HidKeymap.strokeForSpecialKey(HidSpecialKey.TAB).usageCode)
    assertEquals(0x29.toByte(), HidKeymap.strokeForSpecialKey(HidSpecialKey.ESCAPE).usageCode)
  }

  @Test
  fun `encodeTestText rejects empty overlong control and non-ASCII characters`() {
    assertTrue(HidKeymap.encodeTestText("") is HidKeymap.EncodeResult.Invalid)
    assertTrue(
      HidKeymap.encodeTestText("a".repeat(HidKeymap.MAX_TEST_TEXT_LENGTH + 1))
        is HidKeymap.EncodeResult.Invalid
    )
    assertTrue(HidKeymap.encodeTestText("hello\nworld") is HidKeymap.EncodeResult.Invalid)
    assertTrue(HidKeymap.encodeTestText("test 😀") is HidKeymap.EncodeResult.Invalid)
    assertNull(HidKeymap.strokeForChar('\t'))
  }

  @Test
  fun `release report is zeroed and every press report is paired with a release report`() {
    assertArrayEquals(ByteArray(HidKeymap.REPORT_LENGTH), HidKeymap.RELEASE_REPORT)
    val encoded = HidKeymap.encodeTestText("Hi") as HidKeymap.EncodeResult.Ready
    val pairs = HidKeymap.toReportPairs(encoded.strokes)
    assertEquals(4, pairs.size)
    assertEquals(HidKeymap.MOD_LEFT_SHIFT, pairs[0][0])
    assertArrayEquals(HidKeymap.RELEASE_REPORT, pairs[1])
    assertEquals(HidKeymap.MOD_NONE, pairs[2][0])
    assertArrayEquals(HidKeymap.RELEASE_REPORT, pairs[3])
  }
}
