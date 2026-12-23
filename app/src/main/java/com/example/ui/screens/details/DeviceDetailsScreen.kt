package com.example.ui.screens.details

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.model.PairingState
import com.example.ui.components.DeviceIconBadge
import com.example.ui.components.LiquidGlassIconButton
import com.example.ui.components.LiquidGlassSurface
import com.example.ui.components.PrimaryActionButton
import com.example.ui.components.SecondaryActionButton
import com.example.ui.components.WalletCanvas
import com.example.ui.theme.WalletTheme
import java.text.DateFormat
import java.util.Date

@Composable
fun DeviceDetailsScreen(
  uiState: DetailsUiState,
  deleted: Boolean,
  isBusy: Boolean,
  feedbackMessage: String? = null,
  isLiveConnected: Boolean = false,
  onBack: () -> Unit,
  onOpenCustomize: (String) -> Unit,
  onOpenAuthenticate: (String) -> Unit,
  onConfirmRemove: () -> Unit,
  onOpenHidProbe: () -> Unit = {},
  onReconnect: ((address: String, name: String) -> Unit)? = null,
  onDismissFeedback: () -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val colors = WalletTheme.colors
  var showMenu by rememberSaveable { mutableStateOf(false) }
  var showDeleteDialog by rememberSaveable { mutableStateOf(false) }
  var showSpecsDialog by rememberSaveable { mutableStateOf(false) }

  LaunchedEffect(deleted) {
    if (deleted) onBack()
  }

  WalletCanvas(modifier = modifier) {
    Column(
      modifier =
        Modifier.fillMaxSize()
          .widthIn(max = 600.dp)
          .align(Alignment.TopCenter)
          .verticalScroll(rememberScrollState())
          .navigationBarsPadding()
          .padding(bottom = 32.dp),
    ) {
      // Top bar with Liquid Glass circular controls
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        LiquidGlassIconButton(
          icon = Icons.AutoMirrored.Rounded.ArrowBack,
          contentDescription = stringResource(R.string.cd_back),
          onClick = onBack,
          modifier = Modifier.testTag("details_back_button"),
        )
        Box {
          LiquidGlassIconButton(
            icon = Icons.Rounded.MoreVert,
            contentDescription = stringResource(R.string.cd_more_options),
            onClick = { showMenu = true },
            enabled = uiState is DetailsUiState.Ready,
            modifier = Modifier.testTag("details_overflow_button"),
          )
          DropdownMenu(
            expanded = showMenu,
            onDismissRequest = { showMenu = false },
            containerColor = colors.surfaceElevated,
          ) {
            val device = (uiState as? DetailsUiState.Ready)?.device
            if (device != null) {
              DropdownMenuItem(
                text = { Text(stringResource(R.string.action_customize)) },
                onClick = {
                  showMenu = false
                  onOpenCustomize(device.id)
                },
              )
              DropdownMenuItem(
                text = { Text(stringResource(R.string.action_delete), color = colors.statusError) },
                onClick = {
                  showMenu = false
                  showDeleteDialog = true
                },
              )
            }
          }
        }
      }

      when (uiState) {
        DetailsUiState.Loading -> {
          Box(modifier = Modifier.fillMaxWidth().height(260.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
              color = colors.textSecondary,
              strokeWidth = 2.dp,
              modifier = Modifier.size(28.dp),
            )
          }
        }

        DetailsUiState.Missing -> {
          Column(
            modifier =
              Modifier.fillMaxWidth()
                .padding(horizontal = 32.dp, vertical = 64.dp)
                .testTag("details_missing_panel"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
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
            Spacer(modifier = Modifier.height(12.dp))
            SecondaryActionButton(
              text = stringResource(R.string.details_back_home),
              onClick = onBack,
              modifier = Modifier.testTag("details_missing_back_button"),
            )
          }
        }

        is DetailsUiState.Ready -> {
          val device = uiState.device

          Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
              DeviceIconBadge(
                visualType = device.visualType,
                visualValue = device.visualValue,
                contentDescription = device.category.label,
                size = 58.dp,
              )
              Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                  text = device.name,
                  style = MaterialTheme.typography.headlineMedium,
                  color = colors.textPrimary,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.semantics { heading() },
                )
                Text(
                  text = device.category.label,
                  style = MaterialTheme.typography.bodyMedium,
                  color = colors.textSecondary,
                )
              }
            }

            PrimaryActionButton(
              text = stringResource(R.string.details_authenticate),
              leadingIcon = Icons.Rounded.Lock,
              enabled = !isBusy,
              onClick = { onOpenAuthenticate(device.id) },
              modifier = Modifier.fillMaxWidth().testTag("details_authenticate_button"),
            )
            val savedAddress = device.transportAddressReserved
            if (device.pairingState == PairingState.PAIRED &&
              !isLiveConnected &&
              !savedAddress.isNullOrBlank() &&
              onReconnect != null
            ) {
              SecondaryActionButton(
                text = stringResource(R.string.pairing_action_reconnect),
                leadingIcon = Icons.Rounded.Bluetooth,
                enabled = !isBusy,
                onClick = { onReconnect(savedAddress, device.name) },
                modifier = Modifier.fillMaxWidth().testTag("details_reconnect_button"),
              )
            }
            if (feedbackMessage != null) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text(
                  text = feedbackMessage,
                  style = MaterialTheme.typography.bodySmall,
                  color = colors.statusError,
                  modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDismissFeedback) {
                  Text(stringResource(R.string.action_close), color = colors.textSecondary)
                }
              }
            }
          }

          Spacer(modifier = Modifier.height(10.dp))
          HorizontalDivider(color = colors.hairline)

          val liveStatusLabel =
            when {
              isLiveConnected -> "Connected"
              device.pairingState == PairingState.PAIRED -> "Disconnected"
              else -> "Not paired"
            }
          val liveStatusColor =
            when {
              isLiveConnected -> colors.statusPositive
              else -> colors.textPrimary
            }

          // Flat hairline-divided honest status rows
          DetailKeyValueRow(
            label = stringResource(R.string.details_connection_status),
            value = liveStatusLabel,
            valueColor = liveStatusColor,
          )
          HorizontalDivider(color = colors.hairline, modifier = Modifier.padding(horizontal = 24.dp))
          DetailKeyValueRow(
            label = stringResource(R.string.details_pairing_status),
            value = device.pairingState.displayLabel,
          )
          HorizontalDivider(color = colors.hairline, modifier = Modifier.padding(horizontal = 24.dp))
          DetailKeyValueRow(
            label = stringResource(R.string.details_security_status),
            value = device.securityState.displayLabel,
          )
          HorizontalDivider(color = colors.hairline, modifier = Modifier.padding(horizontal = 24.dp))
          DetailKeyValueRow(
            label = stringResource(R.string.details_auth_availability),
            value = device.authAvailability.displayLabel,
          )
          HorizontalDivider(color = colors.hairline, modifier = Modifier.padding(horizontal = 24.dp))
          DetailKeyValueRow(
            label = stringResource(R.string.details_last_activity),
            value = formatTimestamp(device.lastActivityAt),
          )
          HorizontalDivider(color = colors.hairline)

          Spacer(modifier = Modifier.height(22.dp))

          // Sculpted Liquid Glass action tiles
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            GlassActionTile(
              icon = Icons.Rounded.Edit,
              label = stringResource(R.string.action_customize),
              onClick = { onOpenCustomize(device.id) },
              testTag = "details_rename_button",
              modifier = Modifier.weight(1f),
            )
            GlassActionTile(
              icon = Icons.Rounded.Info,
              label = stringResource(R.string.action_details),
              onClick = { showSpecsDialog = true },
              testTag = "details_specs_button",
              modifier = Modifier.weight(1f),
            )
            GlassActionTile(
              icon = Icons.Rounded.DeleteOutline,
              label = stringResource(R.string.action_remove),
              tint = colors.statusError,
              enabled = !isBusy,
              onClick = { showDeleteDialog = true },
              testTag = "details_remove_button",
              modifier = Modifier.weight(1f),
            )
          }

          Spacer(modifier = Modifier.height(14.dp))
          SecondaryActionButton(
            text = stringResource(R.string.hid_probe_details_link),
            onClick = onOpenHidProbe,
            modifier =
              Modifier.fillMaxWidth()
                .padding(horizontal = 20.dp)
                .testTag("details_hid_probe_button"),
          )

          if (showDeleteDialog) {
            AlertDialog(
              onDismissRequest = { showDeleteDialog = false },
              containerColor = colors.surfaceElevated,
              titleContentColor = colors.textPrimary,
              textContentColor = colors.textSecondary,
              title = { Text(stringResource(R.string.details_remove_confirm_title, device.name)) },
              text = { Text(stringResource(R.string.details_remove_confirm_body)) },
              confirmButton = {
                TextButton(
                  onClick = {
                    showDeleteDialog = false
                    onConfirmRemove()
                  },
                  modifier = Modifier.testTag("details_confirm_delete_button"),
                ) {
                  Text(stringResource(R.string.action_delete), color = colors.statusError)
                }
              },
              dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                  Text(stringResource(R.string.action_cancel), color = colors.textPrimary)
                }
              },
            )
          }

          if (showSpecsDialog) {
            AlertDialog(
              onDismissRequest = { showSpecsDialog = false },
              containerColor = colors.surfaceElevated,
              titleContentColor = colors.textPrimary,
              textContentColor = colors.textSecondary,
              title = { Text(stringResource(R.string.details_specs_title)) },
              text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                  Text("Category: ${device.category.label}")
                  Text("Icon: ${device.visualValue}")
                  Text("Security: ${device.securityState.displayLabel}")
                  val keyInfo = uiState.keyInfo
                  if (keyInfo != null) {
                    Text("Key algorithm: ${keyInfo.algorithm}")
                    Text("Key check code: ${keyInfo.shortVerificationCode}")
                    Text("Key protection: ${keyInfo.securityLevel.displayLabel}")
                  } else {
                    Text("Keystore key: Not provisioned")
                  }
                  Text("Created: ${formatTimestamp(device.createdAt)}")
                  Text("Updated: ${formatTimestamp(device.updatedAt)}")
                }
              },
              confirmButton = {
                TextButton(onClick = { showSpecsDialog = false }) {
                  Text(stringResource(R.string.action_close), color = colors.textPrimary)
                }
              },
            )
          }
        }
      }
    }
  }
}

