package com.example.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.core.model.ThemeMode
import com.example.core.model.WalletSettings
import com.example.sensors.MotionEnvironment
import com.example.ui.components.LiquidGlassIconButton
import com.example.ui.components.LiquidGlassSegmentedControl
import com.example.ui.components.WalletCanvas
import com.example.ui.theme.WalletTheme

@Composable
fun SettingsScreen(
  settings: WalletSettings,
  isProcessing: Boolean,
  feedbackMessage: String?,
  onBack: () -> Unit,
  onSelectTheme: (ThemeMode) -> Unit,
  onToggleMotion: (Boolean) -> Unit,
  onChangeSensitivity: (Float) -> Unit,
  onToggleHaptics: (Boolean) -> Unit,
  onToggleBiometricActionAuth: (Boolean) -> Unit = {},
  onClearHistory: () -> Unit,
  onResetAllData: () -> Unit,
  onDismissFeedback: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = WalletTheme.colors
  val context = LocalContext.current
  val hasSensor = remember(context) { MotionEnvironment.hasOrientationSensor(context) }
  val reducedMotion = remember(context) { MotionEnvironment.isSystemReducedMotionEnabled(context) }

  var showClearHistoryDialog by rememberSaveable { mutableStateOf(false) }
  var showResetDialog by rememberSaveable { mutableStateOf(false) }
  var showDisableBiometricDialog by rememberSaveable { mutableStateOf(false) }

  WalletCanvas(modifier = modifier) {
    Column(
      modifier =
        Modifier.fillMaxSize()
          .widthIn(max = 600.dp)
          .align(Alignment.TopCenter)
          .verticalScroll(rememberScrollState())
          .navigationBarsPadding()
          .padding(bottom = 36.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        LiquidGlassIconButton(
          icon = Icons.AutoMirrored.Rounded.ArrowBack,
          contentDescription = stringResource(R.string.cd_back),
          onClick = onBack,
          modifier = Modifier.testTag("settings_back_button"),
        )
        Text(
          text = stringResource(R.string.settings_title),
          style = MaterialTheme.typography.titleLarge,
          color = colors.textPrimary,
          modifier = Modifier.semantics { heading() },
        )
        Spacer(modifier = Modifier.size(48.dp))
      }

      if (feedbackMessage != null) {
        Row(
          modifier =
            Modifier.fillMaxWidth()
              .background(colors.surfaceElevated)
              .padding(horizontal = 24.dp, vertical = 10.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = feedbackMessage,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textPrimary,
            modifier = Modifier.weight(1f),
          )
          TextButton(onClick = onDismissFeedback) {
            Text(stringResource(R.string.action_close), color = colors.textSecondary)
          }
        }
        HorizontalDivider(color = colors.hairline)
      }

      // Appearance
      SettingsSectionLabel(stringResource(R.string.settings_appearance))
      HorizontalDivider(color = colors.hairline)
      Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Text(
          text = stringResource(R.string.settings_theme_label),
          style = MaterialTheme.typography.bodyLarge,
          color = colors.textPrimary,
        )
        LiquidGlassSegmentedControl(
          options =
            listOf(
              stringResource(R.string.settings_theme_dark),
              stringResource(R.string.settings_theme_light),
            ),
          selectedIndex = if (settings.themeMode == ThemeMode.DARK_TITANIUM) 0 else 1,
          onSelect = { idx ->
            onSelectTheme(if (idx == 0) ThemeMode.DARK_TITANIUM else ThemeMode.LIGHT_METALLIC)
          },
          optionTestTags = listOf("settings_theme_dark_chip", "settings_theme_light_chip"),
          modifier = Modifier.fillMaxWidth(),
        )
      }
      HorizontalDivider(color = colors.hairline)

      // Motion & Haptics
      SettingsSectionLabel(stringResource(R.string.settings_interaction))
      HorizontalDivider(color = colors.hairline)
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
          Text(
            text = stringResource(R.string.settings_motion_label),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.textPrimary,
          )
          Text(
            text =
              when {
                !hasSensor -> stringResource(R.string.settings_motion_no_sensor)
                reducedMotion -> stringResource(R.string.settings_motion_system_off)
                else -> stringResource(R.string.settings_motion_desc)
              },
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
          )
        }
        Switch(
          checked = settings.motionEnabled,
          onCheckedChange = onToggleMotion,
          colors =
            SwitchDefaults.colors(
              checkedThumbColor = colors.canvas,
              checkedTrackColor = colors.textPrimary,
            ),
          modifier = Modifier.testTag("settings_motion_switch"),
        )
      }
      HorizontalDivider(color = colors.hairline, modifier = Modifier.padding(horizontal = 24.dp))
      val sliderEnabled = settings.motionEnabled && hasSensor && !reducedMotion
      Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
          Text(
            text = stringResource(R.string.settings_sensitivity_label),
            style = MaterialTheme.typography.bodyMedium,
            color = if (sliderEnabled) colors.textPrimary else colors.textSecondary.copy(alpha = 0.5f),
          )
          Text(
            text =
              when {
                settings.tiltSensitivity < 0.45f -> "Low"
                settings.tiltSensitivity < 0.80f -> "Medium"
                else -> "High"
              },
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
          )
        }
        Slider(
          value = settings.tiltSensitivity,
          onValueChange = onChangeSensitivity,
          valueRange = 0.25f..1.0f,
          enabled = sliderEnabled,
          colors =
            SliderDefaults.colors(
              thumbColor = colors.textPrimary,
              activeTrackColor = colors.textPrimary,
              inactiveTrackColor = colors.hairlineStrong,
            ),
          modifier = Modifier.testTag("settings_sensitivity_slider"),
        )
      }
      HorizontalDivider(color = colors.hairline, modifier = Modifier.padding(horizontal = 24.dp))
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = stringResource(R.string.settings_haptics_label),
          style = MaterialTheme.typography.bodyLarge,
          color = colors.textPrimary,
        )
        Switch(
          checked = settings.hapticsEnabled,
          onCheckedChange = onToggleHaptics,
          colors =
            SwitchDefaults.colors(
              checkedThumbColor = colors.canvas,
              checkedTrackColor = colors.textPrimary,
            ),
          modifier = Modifier.testTag("settings_haptics_switch"),
        )
      }
      HorizontalDivider(color = colors.hairline)

      // Security (action-based only — never locks app launch)
      SettingsSectionLabel(stringResource(R.string.settings_security))
      HorizontalDivider(color = colors.hairline)
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
          Text(
            text = stringResource(R.string.settings_biometric_action_label),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.textPrimary,
          )
          Text(
            text = stringResource(R.string.settings_biometric_action_desc),
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
          )
        }
        Switch(
          checked = settings.biometricActionAuthEnabled,
          onCheckedChange = { enabled ->
            if (!enabled && settings.biometricActionAuthEnabled) {
              showDisableBiometricDialog = true
            } else {
              onToggleBiometricActionAuth(true)
            }
          },
          colors =
            SwitchDefaults.colors(
              checkedThumbColor = colors.canvas,
              checkedTrackColor = colors.textPrimary,
            ),
          modifier = Modifier.testTag("settings_biometric_action_switch"),
        )
      }
      if (!settings.biometricActionAuthEnabled) {
        Text(
          text = stringResource(R.string.settings_biometric_disabled_warning),
          style = MaterialTheme.typography.bodySmall,
          color = colors.statusError,
          modifier =
            Modifier.fillMaxWidth()
              .padding(start = 24.dp, end = 24.dp, bottom = 12.dp)
              .testTag("settings_biometric_disabled_warning"),
        )
      }
      HorizontalDivider(color = colors.hairline)

      // Data
      SettingsSectionLabel(stringResource(R.string.settings_data_privacy))
      HorizontalDivider(color = colors.hairline)
      ActionListRow(
        title = stringResource(R.string.settings_clear_history_title),
        subtitle = stringResource(R.string.settings_clear_history_desc),
        enabled = !isProcessing,
        onClick = { showClearHistoryDialog = true },
        testTag = "settings_clear_history_row",
      )
      HorizontalDivider(color = colors.hairline, modifier = Modifier.padding(horizontal = 24.dp))
      ActionListRow(
        title = stringResource(R.string.settings_reset_demo_title),
        subtitle = stringResource(R.string.settings_reset_demo_desc),
        titleColor = colors.statusError,
        enabled = !isProcessing,
        onClick = { showResetDialog = true },
        testTag = "settings_reset_demo_row",
      )
      HorizontalDivider(color = colors.hairline)

      // About
      SettingsSectionLabel(stringResource(R.string.settings_about))
      HorizontalDivider(color = colors.hairline)
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          stringResource(R.string.settings_version_label),
          style = MaterialTheme.typography.bodyLarge,
          color = colors.textPrimary,
        )
        Text(
          text = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
          style = MaterialTheme.typography.bodyMedium,
          color = colors.textSecondary,
        )
      }
      HorizontalDivider(color = colors.hairline)
    }
  }

  if (showClearHistoryDialog) {
    AlertDialog(
      onDismissRequest = { showClearHistoryDialog = false },
      containerColor = colors.surfaceElevated,
      titleContentColor = colors.textPrimary,
      textContentColor = colors.textSecondary,
      title = { Text(stringResource(R.string.history_clear_title)) },
      text = { Text(stringResource(R.string.history_clear_body)) },
      confirmButton = {
        TextButton(
          onClick = {
            showClearHistoryDialog = false
            onClearHistory()
          },
          modifier = Modifier.testTag("settings_confirm_clear_history"),
        ) {
          Text(stringResource(R.string.history_clear), color = colors.statusError)
        }
      },
      dismissButton = {
        TextButton(onClick = { showClearHistoryDialog = false }) {
          Text(stringResource(R.string.action_cancel), color = colors.textPrimary)
        }
      },
    )
  }

  if (showResetDialog) {
    AlertDialog(
      onDismissRequest = { showResetDialog = false },
      containerColor = colors.surfaceElevated,
      titleContentColor = colors.textPrimary,
      textContentColor = colors.textSecondary,
      title = { Text(stringResource(R.string.settings_reset_confirm_title)) },
      text = { Text(stringResource(R.string.settings_reset_confirm_body)) },
      confirmButton = {
        TextButton(
          onClick = {
            showResetDialog = false
            onResetAllData()
          },
          modifier = Modifier.testTag("settings_confirm_reset_demo"),
        ) {
          Text(stringResource(R.string.settings_reset_confirm_button), color = colors.statusError)
        }
      },
      dismissButton = {
        TextButton(onClick = { showResetDialog = false }) {
          Text(stringResource(R.string.action_cancel), color = colors.textPrimary)
        }
      },
    )
  }

  if (showDisableBiometricDialog) {
    AlertDialog(
      onDismissRequest = { showDisableBiometricDialog = false },
      containerColor = colors.surfaceElevated,
      titleContentColor = colors.textPrimary,
      textContentColor = colors.textSecondary,
      title = { Text(stringResource(R.string.settings_biometric_disable_title)) },
      text = { Text(stringResource(R.string.settings_biometric_disable_body)) },
      confirmButton = {
        TextButton(
          onClick = {
            showDisableBiometricDialog = false
            onToggleBiometricActionAuth(false)
          },
          modifier = Modifier.testTag("settings_confirm_disable_biometric"),
        ) {
          Text(stringResource(R.string.settings_biometric_disable_confirm), color = colors.statusError)
        }
      },
      dismissButton = {
        TextButton(onClick = { showDisableBiometricDialog = false }) {
          Text(stringResource(R.string.action_cancel), color = colors.textPrimary)
        }
      },
    )
  }
}

@Composable
private fun SettingsSectionLabel(label: String) {
  Text(
    text = label.uppercase(),
    style = MaterialTheme.typography.labelSmall,
    color = WalletTheme.colors.textSecondary,
    modifier = Modifier.padding(start = 24.dp, top = 26.dp, bottom = 8.dp),
  )
}

@Composable
private fun ActionListRow(
  title: String,
  subtitle: String,
  enabled: Boolean,
  onClick: () -> Unit,
  testTag: String,
  titleColor: Color = WalletTheme.colors.textPrimary,
) {
  Column(
    modifier =
      Modifier.fillMaxWidth()
        .heightIn(min = 48.dp)
        .clickable(enabled = enabled, onClick = onClick)
        .padding(horizontal = 24.dp, vertical = 15.dp)
        .testTag(testTag),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    Text(
      text = title,
      style = MaterialTheme.typography.bodyLarge,
      color = if (enabled) titleColor else WalletTheme.colors.textSecondary.copy(alpha = 0.5f),
    )
    Text(
      text = subtitle,
      style = MaterialTheme.typography.bodySmall,
      color = WalletTheme.colors.textSecondary,
    )
  }
}
