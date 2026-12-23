package com.example

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.model.DeviceCategory
import com.example.core.model.DeviceValidation
import com.example.core.model.EventType
import com.example.core.model.ExecutionMode
import com.example.core.model.HistoryFilter
import com.example.core.model.PairingState
import com.example.core.model.SensitiveAction
import com.example.core.model.ThemeMode
import com.example.core.model.VisualType
import com.example.core.ports.ActionAuthorizer
import com.example.core.ports.AuthFlowState
import com.example.core.ports.UnavailableDeviceAuthenticator
import com.example.data.local.WalletDatabase
import com.example.data.repository.WalletRepository
import com.example.ui.screens.auth.AuthenticationViewModel
import com.example.ui.screens.customize.CustomizeDeviceViewModel
import com.example.ui.screens.details.DeviceDetailsViewModel
import com.example.ui.screens.history.HistoryViewModel
import com.example.ui.screens.home.HomeUiState
import com.example.ui.screens.home.HomeViewModel
import com.example.ui.screens.settings.SettingsViewModel
import com.example.widget.WalletWidgetState
import java.util.concurrent.Executor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WalletViewModelsRobolectricTest {

  private val dispatcher = StandardTestDispatcher()
  private lateinit var database: WalletDatabase
  private lateinit var repository: WalletRepository
  private lateinit var authorizer: RecordingAuthorizer

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
    val context = ApplicationProvider.getApplicationContext<Context>()
    database =
      Room.inMemoryDatabaseBuilder(context, WalletDatabase::class.java)
        .allowMainThreadQueries()
        .setQueryExecutor(Executor { it.run() })
        .setTransactionExecutor(Executor { it.run() })
        .build()
    repository = WalletRepository(database.walletDao(), InMemorySettingsRepository())
    authorizer = RecordingAuthorizer()
  }

  @After
  fun tearDown() {
    database.close()
    Dispatchers.resetMain()
  }

  @Test
  fun `customize viewmodel preserves draft via SavedStateHandle and gates create via ActionAuthorizer`() =
    runTest(dispatcher) {
      val savedState = SavedStateHandle()
      val vm1 = CustomizeDeviceViewModel(null, repository, authorizer, savedState)
      vm1.onNameChange("   ")
      vm1.save()
      advanceUntilIdle()
      assertEquals(DeviceValidation.ValidationResult.Reason.EMPTY, vm1.uiState.value.nameError)
      assertTrue(repository.devicesFlow.first().isEmpty())

      vm1.onNameChange("Workstation Tower")
      vm1.onSelectCategory(DeviceCategory.DESKTOP_PC)
      vm1.onSelectIcon("tower_pc")

      val vm2 = CustomizeDeviceViewModel(null, repository, authorizer, savedState)
      assertEquals("Workstation Tower", vm2.uiState.value.name)
      assertEquals(DeviceCategory.DESKTOP_PC, vm2.uiState.value.category)
      assertEquals("tower_pc", vm2.uiState.value.visualValue)

      vm2.save()
      advanceUntilIdle()
      assertTrue(vm2.uiState.value.savedSuccess)
      assertEquals(listOf(SensitiveAction.ADD_DEVICE), authorizer.recordedActions)
      assertEquals(1, repository.devicesFlow.first().size)
    }

  @Test
  fun `verified HID customization defaults to laptop, syncs tower PC category, and persists PAIRED with address`() =
    runTest(dispatcher) {
      val savedState = SavedStateHandle()
      val vm =
        CustomizeDeviceViewModel(
          editingDeviceId = null,
          repository = repository,
          actionAuthorizer = authorizer,
          savedStateHandle = savedState,
          pairedAddress = "AA:BB:CC:DD:EE:FF",
          pairedName = "  Work\nLaptop  ",
        )
      assertTrue(vm.uiState.value.isVerifiedHidAdd)
      assertEquals("Work Laptop", vm.uiState.value.name)
      assertEquals("laptop", vm.uiState.value.visualValue)
      assertEquals(DeviceCategory.LAPTOP, vm.uiState.value.category)

      // Switching to Tower PC icon syncs category cleanly for Windows PC setup
      vm.onSelectIcon("tower_pc")
      assertEquals(DeviceCategory.DESKTOP_PC, vm.uiState.value.category)
      assertEquals("tower_pc", vm.uiState.value.visualValue)

      // Nothing is saved until user confirms
      assertTrue(repository.devicesFlow.first().isEmpty())

      vm.onNameChange("Studio Tower")
      vm.save()
      advanceUntilIdle()

      assertTrue(vm.uiState.value.savedSuccess)
      assertEquals(listOf(SensitiveAction.ADD_DEVICE), authorizer.recordedActions)
      val saved = repository.devicesFlow.first().single()
      assertEquals("Studio Tower", saved.name)
      assertEquals(PairingState.PAIRED, saved.pairingState)
      assertEquals(DeviceCategory.DESKTOP_PC, saved.category)
      assertEquals("AA:BB:CC:DD:EE:FF", database.walletDao().getDeviceById(saved.id)?.transportAddressReserved)
      assertTrue(
        repository.activityEventsFlow.first().any {
          it.eventType == EventType.DEVICE_CREATED &&
            it.summary.contains("Bluetooth Classic HID")
        }
      )
    }

  @Test
  fun `authentication viewmodel honestly returns DeviceNotPaired or ConnectionUnavailable without fake success`() =
    runTest(dispatcher) {
      val unpaired =
        repository.createDevice("Laptop", DeviceCategory.LAPTOP, VisualType.VECTOR_ICON, "laptop")
      val vm1 =
        AuthenticationViewModel(
          initialDeviceId = unpaired.id,
          repository = repository,
          deviceAuthenticator = UnavailableDeviceAuthenticator(),
          actionAuthorizer = authorizer,
        )
      advanceUntilIdle()
      assertTrue(vm1.flowState.value is AuthFlowState.DeviceNotPaired)

      val paired =
        repository.createDevice(
          name = "Paired Desktop",
          category = DeviceCategory.DESKTOP_PC,
          visualType = VisualType.VECTOR_ICON,
          visualValue = "tower_pc",
          pairingState = PairingState.PAIRED,
        )
      val vm2 =
        AuthenticationViewModel(
          initialDeviceId = paired.id,
          repository = repository,
          deviceAuthenticator = UnavailableDeviceAuthenticator(),
          actionAuthorizer = authorizer,
        )
      advanceUntilIdle()
      assertTrue(vm2.flowState.value is AuthFlowState.ConnectionUnavailable)

      vm2.cancelCurrent()
      assertTrue(vm2.flowState.value is AuthFlowState.Cancelled)

      // Zero fake auth success entries ever written
      assertTrue(
        repository.activityEventsFlow.first().none { it.eventType == EventType.AUTH_SUCCEEDED }
      )
    }

  @Test
  fun `device details viewmodel removes device via ActionAuthorizer`() = runTest(dispatcher) {
    val card =
      repository.createDevice("Laptop", DeviceCategory.LAPTOP, VisualType.VECTOR_ICON, "laptop")
    val vm = DeviceDetailsViewModel(card.id, repository, authorizer)
    advanceUntilIdle()

    vm.removeCurrentDevice()
    advanceUntilIdle()
    assertTrue(vm.deleted.value)
    assertTrue(repository.devicesFlow.first().isEmpty())
    assertEquals(listOf(SensitiveAction.REMOVE_DEVICE), authorizer.recordedActions)
  }

  @Test
  fun `history filter separates device pairing and auth events`() = runTest(dispatcher) {
    repository.createDevice("Laptop", DeviceCategory.LAPTOP, VisualType.VECTOR_ICON, "laptop")
    repository.logEvent(
      null,
      "Laptop",
      EventType.PAIRING_STARTED,
      ExecutionMode.TRANSPORT_UNAVAILABLE,
      "Pairing unavailable",
    )
    repository.logEvent(
      null,
      "Laptop",
      EventType.AUTH_ATTEMPTED,
      ExecutionMode.TRANSPORT_UNAVAILABLE,
      "Auth unavailable",
    )
    val vm = HistoryViewModel(repository, SavedStateHandle())
    advanceUntilIdle()

    vm.setFilter(HistoryFilter.PAIRING)
    val pairingEvents =
      vm.uiState.first { it.filter == HistoryFilter.PAIRING && it.events.isNotEmpty() }
    assertTrue(pairingEvents.events.all { it.eventType == EventType.PAIRING_STARTED })

    vm.setFilter(HistoryFilter.AUTH)
    val authEvents = vm.uiState.first { it.filter == HistoryFilter.AUTH && it.events.isNotEmpty() }
    assertTrue(authEvents.events.all { it.eventType == EventType.AUTH_ATTEMPTED })
  }

  @Test
  fun `home viewmodel starts empty, updates on add, and returns to empty on remove`() =
    runTest(dispatcher) {
      val vm = HomeViewModel(repository, authorizer)
      advanceUntilIdle()
      assertEquals(HomeUiState.Empty, vm.uiState.value)

      val created =
        repository.createDevice(
          "Desk Tower",
          DeviceCategory.DESKTOP_PC,
          VisualType.VECTOR_ICON,
          "tower_pc",
        )
      advanceUntilIdle()
      val ready = vm.uiState.value as HomeUiState.Ready
      assertEquals(listOf(created.id), ready.devices.map { it.id })

      vm.removeDevice(created.id, created.name)
      advanceUntilIdle()
      assertEquals(HomeUiState.Empty, vm.uiState.value)
      assertEquals(listOf(SensitiveAction.REMOVE_DEVICE), authorizer.recordedActions)
    }

  @Test
  fun `settings viewmodel switches theme and reports clear-to-empty reset message`() =
    runTest(dispatcher) {
      val settingsRepo = InMemorySettingsRepository()
      val repo = WalletRepository(database.walletDao(), settingsRepo)
      repo.createDevice("Laptop", DeviceCategory.LAPTOP, VisualType.VECTOR_ICON, "laptop")
      val vm = SettingsViewModel(settingsRepo, repo)

      vm.setThemeMode(ThemeMode.LIGHT_METALLIC)
      advanceUntilIdle()
      assertEquals(ThemeMode.LIGHT_METALLIC, settingsRepo.getSettingsOnce().themeMode)

      vm.resetAllData()
      advanceUntilIdle()
      assertTrue(repo.devicesFlow.first().isEmpty())
      assertEquals(ThemeMode.LIGHT_METALLIC, settingsRepo.getSettingsOnce().themeMode)
      assertEquals(
        "All devices and history cleared. Preferences preserved.",
        vm.feedbackMessage.value,
      )
    }

  @Test
  fun `widget state reports honest status for empty and unpaired devices`() = runTest(dispatcher) {
    assertEquals("No devices", WalletWidgetState().statusLabel)
    val card =
      repository.createDevice("Laptop", DeviceCategory.LAPTOP, VisualType.VECTOR_ICON, "laptop")
    assertEquals("Not paired", WalletWidgetState(primaryDevice = card, deviceCount = 1).statusLabel)
  }

  @Test
  fun `cancelled biometric authorization blocks adding and removing devices`() =
    runTest(dispatcher) {
      val cancellingAuthorizer =
        RecordingAuthorizer(result = ActionAuthorizer.AuthorizationResult.Cancelled)
      val detailsRepo = WalletRepository(database.walletDao(), InMemorySettingsRepository())
      val device =
        detailsRepo.createDevice(
          "Protected PC",
          DeviceCategory.DESKTOP_PC,
          VisualType.VECTOR_ICON,
          "tower_pc",
        )

      val customizeVm =
        CustomizeDeviceViewModel(
          editingDeviceId = null,
          repository = detailsRepo,
          actionAuthorizer = cancellingAuthorizer,
          savedStateHandle = SavedStateHandle(),
          pairedAddress = "11:22:33:44:55:66",
          pairedName = "Blocked Laptop",
        )
      customizeVm.save()
      advanceUntilIdle()
      assertFalse(customizeVm.uiState.value.savedSuccess)
      assertEquals(1, detailsRepo.devicesFlow.first().size)
      assertEquals("Cancelled. Changes were not saved.", customizeVm.uiState.value.authFeedback)

      val detailsVm = DeviceDetailsViewModel(device.id, detailsRepo, cancellingAuthorizer)
      advanceUntilIdle()
      detailsVm.removeCurrentDevice()
      advanceUntilIdle()
      assertFalse(detailsVm.deleted.value)
      assertEquals(1, detailsRepo.devicesFlow.first().size)
      assertEquals("Removal cancelled.", detailsVm.feedback.value)
    }

  @Test
  fun `authorized biometric result permits device creation and deletes key on remove and reset`() =
    runTest(dispatcher) {
      val authorized =
        RecordingAuthorizer(result = ActionAuthorizer.AuthorizationResult.Authorized())
      val vault = FakeCredentialVault()
      val securedRepo =
        WalletRepository(
          dao = database.walletDao(),
          settingsRepository = InMemorySettingsRepository(),
          credentialVault = vault,
        )

      val vm =
        CustomizeDeviceViewModel(null, securedRepo, authorized, SavedStateHandle())
      vm.onNameChange("Vault Laptop")
      vm.save()
      advanceUntilIdle()
      assertTrue(vm.uiState.value.savedSuccess)
      val saved = securedRepo.devicesFlow.first().first()
      assertTrue(vault.keys.contains(saved.id))
      assertEquals(com.example.core.model.SecurityState.HARDWARE_TEE, saved.securityState)

      assertTrue(securedRepo.removeDevice(saved.id))
      assertFalse(vault.keys.contains(saved.id))

      val second =
        securedRepo.createDevice("Reset PC", DeviceCategory.DESKTOP_PC, VisualType.VECTOR_ICON, "tower_pc")
      assertTrue(vault.keys.contains(second.id))
      securedRepo.resetAllDataKeepingSettings()
      assertTrue(vault.keys.isEmpty())
    }

  @Test
  fun `edit device requires EDIT_DEVICE authorization and surfaces cancellation feedback`() =
    runTest(dispatcher) {
      val existing =
        repository.createDevice("Old Laptop", DeviceCategory.LAPTOP, VisualType.VECTOR_ICON, "laptop")

      val cancelling =
        RecordingAuthorizer(result = ActionAuthorizer.AuthorizationResult.Cancelled)
      val cancelVm =
        CustomizeDeviceViewModel(existing.id, repository, cancelling, SavedStateHandle())
      advanceUntilIdle()
      cancelVm.onNameChange("Renamed Laptop")
      cancelVm.save()
      advanceUntilIdle()
      assertEquals(listOf(SensitiveAction.EDIT_DEVICE), cancelling.recordedActions)
      assertFalse(cancelVm.uiState.value.savedSuccess)
      assertEquals("Cancelled. Changes were not saved.", cancelVm.uiState.value.authFeedback)
      assertEquals("Old Laptop", repository.getDeviceOnce(existing.id)?.name)

      val approved =
        RecordingAuthorizer(result = ActionAuthorizer.AuthorizationResult.Authorized())
      val editVm =
        CustomizeDeviceViewModel(existing.id, repository, approved, SavedStateHandle())
      advanceUntilIdle()
      editVm.onNameChange("Updated Laptop")
      editVm.save()
      advanceUntilIdle()
      assertEquals(listOf(SensitiveAction.EDIT_DEVICE), approved.recordedActions)
      assertTrue(editVm.uiState.value.savedSuccess)
      assertEquals("Updated Laptop", repository.getDeviceOnce(existing.id)?.name)
    }

  @Test
  fun `add device cancellation shows honest feedback and creates no record`() =
    runTest(dispatcher) {
      val cancelling =
        RecordingAuthorizer(result = ActionAuthorizer.AuthorizationResult.Cancelled)
      val vm = CustomizeDeviceViewModel(null, repository, cancelling, SavedStateHandle())
      vm.onNameChange("Blocked PC")
      vm.save()
      advanceUntilIdle()
      assertEquals(listOf(SensitiveAction.ADD_DEVICE), cancelling.recordedActions)
      assertFalse(vm.uiState.value.savedSuccess)
      assertEquals("Cancelled. Changes were not saved.", vm.uiState.value.authFeedback)
      assertTrue(repository.devicesFlow.first().isEmpty())
    }
}

