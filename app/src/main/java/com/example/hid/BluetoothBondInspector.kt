package com.example.hid

import java.util.UUID

/**
 * Privacy-safe snapshot of Classic Bluetooth profiles cached on an existing OS bond.
 *
 * Strictly read-only: inspecting cached SDP UUIDs never modifies, unpairs, or resets any bond,
 * and never stores raw Bluetooth MAC addresses.
 */
data class BondCoexistenceReport(
  val isBonded: Boolean = false,
  val hasHidUuid: Boolean = false,
  val hasHfpProfile: Boolean = false,
  val hasPbapProfile: Boolean = false,
  val hasMapProfile: Boolean = false,
  val hasA2dpProfile: Boolean = false,
  val phoneLinkRelatedProfiles: List<String> = emptyList(),
  val bondPreserved: Boolean = true,
) {
  val likelySharedWithPhoneLink: Boolean
    get() = phoneLinkRelatedProfiles.isNotEmpty()

  fun toDiagnosticSummary(): String {
    val profiles =
      if (phoneLinkRelatedProfiles.isEmpty()) "none"
      else phoneLinkRelatedProfiles.joinToString("|")
    return "isBonded=$isBonded,hasHidUuid=$hasHidUuid,hfp=$hasHfpProfile," +
      "pbap=$hasPbapProfile,map=$hasMapProfile,a2dp=$hasA2dpProfile," +
      "phoneLinkProfiles=$profiles,bondPreserved=$bondPreserved"
  }
}

/**
 * Pure Kotlin inspector classifying Bluetooth Classic service UUIDs associated with:
 * - HID Host/Device (`0x1124`)
 * - Microsoft Phone Link / Link to Windows Classic profiles:
 *   - HFP (`0x111E`, `0x111F`) — phone calls audio
 *   - PBAP (`0x112E`, `0x112F`) — contacts & call history
 *   - MAP (`0x1132`, `0x1133`) — SMS / message access
 * - A2DP (`0x110A`, `0x110B`) — media audio
 */
object BluetoothBondInspector {
  val UUID_HID_SERVICE: UUID = UUID.fromString("00001124-0000-1000-8000-00805f9b34fb")
  val UUID_HFP: UUID = UUID.fromString("0000111e-0000-1000-8000-00805f9b34fb")
  val UUID_HFP_AG: UUID = UUID.fromString("0000111f-0000-1000-8000-00805f9b34fb")
  val UUID_PBAP_PCE: UUID = UUID.fromString("0000112e-0000-1000-8000-00805f9b34fb")
  val UUID_PBAP_PSE: UUID = UUID.fromString("0000112f-0000-1000-8000-00805f9b34fb")
  val UUID_MAP_MAS: UUID = UUID.fromString("00001132-0000-1000-8000-00805f9b34fb")
  val UUID_MAP_MNS: UUID = UUID.fromString("00001133-0000-1000-8000-00805f9b34fb")
  val UUID_A2DP_SOURCE: UUID = UUID.fromString("0000110a-0000-1000-8000-00805f9b34fb")
  val UUID_A2DP_SINK: UUID = UUID.fromString("0000110b-0000-1000-8000-00805f9b34fb")

  fun inspect(isBonded: Boolean, uuids: Collection<UUID>?): BondCoexistenceReport {
    val safeUuids = uuids.orEmpty().toSet()
    val hasHid = UUID_HID_SERVICE in safeUuids
    val hasHfp = UUID_HFP in safeUuids || UUID_HFP_AG in safeUuids
    val hasPbap = UUID_PBAP_PCE in safeUuids || UUID_PBAP_PSE in safeUuids
    val hasMap = UUID_MAP_MAS in safeUuids || UUID_MAP_MNS in safeUuids
    val hasA2dp = UUID_A2DP_SOURCE in safeUuids || UUID_A2DP_SINK in safeUuids
    val phoneLinkProfiles =
      buildList {
        if (hasHfp) add("HFP")
        if (hasPbap) add("PBAP")
        if (hasMap) add("MAP")
      }
    return BondCoexistenceReport(
      isBonded = isBonded,
      hasHidUuid = hasHid,
      hasHfpProfile = hasHfp,
      hasPbapProfile = hasPbap,
      hasMapProfile = hasMap,
      hasA2dpProfile = hasA2dp,
      phoneLinkRelatedProfiles = phoneLinkProfiles,
      bondPreserved = true,
    )
  }
}
