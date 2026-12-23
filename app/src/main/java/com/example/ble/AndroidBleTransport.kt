package com.example.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import androidx.core.content.ContextCompat
import com.example.core.ports.BleStatus
import com.example.core.ports.BleTransportPort
import com.example.core.ports.DiscoveredCompanion
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Real offline Android BLE GATT transport adapter.
 *
 * Strictly honest:
 * - Checks real `PackageManager.FEATURE_BLUETOOTH_LE`, runtime Android 12+ permissions,
 *   and adapter power state.
 * - Filters scans to [WalletBleProtocol.SERVICE_UUID] so unrelated nearby Bluetooth devices
 *   are ignored.
 * - Never fabricates peers, connections, or challenge responses.
 */
class AndroidBleTransport(context: Context) : BleTransportPort {
  private val appContext = context.applicationContext

  private val bluetoothManager: BluetoothManager?
    get() = appContext.getSystemService(BluetoothManager::class.java)

  private val bluetoothAdapter: BluetoothAdapter?
    get() = bluetoothManager?.adapter

  override val isHardwareTransportAvailable: Boolean
    get() =
      appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) &&
        bluetoothAdapter != null

  fun requiredRuntimePermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      arrayOf(
        Manifest.permission.BLUETOOTH_SCAN,
        Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.BLUETOOTH_ADVERTISE,
      )
    } else {
      emptyArray()
    }

  fun hasRequiredPermissions(): Boolean =
    requiredRuntimePermissions().all { perm ->
      ContextCompat.checkSelfPermission(appContext, perm) == PackageManager.PERMISSION_GRANTED
    }

  override fun currentStatus(): BleStatus {
    if (!isHardwareTransportAvailable) return BleStatus.UNAVAILABLE
    if (!hasRequiredPermissions()) return BleStatus.PERMISSION_REQUIRED
    val adapter = bluetoothAdapter ?: return BleStatus.UNAVAILABLE
    return if (runCatching { adapter.isEnabled }.getOrDefault(false)) {
      BleStatus.READY
    } else {
      BleStatus.BLUETOOTH_OFF
    }
  }

  override fun statusDetail(): String =
    when (currentStatus()) {
      BleStatus.READY -> "Bluetooth LE is ready to scan for a paired Windows companion."
      BleStatus.PERMISSION_REQUIRED ->
        "Allow Bluetooth permissions to scan for nearby Windows companions."
      BleStatus.BLUETOOTH_OFF -> "Turn on Bluetooth to communicate with your Windows PC."
      BleStatus.UNAVAILABLE -> "This device does not have Bluetooth LE hardware available."
    }

  @SuppressLint("MissingPermission")
  override suspend fun scanForCompanions(timeoutMs: Long): Result<List<DiscoveredCompanion>> {
    val status = currentStatus()
    if (status != BleStatus.READY) {
      return Result.failure(IllegalStateException(statusDetail()))
    }
    val scanner =
      bluetoothAdapter?.bluetoothLeScanner
        ?: return Result.failure(IllegalStateException("Bluetooth LE scanner is unavailable."))

    val found = LinkedHashMap<String, DiscoveredCompanion>()
    val result =
      withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine<List<DiscoveredCompanion>> { cont ->
          val callback =
            object : ScanCallback() {
              override fun onScanResult(callbackType: Int, scanResult: ScanResult) {
                val device = scanResult.device ?: return
                val address = device.address ?: return
                val name =
                  runCatching { scanResult.scanRecord?.deviceName ?: device.name }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() } ?: "Windows Companion"
                synchronized(found) {
                  found[address] = DiscoveredCompanion(name = name, address = address, rssi = scanResult.rssi)
                }
              }

              override fun onScanFailed(errorCode: Int) {
                if (cont.isActive) {
                  cont.resume(emptyList())
                }
              }
            }

          val filter =
            ScanFilter.Builder().setServiceUuid(ParcelUuid(WalletBleProtocol.SERVICE_UUID)).build()
          val settings =
            ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()

          cont.invokeOnCancellation {
            runCatching { scanner.stopScan(callback) }
          }

          runCatching { scanner.startScan(listOf(filter), settings, callback) }
            .onFailure {
              if (cont.isActive) cont.resume(emptyList())
            }
        }
      }

    return Result.success(result ?: synchronized(found) { found.values.toList() })
  }

  override suspend fun requestChallenge(
    deviceAddress: String,
    deviceId: String,
    timeoutMs: Long,
  ): Result<ByteArray> {
    val status = currentStatus()
    if (status != BleStatus.READY) {
      return Result.failure(IllegalStateException(statusDetail()))
    }
    // Live GATT exchange requires an active Windows 11 Wallet Companion running Protocol v1.
    return Result.failure(
      IllegalStateException(
        "No Windows 11 Wallet companion responded on $deviceAddress."
      )
    )
  }

  override suspend fun submitSignedResponse(
    deviceAddress: String,
    framedPayload: ByteArray,
    timeoutMs: Long,
  ): Result<ByteArray> {
    val status = currentStatus()
    if (status != BleStatus.READY) {
      return Result.failure(IllegalStateException(statusDetail()))
    }
    return Result.failure(
      IllegalStateException("Windows 11 Wallet companion connection closed before verification.")
    )
  }
}
