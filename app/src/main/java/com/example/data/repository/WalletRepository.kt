package com.example.data.repository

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
import com.example.core.ports.CredentialVaultPort
import com.example.core.ports.KeyProvisionResult
import com.example.core.ports.UnavailableCredentialVaultPort
import com.example.data.local.ActivityEventEntity
import com.example.data.local.DeviceEntity
import com.example.data.local.WalletDao
import com.example.data.local.toDomain
import com.example.diagnostics.DiagnosticSeverity
import com.example.diagnostics.DiagnosticsRecorder
import com.example.diagnostics.NoOpDiagnosticsRecorder
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class WalletRepository(
  private val dao: WalletDao,
  private val settingsRepository: SettingsRepository,
  private val clockMs: () -> Long = { System.currentTimeMillis() },
  private val onDevicesChanged: suspend () -> Unit = {},
  private val credentialVault: CredentialVaultPort = UnavailableCredentialVaultPort(),
  private val diagnostics: DiagnosticsRecorder = NoOpDiagnosticsRecorder,
) {
  private val mutationMutex = Mutex()
  @Volatile private var sanitizedLegacy = false

  val devicesFlow: Flow<List<DeviceCard>> =
    dao.observeDevices().map { list -> list.map(DeviceEntity::toDomain) }

  val activityEventsFlow: Flow<List<ActivityLog>> =
    dao.observeActivityEvents().map { list ->
      list
        .filterNot { it.executionMode == "SIMULATED_DEMO" }
        .map(ActivityEventEntity::toDomain)
    }

  fun observeDevice(id: String): Flow<DeviceCard?> =
    dao.observeDeviceById(id).map { it?.toDomain() }

  suspend fun getDeviceOnce(id: String): DeviceCard? = dao.getDeviceById(id)?.toDomain()

  suspend fun getDeviceByTransportAddressOnce(address: String): DeviceCard? =
    dao.getAllDevicesOnce().firstOrNull { it.transportAddressReserved == address }?.toDomain()

  suspend fun getPrimaryDeviceOnce(): DeviceCard? = dao.getAllDevicesOnce().firstOrNull()?.toDomain()

  suspend fun getAllDevicesOnce(): List<DeviceCard> = dao.getAllDevicesOnce().map(DeviceEntity::toDomain)

  suspend fun ensureStarterSeeded() {
    runCatchingPersistence("ensureStarterSeeded") {
      mutationMutex.withLock {
        if (!sanitizedLegacy) {
          // Remove any simulated Stage 1 artifacts cleanly while keeping user-created cards.
          dao.purgeLegacySimulatedEvents()
          dao.sanitizeLegacySimulatedDeviceStates()
          sanitizedLegacy = true
        }
        val currentSettings = settingsRepository.getSettingsOnce()
        if (!currentSettings.hasSeededStarter) {
          // Wallet always starts genuinely empty — never auto-seed fake devices.
          settingsRepository.markStarterSeeded()
        }
      }
    }
  }

  suspend fun createDevice(
    name: String,
    category: DeviceCategory,
    visualType: VisualType,
    visualValue: String,
    pairingState: PairingState = PairingState.UNPAIRED,
    eventSummary: String = "Device added locally.",
    idempotencyId: String = UUID.randomUUID().toString(),
    transportAddress: String? = null,
  ): DeviceCard {
    val created =
      runCatchingPersistence("createDevice") {
      mutationMutex.withLock {
        val existing = dao.getDeviceById(idempotencyId)
        if (existing != null) {
          return@withLock existing.toDomain()
        }
        val now = clockMs()
        val nextOrder = dao.getMaxSortOrder() + 1
        val isPaired = pairingState == PairingState.PAIRED
        val provisionedSecurityState =
          when (val keyResult = credentialVault.ensureDeviceKey(idempotencyId, requireStrongBiometric = false)) {
            is KeyProvisionResult.Provisioned -> keyResult.info.securityLevel.toSecurityState()
            else ->
              if (isPaired) SecurityState.HARDWARE_BACKED
              else SecurityState.LOCAL_ONLY
          }
        val entity =
          DeviceEntity(
            id = idempotencyId,
            name = name,
            category = category.name,
            visualType = visualType.name,
            visualValue = visualValue,
            pairingState = pairingState.name,
            connectionState = ConnectionState.DISCONNECTED.name,
            securityState = provisionedSecurityState.name,
            authAvailability =
              if (isPaired) AuthAvailability.READY.name
              else AuthAvailability.UNAVAILABLE.name,
            sortOrder = nextOrder,
            createdAt = now,
            updatedAt = now,
            lastActivityAt = now,
            transportAddressReserved = transportAddress,
          )
        dao.insertDeviceStrict(entity)
        dao.insertEvent(
          ActivityEventEntity(
            deviceId = entity.id,
            deviceNameSnapshot = entity.name,
            eventType = EventType.DEVICE_CREATED.name,
            executionMode = ExecutionMode.LOCAL_REAL.name,
            summary = eventSummary,
            timestamp = now,
          )
        )
        entity.toDomain()
      }
      }
    notifyWidgets()
    return created
  }

  suspend fun updateDeviceCustomization(
    deviceId: String,
    name: String,
    category: DeviceCategory,
    visualType: VisualType,
    visualValue: String,
  ): DeviceCard? {
    val updated =
      runCatchingPersistence("updateDeviceCustomization") {
        mutationMutex.withLock {
          val current = dao.getDeviceById(deviceId) ?: return@withLock null
          val now = clockMs()
          val next =
            current.copy(
              name = name,
              category = category.name,
              visualType = visualType.name,
              visualValue = visualValue,
              updatedAt = now,
              lastActivityAt = now,
            )
          dao.updateDevice(next)
          dao.insertEvent(
            ActivityEventEntity(
              deviceId = next.id,
              deviceNameSnapshot = next.name,
              eventType = EventType.DEVICE_EDITED.name,
              executionMode = ExecutionMode.LOCAL_REAL.name,
              summary = "Device details updated.",
              timestamp = now,
            )
          )
          next.toDomain()
        }
      }
    if (updated != null) notifyWidgets()
    return updated
  }

  suspend fun removeDevice(deviceId: String): Boolean {
    val removed =
      runCatchingPersistence("removeDevice") {
        mutationMutex.withLock {
          val now = clockMs()
          val existing = dao.deleteDeviceAndReindex(deviceId, now) ?: return@withLock false
          val keyDeleted = credentialVault.deleteDeviceKey(deviceId)
          dao.insertEvent(
            ActivityEventEntity(
              deviceId = null,
              deviceNameSnapshot = existing.name,
              eventType = EventType.DEVICE_REMOVED.name,
              executionMode = ExecutionMode.LOCAL_REAL.name,
              summary =
                if (keyDeleted) "Device and Keystore key removed from Wallet."
                else "Device removed from Wallet.",
              timestamp = now,
            )
          )
          true
        }
      }
    if (removed) notifyWidgets()
    return removed
  }

  suspend fun moveDeviceUp(deviceId: String): Boolean =
    moveDeviceRelative(deviceId = deviceId, delta = -1)

  suspend fun moveDeviceDown(deviceId: String): Boolean =
    moveDeviceRelative(deviceId = deviceId, delta = +1)

  private suspend fun moveDeviceRelative(deviceId: String, delta: Int): Boolean {
    val swapped =
      runCatchingPersistence("moveDeviceRelative") {
        mutationMutex.withLock {
          val ordered = dao.getAllDevicesOnce()
          val currentIndex = ordered.indexOfFirst { it.id == deviceId }
          if (currentIndex == -1) return@withLock false
          val targetIndex = currentIndex + delta
          if (targetIndex !in ordered.indices) return@withLock false
          val now = clockMs()
          val ok = dao.swapDeviceOrder(ordered[currentIndex].id, ordered[targetIndex].id, now)
          if (ok) {
            dao.insertEvent(
              ActivityEventEntity(
                deviceId = ordered[currentIndex].id,
                deviceNameSnapshot = ordered[currentIndex].name,
                eventType = EventType.DEVICE_REORDERED.name,
                executionMode = ExecutionMode.LOCAL_REAL.name,
                summary = "Device order updated.",
                timestamp = now,
              )
            )
          }
          ok
        }
      }
    if (swapped) notifyWidgets()
    return swapped
  }

  suspend fun logEvent(
    deviceId: String?,
    deviceNameSnapshot: String,
    eventType: EventType,
    executionMode: ExecutionMode,
    summary: String,
  ) {
    runCatchingPersistence("logEvent") {
      mutationMutex.withLock {
        dao.insertEvent(
          ActivityEventEntity(
            deviceId = deviceId,
            deviceNameSnapshot = deviceNameSnapshot,
            eventType = eventType.name,
            executionMode = executionMode.name,
            summary = summary,
            timestamp = clockMs(),
          )
        )
      }
    }
  }

  suspend fun clearHistoryOnly() {
    runCatchingPersistence("clearHistoryOnly") {
      mutationMutex.withLock {
        dao.clearAllEvents()
        dao.insertEvent(
          ActivityEventEntity(
            deviceId = null,
            deviceNameSnapshot = "Wallet",
            eventType = EventType.HISTORY_CLEARED.name,
            executionMode = ExecutionMode.LOCAL_REAL.name,
            summary = "Activity history cleared. Saved devices kept.",
            timestamp = clockMs(),
          )
        )
      }
    }
  }

  suspend fun resetAllDataKeepingSettings() {
    runCatchingPersistence("resetAllDataKeepingSettings") {
      mutationMutex.withLock {
        val now = clockMs()
        val deletedKeys = credentialVault.deleteAllDeviceKeys()
        dao.deleteAllDevices()
        dao.clearAllEvents()
        dao.insertEvent(
          ActivityEventEntity(
            deviceId = null,
            deviceNameSnapshot = "Wallet",
            eventType = EventType.DATA_RESET.name,
            executionMode = ExecutionMode.LOCAL_REAL.name,
            summary =
              if (deletedKeys > 0) "All devices, history, and $deletedKeys Keystore key(s) cleared."
              else "All devices and history cleared. Preferences preserved.",
            timestamp = now,
          )
        )
        settingsRepository.markStarterSeeded()
      }
    }
    notifyWidgets()
  }

  private suspend fun <T> runCatchingPersistence(operation: String, block: suspend () -> T): T =
    try {
      block()
    } catch (t: Throwable) {
      if (t is kotlinx.coroutines.CancellationException) throw t
      diagnostics.record(
        severity = DiagnosticSeverity.ERROR,
        component = "Database",
        operation = operation,
        errorCode = "DB_PERSISTENCE_ERROR",
        description = "Local database operation '$operation' failed.",
        throwable = t,
        retrySafe = true,
      )
      throw t
    }

  private suspend fun notifyWidgets() {
    runCatching { onDevicesChanged() }
      .onFailure { err ->
        diagnostics.record(
          severity = DiagnosticSeverity.WARNING,
          component = "Widget",
          operation = "refreshWidgets",
          errorCode = "WIDGET_REFRESH_FAILED",
          description = "Could not refresh home screen widget after data change.",
          throwable = err,
          retrySafe = true,
        )
      }
  }
}