@Composable
private fun DetailKeyValueRow(
  label: String,
  value: String,
  valueColor: Color = WalletTheme.colors.textPrimary,
) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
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
      color = valueColor,
      textAlign = TextAlign.End,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun GlassActionTile(
  icon: ImageVector,
  label: String,
  modifier: Modifier = Modifier,
  tint: Color = WalletTheme.colors.textPrimary,
  enabled: Boolean = true,
  onClick: () -> Unit,
  testTag: String,
) {
  val colors = WalletTheme.colors
  LiquidGlassSurface(
    modifier =
      modifier
        .heightIn(min = 68.dp)
        .clickable(enabled = enabled, onClick = onClick)
        .testTag(testTag),
    cornerRadius = 18.dp,
    elevation = 6.dp,
    refractionOffsetFraction = 0.4f,
  ) {
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center,
      modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp, horizontal = 8.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = label,
        tint = if (enabled) tint else colors.textSecondary.copy(alpha = 0.4f),
        modifier = Modifier.size(20.dp),
      )
      Spacer(modifier = Modifier.height(6.dp))
      Text(
        text = label,
        style = MaterialTheme.typography.bodySmall,
        color = if (enabled) tint else colors.textSecondary.copy(alpha = 0.4f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

fun formatTimestamp(epochMs: Long?): String {
  if (epochMs == null) return "Never"
  return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(epochMs))
}
