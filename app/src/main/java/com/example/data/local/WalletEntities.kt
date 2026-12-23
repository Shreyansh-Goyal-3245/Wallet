package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.core.model.ActivityLog
import com.example.core.model.AuthAvailability
import com.example.core.model.ConnectionState
import com.example.core.model.DeviceCard
import com.example.core.model.DeviceCategory
import com.example.core.model.EventType
import com.example.core.model.ExecutionMode
import com.example.core.model.PairingState
import com.example.core.model.SecurityState
import com.example.core.model.VisualType

@Entity(
  tableName = "devices",
  indices = [Index(value = ["sortOrder"])],
)
data class DeviceEntity(
  @PrimaryKey val id: String,
  val name: String,
  val category: String,
  val visualType: String,
  val visualValue: String,
  val pairingState: String,
  val connectionState: String,
  val securityState: String,
  val authAvailability: String,
  val sortOrder: Int,
  val createdAt: Long,
  val updatedAt: Long,
  val lastActivityAt: Long?,
  val transportAddressReserved: String?,
)

@Entity(
  tableName = "activity_events",
  indices = [Index(value = ["timestamp"]), Index(value = ["eventType"])],
)
data class ActivityEventEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val deviceId: String?,
  val deviceNameSnapshot: String,
  val eventType: String,
  val executionMode: String,
  val summary: String,
  val timestamp: Long,
)

fun DeviceEntity.toDomain(): DeviceCard =
  DeviceCard(
    id = id,
    name = name,
    category = runCatching { DeviceCategory.valueOf(category) }.getOrDefault(DeviceCategory.OTHER),
    visualType = runCatching { VisualType.valueOf(visualType) }.getOrDefault(VisualType.VECTOR_ICON),
    visualValue = visualValue,
    // Legacy DEMO_PAIRED values safely map to UNPAIRED so no fake pairing state survives.
    pairingState =
      runCatching { PairingState.valueOf(pairingState) }.getOrDefault(PairingState.UNPAIRED),
    // Legacy SIMULATED_CONNECTED values safely map to DISCONNECTED.
    connectionState =
      runCatching { ConnectionState.valueOf(connectionState) }
        .getOrDefault(ConnectionState.DISCONNECTED),
    securityState =
      runCatching { SecurityState.valueOf(securityState) }.getOrDefault(SecurityState.LOCAL_ONLY),
    authAvailability =
      runCatching { AuthAvailability.valueOf(authAvailability) }
        .getOrDefault(AuthAvailability.UNAVAILABLE),
    sortOrder = sortOrder,
    createdAt = createdAt,
    updatedAt = updatedAt,
    lastActivityAt = lastActivityAt,
    transportAddressReserved = transportAddressReserved,
  )

fun DeviceCard.toEntity(): DeviceEntity =
  DeviceEntity(
    id = id,
    name = name,
    category = category.name,
    visualType = visualType.name,
    visualValue = visualValue,
    pairingState = pairingState.name,
    connectionState = connectionState.name,
    securityState = securityState.name,
    authAvailability = authAvailability.name,
    sortOrder = sortOrder,
    createdAt = createdAt,
    updatedAt = updatedAt,
    lastActivityAt = lastActivityAt,
    transportAddressReserved = transportAddressReserved,
  )

fun ActivityEventEntity.toDomain(): ActivityLog {
  val mappedEventType =
    when (eventType) {
      "DEMO_DATA_RESET" -> EventType.DATA_RESET
      else -> runCatching { EventType.valueOf(eventType) }.getOrDefault(EventType.DEVICE_EDITED)
    }
  val mappedMode =
    when (executionMode) {
      "SIMULATED_DEMO" -> ExecutionMode.TRANSPORT_UNAVAILABLE
      else ->
        runCatching { ExecutionMode.valueOf(executionMode) }
          .getOrDefault(ExecutionMode.LOCAL_REAL)
    }
  return ActivityLog(
    id = id,
    deviceId = deviceId,
    deviceNameSnapshot = deviceNameSnapshot,
    eventType = mappedEventType,
    executionMode = mappedMode,
    summary = summary,
    timestamp = timestamp,
  )
}
