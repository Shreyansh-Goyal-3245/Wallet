package com.example

import com.example.hid.BluetoothBondInspector
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BluetoothBondInspectorUnitTest {

  @Test
  fun `empty or null UUIDs report no Phone Link or HID profiles and preserve bond`() {
    val nullReport = BluetoothBondInspector.inspect(isBonded = true, uuids = null)
    assertTrue(nullReport.isBonded)
    assertFalse(nullReport.hasHidUuid)
    assertFalse(nullReport.likelySharedWithPhoneLink)
    assertTrue(nullReport.bondPreserved)
    assertTrue(nullReport.toDiagnosticSummary().contains("phoneLinkProfiles=none"))
    assertTrue(nullReport.toDiagnosticSummary().contains("bondPreserved=true"))

    val emptyReport = BluetoothBondInspector.inspect(isBonded = false, uuids = emptyList())
    assertFalse(emptyReport.isBonded)
    assertFalse(emptyReport.hasHidUuid)
    assertFalse(emptyReport.likelySharedWithPhoneLink)
    assertTrue(emptyReport.bondPreserved)
  }

  @Test
  fun `detects Phone Link Classic profiles HFP PBAP MAP and A2DP without HID`() {
    val report =
      BluetoothBondInspector.inspect(
        isBonded = true,
        uuids =
          listOf(
            BluetoothBondInspector.UUID_HFP_AG,
            BluetoothBondInspector.UUID_PBAP_PSE,
            BluetoothBondInspector.UUID_MAP_MAS,
            BluetoothBondInspector.UUID_A2DP_SOURCE,
          ),
      )

    assertFalse(report.hasHidUuid)
    assertTrue(report.hasHfpProfile)
    assertTrue(report.hasPbapProfile)
    assertTrue(report.hasMapProfile)
    assertTrue(report.hasA2dpProfile)
    assertTrue(report.likelySharedWithPhoneLink)
    assertEquals(listOf("HFP", "PBAP", "MAP"), report.phoneLinkRelatedProfiles)
    assertTrue(report.bondPreserved)
    assertTrue(report.toDiagnosticSummary().contains("phoneLinkProfiles=HFP|PBAP|MAP"))
  }

  @Test
  fun `detects simultaneous HID and Phone Link profiles on a shared bond`() {
    val report =
      BluetoothBondInspector.inspect(
        isBonded = true,
        uuids =
          listOf(
            BluetoothBondInspector.UUID_HID_SERVICE,
            BluetoothBondInspector.UUID_HFP,
            UUID.fromString("00001101-0000-1000-8000-00805f9b34fb"), // SPP
          ),
      )

    assertTrue(report.hasHidUuid)
    assertTrue(report.hasHfpProfile)
    assertFalse(report.hasPbapProfile)
    assertFalse(report.hasMapProfile)
    assertTrue(report.likelySharedWithPhoneLink)
    assertEquals(listOf("HFP"), report.phoneLinkRelatedProfiles)
    assertTrue(report.toDiagnosticSummary().contains("hasHidUuid=true"))
    assertTrue(report.toDiagnosticSummary().contains("bondPreserved=true"))
  }

  @Test
  fun `A2DP-only device does not falsely report Phone Link call or messaging profiles`() {
    val report =
      BluetoothBondInspector.inspect(
        isBonded = true,
        uuids = listOf(BluetoothBondInspector.UUID_A2DP_SINK),
      )

    assertTrue(report.hasA2dpProfile)
    assertFalse(report.likelySharedWithPhoneLink)
    assertTrue(report.phoneLinkRelatedProfiles.isEmpty())
    assertFalse(report.hasHidUuid)
  }
}
