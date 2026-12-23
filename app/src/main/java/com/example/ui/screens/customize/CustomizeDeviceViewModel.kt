package com.example.ui.screens.customize

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.model.AuthAvailability
import com.example.core.model.ConnectionState
import com.example.core.model.DeviceCard
import com.example.core.model.DeviceCategory
import com.example.core.model.DeviceValidation
import com.example.core.model.PairingState
import com.example.core.model.SecurityState
import com.example.core.model.SensitiveAction
import com.example.core.model.VisualType
import com.example.core.ports.ActionAuthorizer
import com.example.data.repository.WalletRepository
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

data class CustomizeUiState(
  val isEditMode: Boolean = false,
  val isVerifiedHidAdd: Boolean = false,
  val verifiedHostAddress: String? = null,
  val verifiedHostName: String? = null,
  val isLoading: Boolean = false,
  val isSaving: Boolean = false,
  val deviceMissing: Boolean = false,
  val name: String = "",
  val nameError: DeviceValidation.ValidationResult.Reason? = null,
  val category: DeviceCategory = DeviceCategory.LAPTOP,
  val visualType: VisualType = VisualType.VECTOR_ICON,
  val visualValue: String = "laptop",
  val authFeedback: String? = null,
  val savedSuccess: Boolean = false,
  val pendingIdempotencyId: String = UUID.randomUUID().toString(),
) {
  fun toPreviewCard(): DeviceCard =
    DeviceCard(
      id = "preview",
      name = name.trim().ifEmpty { category.label },
      category = category,
      visualType = visualType,
      visualValue = visualValue,
      pairingState = if (isVerifiedHidAdd) PairingState.PAIRED else PairingState.UNPAIRED,
      connectionState = ConnectionState.DISCONNECTED,
      securityState = SecurityState.LOCAL_ONLY,
      authAvailability = AuthAvailability.UNAVAILABLE,
      sortOrder = 0,
      createdAt = 0L,
      updatedAt = 0L,
      lastActivityAt = null,
    )
}

