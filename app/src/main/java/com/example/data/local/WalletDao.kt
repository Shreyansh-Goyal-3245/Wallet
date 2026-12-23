package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface WalletDao {
  @Query("SELECT * FROM devices ORDER BY sortOrder ASC, createdAt ASC")
  fun observeDevices(): Flow<List<DeviceEntity>>

  @Query("SELECT * FROM devices WHERE id = :id LIMIT 1")
  fun observeDeviceById(id: String): Flow<DeviceEntity?>

  @Query("SELECT * FROM devices WHERE id = :id LIMIT 1")
  suspend fun getDeviceById(id: String): DeviceEntity?

  @Query("SELECT * FROM devices ORDER BY sortOrder ASC, createdAt ASC")
  suspend fun getAllDevicesOnce(): List<DeviceEntity>

  @Query("SELECT COUNT(*) FROM devices")
  suspend fun countDevices(): Int

  @Query("SELECT COALESCE(MAX(sortOrder), -1) FROM devices")
  suspend fun getMaxSortOrder(): Int

  @Insert(onConflict = OnConflictStrategy.ABORT)
  suspend fun insertDeviceStrict(device: DeviceEntity)

  @Update
  suspend fun updateDevice(device: DeviceEntity)

  @Query("DELETE FROM devices WHERE id = :id")
  suspend fun deleteDeviceById(id: String): Int

  @Query("DELETE FROM devices")
  suspend fun deleteAllDevices()

  @Query("UPDATE devices SET sortOrder = :newOrder, updatedAt = :updatedAt WHERE id = :id")
  suspend fun updateDeviceSortOrder(id: String, newOrder: Int, updatedAt: Long)

  @Query("SELECT * FROM activity_events ORDER BY timestamp DESC, id DESC")
  fun observeActivityEvents(): Flow<List<ActivityEventEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertEvent(event: ActivityEventEntity): Long

  @Query("DELETE FROM activity_events")
  suspend fun clearAllEvents()

  @Query("DELETE FROM activity_events WHERE executionMode = 'SIMULATED_DEMO'")
  suspend fun purgeLegacySimulatedEvents()

  @Query(
    """
    UPDATE devices
    SET pairingState = 'UNPAIRED',
        connectionState = 'DISCONNECTED',
        securityState = 'LOCAL_ONLY',
        authAvailability = 'UNAVAILABLE'
    WHERE pairingState = 'DEMO_PAIRED'
       OR connectionState = 'SIMULATED_CONNECTED'
       OR securityState = 'DEMO_CONFIGURED'
       OR authAvailability = 'SIMULATED_DEMO'
    """
  )
  suspend fun sanitizeLegacySimulatedDeviceStates()

  @Transaction
  suspend fun normalizeSortOrders(nowMs: Long) {
    val ordered = getAllDevicesOnce()
    ordered.forEachIndexed { index, device ->
      if (device.sortOrder != index) {
        updateDeviceSortOrder(device.id, index, nowMs)
      }
    }
  }

  @Transaction
  suspend fun swapDeviceOrder(firstId: String, secondId: String, nowMs: Long): Boolean {
    val first = getDeviceById(firstId) ?: return false
    val second = getDeviceById(secondId) ?: return false
    updateDeviceSortOrder(first.id, second.sortOrder, nowMs)
    updateDeviceSortOrder(second.id, first.sortOrder, nowMs)
    return true
  }

  @Transaction
  suspend fun deleteDeviceAndReindex(deviceId: String, nowMs: Long): DeviceEntity? {
    val existing = getDeviceById(deviceId) ?: return null
    val deletedRows = deleteDeviceById(deviceId)
    if (deletedRows == 0) return null
    normalizeSortOrders(nowMs)
    return existing
  }
}