private class RecordingAuthorizer(
  private val result: ActionAuthorizer.AuthorizationResult =
    ActionAuthorizer.AuthorizationResult.PermittedPassThrough(),
) : ActionAuthorizer {
  val recordedActions = mutableListOf<SensitiveAction>()
  override val isBiometricActive: Boolean =
    result is ActionAuthorizer.AuthorizationResult.Authorized

  override suspend fun authorize(action: SensitiveAction): ActionAuthorizer.AuthorizationResult {
    recordedActions.add(action)
    return result
  }
}

private class FakeCredentialVault : com.example.core.ports.CredentialVaultPort {
  val keys = mutableSetOf<String>()
  override val isHardwareVaultActive: Boolean = true
  override val vaultSecurityLevel: com.example.core.ports.VaultSecurityLevel =
    com.example.core.ports.VaultSecurityLevel.HARDWARE_TEE

  override fun ensureDeviceKey(
    deviceId: String,
    requireStrongBiometric: Boolean,
  ): com.example.core.ports.KeyProvisionResult {
    keys.add(deviceId)
    return com.example.core.ports.KeyProvisionResult.Provisioned(
      com.example.core.ports.DevicePublicKeyInfo(
        deviceId = deviceId,
        alias = "wallet_dev_$deviceId",
        algorithm = "ECDSA P-256",
        spkiDerBase64 = "fake",
        sha256FingerprintHex = "AA:BB",
        shortVerificationCode = "AABB-CCDD",
        securityLevel = vaultSecurityLevel,
        requiresStrongBiometric = requireStrongBiometric,
      )
    )
  }

  override fun deleteDeviceKey(deviceId: String): Boolean = keys.remove(deviceId)

  override fun deleteAllDeviceKeys(): Int {
    val count = keys.size
    keys.clear()
    return count
  }

  override fun listProvisionedDeviceIds(): Set<String> = keys.toSet()
}