class CustomizeDeviceViewModel(
  private val editingDeviceId: String?,
  private val repository: WalletRepository,
  private val actionAuthorizer: ActionAuthorizer,
  private val savedStateHandle: SavedStateHandle,
  pairedAddress: String? = null,
  pairedName: String? = null,
) : ViewModel() {

  private val resolvedPairedAddress: String? =
    pairedAddress?.takeIf { it.isNotBlank() } ?: savedStateHandle.get<String>(KEY_PAIRED_ADDRESS)
  private val resolvedPairedName: String? =
    sanitizeInitialName(pairedName) ?: savedStateHandle.get<String>(KEY_PAIRED_NAME)
  private val isVerifiedHidAdd: Boolean =
    editingDeviceId.isNullOrBlank() && !resolvedPairedAddress.isNullOrBlank()

  private val saveMutex = Mutex()
  private val _uiState =
    MutableStateFlow(
      CustomizeUiState(
        isEditMode = !editingDeviceId.isNullOrBlank(),
        isVerifiedHidAdd = isVerifiedHidAdd,
        verifiedHostAddress = resolvedPairedAddress,
        verifiedHostName = resolvedPairedName ?: resolvedPairedAddress,
        isLoading = !editingDeviceId.isNullOrBlank(),
        name = savedStateHandle[KEY_NAME] ?: if (isVerifiedHidAdd) resolvedPairedName.orEmpty() else "",
        category =
          runCatching {
              savedStateHandle.get<String>(KEY_CATEGORY)?.let(DeviceCategory::valueOf)
            }
            .getOrNull() ?: DeviceCategory.LAPTOP,
        visualType =
          runCatching { savedStateHandle.get<String>(KEY_VISUAL_TYPE)?.let(VisualType::valueOf) }
            .getOrNull() ?: VisualType.VECTOR_ICON,
        visualValue = savedStateHandle[KEY_VISUAL_VALUE] ?: "laptop",
        pendingIdempotencyId =
          savedStateHandle[KEY_IDEMPOTENCY] ?: UUID.randomUUID().toString().also {
            savedStateHandle[KEY_IDEMPOTENCY] = it
          },
      )
    )
  val uiState: StateFlow<CustomizeUiState> = _uiState.asStateFlow()

  init {
    if (!resolvedPairedAddress.isNullOrBlank()) {
      savedStateHandle[KEY_PAIRED_ADDRESS] = resolvedPairedAddress
    }
    if (!resolvedPairedName.isNullOrBlank()) {
      savedStateHandle[KEY_PAIRED_NAME] = resolvedPairedName
    }
    val hasDraft = savedStateHandle.contains(KEY_NAME)
    if (!editingDeviceId.isNullOrBlank() && !hasDraft) {
      viewModelScope.launch {
        val existing = repository.getDeviceOnce(editingDeviceId)
        if (existing == null) {
          _uiState.update { it.copy(isLoading = false, deviceMissing = true) }
        } else {
          savedStateHandle[KEY_NAME] = existing.name
          savedStateHandle[KEY_CATEGORY] = existing.category.name
          savedStateHandle[KEY_VISUAL_TYPE] = existing.visualType.name
          savedStateHandle[KEY_VISUAL_VALUE] = existing.visualValue
          _uiState.update {
            it.copy(
              isLoading = false,
              name = existing.name,
              category = existing.category,
              visualType = existing.visualType,
              visualValue = existing.visualValue,
            )
          }
        }
      }
    } else if (!editingDeviceId.isNullOrBlank()) {
      _uiState.update { it.copy(isLoading = false) }
    } else if (isVerifiedHidAdd && !hasDraft) {
      savedStateHandle[KEY_NAME] = resolvedPairedName.orEmpty()
      savedStateHandle[KEY_CATEGORY] = DeviceCategory.LAPTOP.name
      savedStateHandle[KEY_VISUAL_TYPE] = VisualType.VECTOR_ICON.name
      savedStateHandle[KEY_VISUAL_VALUE] = "laptop"
    }
  }

  fun onNameChange(value: String) {
    // Cap length softly at input while allowing validation feedback on overlong paste.
    val validation = DeviceValidation.validateName(value)
    val error = (validation as? DeviceValidation.ValidationResult.Invalid)?.reason
    savedStateHandle[KEY_NAME] = value
    _uiState.update { it.copy(name = value, nameError = error) }
  }

  fun onSelectCategory(category: DeviceCategory) {
    savedStateHandle[KEY_CATEGORY] = category.name
    _uiState.update { current ->
      val nextValue =
        if (current.visualType == VisualType.VECTOR_ICON) category.defaultIconKey
        else current.visualValue
      savedStateHandle[KEY_VISUAL_VALUE] = nextValue
      current.copy(category = category, visualValue = nextValue)
    }
  }

  fun onSelectIcon(iconKey: String) {
    savedStateHandle[KEY_VISUAL_TYPE] = VisualType.VECTOR_ICON.name
    savedStateHandle[KEY_VISUAL_VALUE] = iconKey
    val syncedCategory =
      if (isVerifiedHidAdd) {
        when (iconKey) {
          "tower_pc" -> DeviceCategory.DESKTOP_PC
          "laptop" -> DeviceCategory.LAPTOP
          else -> _uiState.value.category
        }
      } else {
        _uiState.value.category
      }
    savedStateHandle[KEY_CATEGORY] = syncedCategory.name
    _uiState.update {
      it.copy(
        category = syncedCategory,
        visualType = VisualType.VECTOR_ICON,
        visualValue = iconKey,
      )
    }
  }

  fun onSelectEmoji(emoji: String) {
    savedStateHandle[KEY_VISUAL_TYPE] = VisualType.EMOJI.name
    savedStateHandle[KEY_VISUAL_VALUE] = emoji
    _uiState.update { it.copy(visualType = VisualType.EMOJI, visualValue = emoji) }
  }

  fun save() {
    val current = _uiState.value
    val validation = DeviceValidation.validateName(current.name)
    if (validation is DeviceValidation.ValidationResult.Invalid) {
      _uiState.update { it.copy(nameError = validation.reason) }
      return
    }
    val sanitizedName = (validation as DeviceValidation.ValidationResult.Valid).sanitized
    if (!saveMutex.tryLock()) return

    viewModelScope.launch {
      _uiState.update { it.copy(isSaving = true, nameError = null, authFeedback = null) }
      try {
        if (editingDeviceId.isNullOrBlank()) {
          // Real action-based biometric gate on ADD_DEVICE commit.
          val authorization = actionAuthorizer.authorize(SensitiveAction.ADD_DEVICE)
          if (!authorization.isPermitted) {
            _uiState.update { it.copy(authFeedback = formatAuthorizationFailure(authorization)) }
            return@launch
          }
          repository.createDevice(
            name = sanitizedName,
            category = current.category,
            visualType = current.visualType,
            visualValue = current.visualValue,
            pairingState = if (isVerifiedHidAdd) PairingState.PAIRED else PairingState.UNPAIRED,
            eventSummary =
              if (isVerifiedHidAdd) "Paired via Bluetooth Classic HID."
              else "Device added locally.",
            idempotencyId = current.pendingIdempotencyId,
            transportAddress = if (isVerifiedHidAdd) resolvedPairedAddress else null,
          )
        } else {
          // Real action-based biometric gate on EDIT_DEVICE commit.
          val authorization = actionAuthorizer.authorize(SensitiveAction.EDIT_DEVICE)
          if (!authorization.isPermitted) {
            _uiState.update { it.copy(authFeedback = formatAuthorizationFailure(authorization)) }
            return@launch
          }
          val updated =
            repository.updateDeviceCustomization(
              deviceId = editingDeviceId,
              name = sanitizedName,
              category = current.category,
              visualType = current.visualType,
              visualValue = current.visualValue,
            )
          if (updated == null) {
            _uiState.update { it.copy(deviceMissing = true) }
            return@launch
          }
        }
        _uiState.update { it.copy(savedSuccess = true) }
      } finally {
        _uiState.update { it.copy(isSaving = false) }
        saveMutex.unlock()
      }
    }
  }

  private fun formatAuthorizationFailure(result: ActionAuthorizer.AuthorizationResult): String =
    when (result) {
      is ActionAuthorizer.AuthorizationResult.Cancelled -> "Cancelled. Changes were not saved."
      is ActionAuthorizer.AuthorizationResult.Lockout -> result.reason
      is ActionAuthorizer.AuthorizationResult.BiometricNotEnrolled -> result.reason
      is ActionAuthorizer.AuthorizationResult.Unavailable -> result.reason
      is ActionAuthorizer.AuthorizationResult.Denied -> result.reason
      else -> "Authorization did not succeed."
    }

  companion object {
    private const val KEY_NAME = "draft_name"
    private const val KEY_CATEGORY = "draft_category"
    private const val KEY_VISUAL_TYPE = "draft_visual_type"
    private const val KEY_VISUAL_VALUE = "draft_visual_value"
    private const val KEY_IDEMPOTENCY = "draft_idempotency_id"
    private const val KEY_PAIRED_ADDRESS = "draft_paired_address"
    private const val KEY_PAIRED_NAME = "draft_paired_name"

    private fun sanitizeInitialName(raw: String?): String? {
      if (raw.isNullOrBlank()) return null
      val cleaned =
        raw.map { if (it.isISOControl()) ' ' else it }
          .joinToString("")
          .trim()
          .replace(Regex("\\s+"), " ")
      return cleaned.take(DeviceValidation.MAX_NAME_LENGTH).ifBlank { null }
    }
  }
}
