package com.example.ble

import com.example.core.model.DeviceCategory
import com.example.core.ports.BleStatus
import com.example.core.ports.PairingMode
import com.example.core.ports.PairingTransport
import com.example.core.ports.PairingTransportResult

/**
 * Real offline pairing transport backed by [AndroidBleTransport].
 * Never fabricates discovered peers or successful pairings.
 */
class WalletPairingTransport(
  private val bleTransport: AndroidBleTransport,
) : PairingTransport {

  override val isAvailable: Boolean
    get() = bleTransport.currentStatus() == BleStatus.READY

  override val unavailableReason: String
    get() = bleTransport.statusDetail()

  override suspend fun startPairing(
    mode: PairingMode,
    targetName: String,
    category: DeviceCategory,
  ): PairingTransportResult {
    return PairingTransportResult.Unavailable(
      mode = mode,
      reason =
        "Use Bluetooth Classic HID pairing in Add Device. BLE companion discovery does not verify HID keyboard support.",
    )
  }
}
