package com.example.ui.screens.security

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.components.WalletCanvas
import com.example.ui.theme.WalletTheme

@Composable
fun SecurityScreen(
  uiState: SecuritySummaryState,
  onOpenHistory: () -> Unit,
  onOpenSettings: () -> Unit,
  onOpenHidProbe: () -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val colors = WalletTheme.colors

  WalletCanvas(modifier = modifier) {
    Column(
      modifier =
        Modifier.fillMaxSize()
          .widthIn(max = 600.dp)
          .align(Alignment.TopCenter)
          .verticalScroll(rememberScrollState())
          .navigationBarsPadding()
          .padding(bottom = 112.dp),
    ) {
      Text(
        text = stringResource(R.string.security_title),
        style = MaterialTheme.typography.headlineMedium,
        color = colors.textPrimary,
        modifier =
          Modifier.padding(start = 24.dp, end = 24.dp, top = 18.dp, bottom = 18.dp)
            .semantics { heading() },
      )

      HorizontalDivider(color = colors.hairline)

      SecurityRow(
        label = stringResource(R.string.security_devices_label),
        value = if (uiState.totalDevices == 0) "None" else "${uiState.totalDevices}",
      )
      HorizontalDivider(color = colors.hairline, modifier = Modifier.padding(horizontal = 24.dp))
      SecurityRow(
        label = stringResource(R.string.security_paired_label),
        value = "${uiState.pairedDevices}",
      )
      HorizontalDivider(color = colors.hairline, modifier = Modifier.padding(horizontal = 24.dp))
      SecurityRow(
        label = stringResource(R.string.security_auth_label),
        value = uiState.bleStatus.displayLabel,
      )
      HorizontalDivider(color = colors.hairline, modifier = Modifier.padding(horizontal = 24.dp))
      SecurityRow(
        label = stringResource(R.string.security_biometric_label),
        value = uiState.biometricStatus.displayLabel,
      )
      HorizontalDivider(color = colors.hairline, modifier = Modifier.padding(horizontal = 24.dp))
      SecurityRow(
        label = stringResource(R.string.security_key_label),
        value = uiState.vaultLevel.displayLabel,
      )
      HorizontalDivider(color = colors.hairline, modifier = Modifier.padding(horizontal = 24.dp))
      SecurityRow(
        label = stringResource(R.string.security_provisioned_keys_label),
        value = if (uiState.provisionedKeys == 0) "None" else "${uiState.provisionedKeys}",
      )
      HorizontalDivider(color = colors.hairline, modifier = Modifier.padding(horizontal = 24.dp))
      SecurityRow(
        label = stringResource(R.string.security_storage_label),
        value = stringResource(R.string.security_storage_value),
      )

      HorizontalDivider(color = colors.hairline)
      Spacer(modifier = Modifier.height(24.dp))

      HorizontalDivider(color = colors.hairline)
      SecurityLinkRow(
        label = stringResource(R.string.security_hid_probe_link),
        subtitle = stringResource(R.string.security_hid_probe_subtitle),
        onClick = onOpenHidProbe,
        testTag = "security_open_hid_probe_button",
      )
      HorizontalDivider(color = colors.hairline, modifier = Modifier.padding(horizontal = 24.dp))
      SecurityLinkRow(
        label = stringResource(R.string.security_history_link),
        onClick = onOpenHistory,
        testTag = "security_open_history_button",
      )
      HorizontalDivider(color = colors.hairline, modifier = Modifier.padding(horizontal = 24.dp))
      SecurityLinkRow(
        label = stringResource(R.string.security_settings_link),
        onClick = onOpenSettings,
        testTag = "security_open_settings_button",
      )
      HorizontalDivider(color = colors.hairline)
    }
  }
}

@Composable
private fun SecurityRow(label: String, value: String) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 17.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodyMedium,
      color = WalletTheme.colors.textSecondary,
      modifier = Modifier.weight(1f),
    )
    Text(
      text = value,
      style = MaterialTheme.typography.bodyMedium,
      color = WalletTheme.colors.textPrimary,
      textAlign = TextAlign.End,
    )
  }
}

@Composable
private fun SecurityLinkRow(
  label: String,
  onClick: () -> Unit,
  testTag: String,
  subtitle: String? = null,
) {
  val colors = WalletTheme.colors
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .heightIn(min = 48.dp)
        .clickable(onClick = onClick)
        .padding(horizontal = 24.dp, vertical = 16.dp)
        .testTag(testTag),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
      Text(
        text = label,
        style = MaterialTheme.typography.bodyLarge,
        color = colors.textPrimary,
      )
      if (subtitle != null) {
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )
      }
    }
    Icon(
      imageVector = Icons.Rounded.ChevronRight,
      contentDescription = null,
      tint = colors.textSecondary,
      modifier = Modifier.size(20.dp),
    )
  }
}
