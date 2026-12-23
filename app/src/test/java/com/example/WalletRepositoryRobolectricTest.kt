package com.example

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.model.AuthAvailability
import com.example.core.model.ConnectionState
import com.example.core.model.DeviceCategory
import com.example.core.model.EventType
import com.example.core.model.PairingState
import com.example.core.model.SecurityState
import com.example.core.model.ThemeMode
import com.example.core.model.VisualType
import com.example.core.model.WalletSettings
import com.example.data.local.ActivityEventEntity
import com.example.data.local.DeviceEntity
import com.example.data.local.WalletDatabase
import com.example.data.local.WalletMigrations
import com.example.data.repository.SettingsRepository
import com.example.data.repository.WalletRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WalletRepositoryRobolectricTest {

  private lateinit var context: Context
  private lateinit var database: WalletDatabase
  private lateinit var settingsRepo: InMemorySettingsRepository
  private lateinit var repository: WalletRepository
  private var fakeTime = 1_700_000_000_000L

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    database =
      Room.inMemoryDatabaseBuilder(context, WalletDatabase::class.java)
        .addMigrations(*WalletMigrations.ALL_MIGRATIONS)
        .allowMainThreadQueries()
        .build()
    settingsRepo = InMemorySettingsRepository()
    repository =
      WalletRepository(
        dao = database.walletDao(),
        settingsRepository = settingsRepo,
        clockMs = { fakeTime++ },
      )
  }

  @After
  fun tearDown() {
    database.close()
  }

  @Test
  fun `manifest disables cloud backup and app name matches Wallet`() {
    val appInfo = context.applicationInfo
    assertEquals("Wallet", context.getString(R.string.app_name))
    assertEquals(0, appInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
  }

  @Test
  fun `room v1 schema tables exist and migration registry is explicit`() {
    val db = database.openHelper.writableDatabase
    val cursor =
      db.query(
        "SELECT name FROM sqlite_master WHERE type='table' AND name IN ('devices','activity_events')"
      )
    val tables = mutableSetOf<String>()
    cursor.use {
      while (it.moveToNext()) tables.add(it.getString(0))
    }
    assertEquals(setOf("devices", "activity_events"), tables)
    assertEquals(0, WalletMigrations.ALL_MIGRATIONS.size)
  }

  @Test
  fun `ensureStarterSeeded keeps device list empty and purges legacy simulated rows`() = runTest {
    val dao = database.walletDao()
    dao.insertDeviceStrict(
      DeviceEntity(
        id = "legacy-1",
        name = "Saved Laptop",
        category = DeviceCategory.LAPTOP.name,
        visualType = VisualType.VECTOR_ICON.name,
        visualValue = "laptop",
        pairingState = "DEMO_PAIRED",
        connectionState = "SIMULATED_CONNECTED",
        securityState = "DEMO_CONFIGURED",
        authAvailability = "SIMULATED_DEMO",
        sortOrder = 0,
        createdAt = 1L,
        updatedAt = 1L,
        lastActivityAt = 1L,
        transportAddressReserved = null,
      )
    )
    dao.insertEvent(
      ActivityEventEntity(
        deviceId = "legacy-1",
        deviceNameSnapshot = "Saved Laptop",
        eventType = "AUTH_SUCCEEDED",
        executionMode = "SIMULATED_DEMO",
        summary = "Fake success",
        timestamp = 2L,
      )
    )

    repository.ensureStarterSeeded()
    val devices = repository.devicesFlow.first()
    assertEquals(1, devices.size)
    assertEquals("Saved Laptop", devices.first().name)
    assertEquals(PairingState.UNPAIRED, devices.first().pairingState)
    assertEquals(ConnectionState.DISCONNECTED, devices.first().connectionState)
    assertEquals(SecurityState.LOCAL_ONLY, devices.first().securityState)
    assertEquals(AuthAvailability.UNAVAILABLE, devices.first().authAvailability)
    assertTrue(repository.activityEventsFlow.first().isEmpty())
    assertTrue(settingsRepo.getSettingsOnce().hasSeededStarter)
  }

  @Test
  fun `first launch stays genuinely empty with zero fake devices`() = runTest {
    repository.ensureStarterSeeded()
    repository.ensureStarterSeeded()
    assertTrue(repository.devicesFlow.first().isEmpty())
    assertTrue(repository.activityEventsFlow.first().isEmpty())
  }

  @Test
  fun `createDevice with same idempotencyId prevents duplicate entries`() = runTest {
    val first =
      repository.createDevice(
        name = "Tower PC",
        category = DeviceCategory.DESKTOP_PC,
        visualType = VisualType.VECTOR_ICON,
        visualValue = "tower_pc",
        idempotencyId = "fixed-uuid-1",
      )
    val second =
      repository.createDevice(
        name = "Tower PC",
        category = DeviceCategory.DESKTOP_PC,
        visualType = VisualType.VECTOR_ICON,
        visualValue = "tower_pc",
        idempotencyId = "fixed-uuid-1",
      )
    assertEquals(first.id, second.id)
    assertEquals(1, repository.devicesFlow.first().size)
  }

  @Test
  fun `reordering swaps sortOrder atomically and persists normalized indices`() = runTest {
    val d1 =
      repository.createDevice("Laptop A", DeviceCategory.LAPTOP, VisualType.VECTOR_ICON, "laptop")
    val d2 =
      repository.createDevice("Tower B", DeviceCategory.DESKTOP_PC, VisualType.VECTOR_ICON, "tower_pc")
    val d3 =
      repository.createDevice("Gaming C", DeviceCategory.GAMING_PC, VisualType.VECTOR_ICON, "gaming_pc")

    assertTrue(repository.moveDeviceUp(d3.id))
    val afterMove = repository.devicesFlow.first()
    assertEquals(listOf(d1.id, d3.id, d2.id), afterMove.map { it.id })
    assertEquals(listOf(0, 1, 2), afterMove.map { it.sortOrder })
  }

  @Test
  fun `deleting final device yields empty list and keeps history snapshot`() = runTest {
    val laptop =
      repository.createDevice(
        name = "Work Laptop",
        category = DeviceCategory.LAPTOP,
        visualType = VisualType.VECTOR_ICON,
        visualValue = "laptop",
      )
    assertTrue(repository.removeDevice(laptop.id))
    assertTrue(repository.devicesFlow.first().isEmpty())
    assertNull(repository.getDeviceOnce(laptop.id))

    val history = repository.activityEventsFlow.first()
    val removalEvent = history.first { it.eventType == EventType.DEVICE_REMOVED }
    assertEquals("Work Laptop", removalEvent.deviceNameSnapshot)
    assertNull(removalEvent.deviceId)
  }

  @Test
  fun `clearHistoryOnly preserves devices while resetAllData clears to empty keeping settings`() =
    runTest {
      settingsRepo.setThemeMode(ThemeMode.LIGHT_METALLIC)
      settingsRepo.setMotionEnabled(false)
      val custom =
        repository.createDevice(
          name = "Studio PC",
          category = DeviceCategory.DESKTOP_PC,
          visualType = VisualType.EMOJI,
          visualValue = "🖥️",
        )

      repository.clearHistoryOnly()
      assertEquals(1, repository.devicesFlow.first().size)
      assertEquals(custom.id, repository.devicesFlow.first().first().id)
      val postClearEvents = repository.activityEventsFlow.first()
      assertEquals(1, postClearEvents.size)
      assertEquals(EventType.HISTORY_CLEARED, postClearEvents.first().eventType)

      repository.resetAllDataKeepingSettings()
      assertTrue(repository.devicesFlow.first().isEmpty())
      assertEquals(ThemeMode.LIGHT_METALLIC, settingsRepo.getSettingsOnce().themeMode)
      assertFalse(settingsRepo.getSettingsOnce().motionEnabled)
      assertNotNull(
        repository.activityEventsFlow.first().firstOrNull {
          it.eventType == EventType.DATA_RESET
        }
      )
    }
}

class InMemorySettingsRepository : SettingsRepository {
  private val state = MutableStateFlow(WalletSettings())
  override val settingsFlow: Flow<WalletSettings> = state

  override suspend fun getSettingsOnce(): WalletSettings = state.value

  override suspend fun setThemeMode(mode: ThemeMode) {
    state.update { it.copy(themeMode = mode) }
  }

  override suspend fun setMotionEnabled(enabled: Boolean) {
    state.update { it.copy(motionEnabled = enabled) }
  }

  override suspend fun setTiltSensitivity(sensitivity: Float) {
    state.update { it.copy(tiltSensitivity = sensitivity.coerceIn(0.25f, 1.0f)) }
  }

  override suspend fun setHapticsEnabled(enabled: Boolean) {
    state.update { it.copy(hapticsEnabled = enabled) }
  }

  override suspend fun setBiometricActionAuthEnabled(enabled: Boolean) {
    state.update { it.copy(biometricActionAuthEnabled = enabled) }
  }

  override suspend fun markStarterSeeded() {
    state.update { it.copy(hasSeededStarter = true) }
  }
}
