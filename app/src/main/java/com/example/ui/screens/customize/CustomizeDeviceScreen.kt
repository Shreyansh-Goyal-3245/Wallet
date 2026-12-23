package com.example.ui.screens.customize

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.core.model.DeviceCategory
import com.example.core.model.DeviceIconCatalog
import com.example.core.model.DeviceValidation
import com.example.core.model.VisualType
import com.example.sensors.TiltState
import com.example.ui.components.LiquidGlassIconButton
import com.example.ui.components.LiquidGlassSurface
import com.example.ui.components.MetallicDeviceCard
import com.example.ui.components.PrimaryActionButton
import com.example.ui.components.SecondaryActionButton
import com.example.ui.components.StatusDotLabel
import com.example.ui.components.WalletCanvas
import com.example.ui.components.deviceIconForKey
import com.example.ui.theme.WalletTheme

@Composable
fun CustomizeDeviceScreen(
  uiState: CustomizeUiState,
  onBack: () -> Unit,
  onNameChange: (String) -> Unit,
  onSelectCategory: (DeviceCategory) -> Unit,
  onSelectIcon: (String) -> Unit,
  onSelectEmoji: (String) -> Unit,
  onSave: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = WalletTheme.colors

  LaunchedEffect(uiState.savedSuccess) {
    if (uiState.savedSuccess) onBack()
  }

  val errorMessage =
    when (uiState.nameError) {
      DeviceValidation.ValidationResult.Reason.EMPTY ->
        stringResource(R.string.customize_error_empty)
      DeviceValidation.ValidationResult.Reason.TOO_LONG ->
        stringResource(R.string.customize_error_too_long, DeviceValidation.MAX_NAME_LENGTH)
      DeviceValidation.ValidationResult.Reason.CONTROL_CHARACTERS ->
        stringResource(R.string.customize_error_invalid)
      null -> null
    }

  WalletCanvas(modifier = modifier) {
    Column(
      modifier =
        Modifier.fillMaxSize()
          .widthIn(max = 600.dp)
          .align(Alignment.TopCenter)
          .navigationBarsPadding()
          .imePadding()
          .verticalScroll(rememberScrollState())
          .padding(bottom = 28.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        LiquidGlassIconButton(
          icon = Icons.AutoMirrored.Rounded.ArrowBack,
          contentDescription = stringResource(R.string.cd_back),
          onClick = onBack,
          modifier = Modifier.testTag("customize_back_button"),
        )
        Text(
          text =
            if (uiState.isEditMode) stringResource(R.string.customize_title_edit)
            else stringResource(R.string.customize_title_add),
          style = MaterialTheme.typography.titleLarge,
          color = colors.textPrimary,
          modifier = Modifier.semantics { heading() },
        )
        Spacer(modifier = Modifier.size(48.dp))
      }

      when {
        uiState.isLoading -> {
          Box(modifier = Modifier.fillMaxWidth().height(240.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
              color = colors.textSecondary,
              strokeWidth = 2.dp,
              modifier = Modifier.size(28.dp),
            )
          }
        }
        uiState.deviceMissing -> {
          Column(
            modifier = Modifier.fillMaxWidth().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Text(
              text = stringResource(R.string.details_missing_title),
              style = MaterialTheme.typography.titleLarge,
              color = colors.textPrimary,
            )
            Text(
              text = stringResource(R.string.details_missing_body),
              style = MaterialTheme.typography.bodyMedium,
              color = colors.textSecondary,
              textAlign = TextAlign.Center,
            )
            SecondaryActionButton(
              text = stringResource(R.string.details_back_home),
              onClick = onBack,
            )
          }
        }
        else -> {
          Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
          ) {
            if (uiState.isVerifiedHidAdd && !uiState.verifiedHostName.isNullOrBlank()) {
              LiquidGlassSurface(
                cornerRadius = 16.dp,
                elevation = 4.dp,
                modifier = Modifier.fillMaxWidth().testTag("customize_hid_verified_banner"),
              ) {
                Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                  StatusDotLabel(
                    label =
                      stringResource(
                        R.string.pairing_hid_verified_banner,
                        uiState.verifiedHostName,
                      ),
                    dotColor = colors.statusPositive,
                    textColor = colors.textPrimary,
                  )
                }
              }
            }

            MetallicDeviceCard(
              device = uiState.toPreviewCard(),
              tiltProvider = { TiltState() },
              onClick = {},
              onLongClick = {},
              interactive = false,
              compactPreview = true,
            )

            // Name
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
              Text(
                text = stringResource(R.string.customize_name_label),
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
              )
              OutlinedTextField(
                value = uiState.name,
                onValueChange = onNameChange,
                singleLine = true,
                isError = errorMessage != null,
                placeholder = { Text(stringResource(R.string.customize_name_placeholder)) },
                supportingText = {
                  Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                      text = errorMessage ?: "",
                      color = colors.statusError,
                      modifier = Modifier.weight(1f),
                    )
                    Text(
                      text = "${uiState.name.trim().length}/${DeviceValidation.MAX_NAME_LENGTH}",
                      style = MaterialTheme.typography.labelSmall,
                      color =
                        if (uiState.name.trim().length > DeviceValidation.MAX_NAME_LENGTH) {
                          colors.statusError
                        } else {
                          colors.textSecondary
                        },
                    )
                  }
                },
                trailingIcon = {
                  if (uiState.name.isNotEmpty()) {
                    IconButton(
                      onClick = { onNameChange("") },
                      modifier = Modifier.testTag("customize_clear_name_button"),
                    ) {
                      Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.cd_clear_text),
                        tint = colors.textSecondary,
                      )
                    }
                  }
                },
                shape = RoundedCornerShape(12.dp),
                colors =
                  OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = colors.textPrimary,
                    unfocusedBorderColor = colors.hairlineStrong,
                    errorBorderColor = colors.statusError,
                    focusedContainerColor = colors.surfaceElevated,
                    unfocusedContainerColor = colors.surfaceElevated,
                    focusedTextColor = colors.textPrimary,
                    unfocusedTextColor = colors.textPrimary,
                  ),
                modifier = Modifier.fillMaxWidth().testTag("customize_name_input"),
              )
            }

            // Category (Windows PC focused when coming from verified HID pairing)
            if (!uiState.isVerifiedHidAdd) {
              Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                  text = stringResource(R.string.customize_category_label),
                  style = MaterialTheme.typography.titleSmall,
                  color = colors.textPrimary,
                )
                Row(
                  modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  DeviceCategory.entries.forEach { category ->
                    val selected = category == uiState.category
                    FilterChip(
                      selected = selected,
                      onClick = { onSelectCategory(category) },
                      label = { Text(category.label) },
                      colors =
                        FilterChipDefaults.filterChipColors(
                          containerColor = colors.canvas,
                          labelColor = colors.textSecondary,
                          selectedContainerColor = colors.primaryButtonBg,
                          selectedLabelColor = colors.primaryButtonFg,
                        ),
                      border =
                        BorderStroke(1.dp, if (selected) colors.primaryButtonBg else colors.hairline),
                      modifier = Modifier.testTag("category_chip_${category.name}"),
                    )
                  }
                }
              }
            }

            // Icons
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = stringResource(R.string.customize_icon_label),
                  style = MaterialTheme.typography.titleSmall,
                  color = colors.textPrimary,
                )
                if (uiState.visualType == VisualType.EMOJI) {
                  TextButton(onClick = { onSelectIcon(uiState.category.defaultIconKey) }) {
                    Text(stringResource(R.string.customize_use_icon), color = colors.textSecondary)
                  }
                }
              }
              val iconOptions =
                if (uiState.isVerifiedHidAdd) {
                  DeviceIconCatalog.defaultIcons.filter { it.key == "laptop" || it.key == "tower_pc" }
                } else {
                  DeviceIconCatalog.defaultIcons
                }
              iconOptions.chunked(if (uiState.isVerifiedHidAdd) 2 else 4).forEach { rowItems ->
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  rowItems.forEach { option ->
                    val selected =
                      uiState.visualType == VisualType.VECTOR_ICON &&
                        uiState.visualValue == option.key
                    Column(
                      horizontalAlignment = Alignment.CenterHorizontally,
                      verticalArrangement = Arrangement.Center,
                      modifier =
                        Modifier.weight(1f)
                          .height(62.dp)
                          .clip(RoundedCornerShape(12.dp))
                          .background(
                            if (selected) colors.primaryButtonBg else colors.surfaceElevated
                          )
                          .border(
                            1.dp,
                            if (selected) colors.primaryButtonBg else colors.hairline,
                            RoundedCornerShape(12.dp),
                          )
                          .clickable { onSelectIcon(option.key) }
                          .testTag("icon_option_${option.key}"),
                    ) {
                      Icon(
                        imageVector = deviceIconForKey(option.key),
                        contentDescription = option.label,
                        tint = if (selected) colors.primaryButtonFg else colors.textPrimary,
                        modifier = Modifier.size(20.dp),
                      )
                      Spacer(modifier = Modifier.height(3.dp))
                      Text(
                        text = option.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) colors.primaryButtonFg else colors.textSecondary,
                        maxLines = 1,
                      )
                    }
                  }
                }
              }
            }

            // Emoji row
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Text(
                text = stringResource(R.string.customize_emoji_label),
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
              )
              Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                DeviceIconCatalog.defaultEmojis.forEach { emoji ->
                  val selected =
                    uiState.visualType == VisualType.EMOJI && uiState.visualValue == emoji
                  Box(
                    modifier =
                      Modifier.size(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                          if (selected) colors.primaryButtonBg else colors.surfaceElevated
                        )
                        .border(
                          1.dp,
                          if (selected) colors.primaryButtonBg else colors.hairline,
                          RoundedCornerShape(12.dp),
                        )
                        .clickable { onSelectEmoji(emoji) }
                        .testTag("emoji_option_$emoji"),
                    contentAlignment = Alignment.Center,
                  ) {
                    Text(text = emoji, fontSize = 21.sp)
                  }
                }
              }
            }

            Spacer(modifier = Modifier.height(4.dp))
            if (uiState.authFeedback != null) {
              Text(
                text = uiState.authFeedback,
                style = MaterialTheme.typography.bodySmall,
                color = colors.statusError,
                modifier = Modifier.fillMaxWidth().testTag("customize_auth_feedback"),
              )
            }
            PrimaryActionButton(
              text = if (uiState.isSaving) "Saving…" else stringResource(R.string.action_save),
              enabled = !uiState.isSaving && errorMessage == null && uiState.name.trim().isNotEmpty(),
              onClick = onSave,
              modifier = Modifier.fillMaxWidth().testTag("customize_save_button"),
            )
          }
        }
      }
    }
  }
}
