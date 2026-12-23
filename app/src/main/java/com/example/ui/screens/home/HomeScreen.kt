package com.example.ui.screens.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.model.DeviceCard
import com.example.core.model.WalletSettings
import com.example.sensors.rememberDeviceTiltState
import com.example.ui.components.LiquidGlassIconButton
import com.example.ui.components.LiquidGlassSurface
import com.example.ui.components.MetallicDeviceCard
import com.example.ui.components.PrimaryActionButton
import com.example.ui.components.SecondaryActionButton
import com.example.ui.components.WalletCanvas
import com.example.ui.components.deviceIconForKey
import com.example.ui.theme.WalletTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
  uiState: HomeUiState,
  isMutating: Boolean,
  settings: WalletSettings,
  onRetry: () -> Unit,
  onOpenSettings: () -> Unit,
  onOpenAdd: () -> Unit,
  onOpenDetails: (String) -> Unit,
  onOpenCustomize: (String) -> Unit,
  onOpenAuthenticate: (DeviceCard) -> Unit,
  onMoveUp: (String) -> Unit,
  onMoveDown: (String) -> Unit,
  onRemoveDevice: (String, String) -> Unit,
  connectedHostAddress: String? = null,
  modifier: Modifier = Modifier,
) {
  val colors = WalletTheme.colors
  val haptics = LocalHapticFeedback.current
  val devices = (uiState as? HomeUiState.Ready)?.devices.orEmpty()
  val tiltState =
    rememberDeviceTiltState(
      enabled = settings.motionEnabled && devices.isNotEmpty(),
      sensitivity = settings.tiltSensitivity,
    )

  var showReorderSheet by rememberSaveable { mutableStateOf(false) }
  var quickActionDeviceId by rememberSaveable { mutableStateOf<String?>(null) }
  var deleteTargetId by rememberSaveable { mutableStateOf<String?>(null) }

  val quickActionDevice = devices.find { it.id == quickActionDeviceId }
  val deleteTarget = devices.find { it.id == deleteTargetId }

  WalletCanvas(modifier = modifier) {
    Column(
      modifier =
        Modifier.fillMaxSize()
          .widthIn(max = 600.dp)
          .align(Alignment.TopCenter),
    ) {
      // Minimal Top Bar with sculptural Liquid Glass icon actions
      Row(
        modifier =
          Modifier.fillMaxWidth()
            .padding(start = 24.dp, end = 20.dp, top = 14.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = stringResource(R.string.app_name),
          style = MaterialTheme.typography.headlineMedium,
          color = colors.textPrimary,
          modifier = Modifier.semantics { heading() },
        )
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          if (devices.size >= 2) {
            LiquidGlassIconButton(
              icon = Icons.Rounded.SwapVert,
              contentDescription = stringResource(R.string.cd_reorder),
              onClick = { showReorderSheet = true },
              tint = colors.textSecondary,
              modifier = Modifier.testTag("home_reorder_button"),
            )
          }
          if (devices.isNotEmpty()) {
            LiquidGlassIconButton(
              icon = Icons.Rounded.Add,
              contentDescription = stringResource(R.string.home_empty_cta),
              onClick = onOpenAdd,
              modifier = Modifier.testTag("home_add_button"),
            )
          }
          LiquidGlassIconButton(
            icon = Icons.Outlined.Settings,
            contentDescription = stringResource(R.string.cd_settings),
            onClick = onOpenSettings,
            tint = colors.textSecondary,
            modifier = Modifier.testTag("home_settings_button"),
          )
        }
      }

      when (uiState) {
        HomeUiState.Loading -> {
          Box(
            modifier = Modifier.fillMaxSize().padding(bottom = 96.dp),
            contentAlignment = Alignment.Center,
          ) {
            CircularProgressIndicator(
              color = colors.textSecondary,
              strokeWidth = 2.dp,
              modifier = Modifier.size(28.dp),
            )
          }
        }

        is HomeUiState.Error -> {
          Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp).padding(bottom = 96.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
          ) {
            Text(
              text = stringResource(R.string.home_error_title),
              style = MaterialTheme.typography.titleLarge,
              color = colors.textPrimary,
              textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
              text = uiState.message,
              style = MaterialTheme.typography.bodyMedium,
              color = colors.textSecondary,
              textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(24.dp))
            SecondaryActionButton(
              text = stringResource(R.string.action_retry),
              onClick = onRetry,
              modifier = Modifier.testTag("home_error_retry_button"),
            )
          }
        }

        HomeUiState.Empty -> {
          Column(
            modifier =
              Modifier.fillMaxSize()
                .padding(horizontal = 32.dp)
                .padding(bottom = 112.dp)
                .testTag("home_empty_state"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
          ) {
            LiquidGlassSurface(
              modifier = Modifier.size(68.dp),
              cornerRadius = 22.dp,
              elevation = 12.dp,
              refractionOffsetFraction = 0.3f,
            ) {
              Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                  imageVector = Icons.Rounded.Devices,
                  contentDescription = null,
                  tint = colors.textPrimary.copy(alpha = 0.85f),
                  modifier = Modifier.size(28.dp),
                )
              }
            }
            Spacer(modifier = Modifier.height(24.dp))
            Text(
              text = stringResource(R.string.home_empty_title),
              style = MaterialTheme.typography.headlineSmall,
              color = colors.textPrimary,
              textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
              text = stringResource(R.string.home_empty_subtitle),
              style = MaterialTheme.typography.bodyMedium,
              color = colors.textSecondary,
              textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(30.dp))
            PrimaryActionButton(
              text = stringResource(R.string.home_empty_cta),
              leadingIcon = Icons.Rounded.Add,
              onClick = onOpenAdd,
              modifier = Modifier.widthIn(min = 188.dp, max = 260.dp).testTag("home_empty_add_button"),
            )
          }
        }

        is HomeUiState.Ready -> {
          LazyColumn(
            modifier = Modifier.fillMaxSize().navigationBarsPadding().testTag("home_device_list"),
            // Extra bottom padding lets device cards scroll cleanly under the floating glass dock
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
          ) {
            items(uiState.devices, key = { it.id }) { device ->
              val isLiveConnected =
                !device.transportAddressReserved.isNullOrBlank() &&
                  device.transportAddressReserved == connectedHostAddress
              MetallicDeviceCard(
                device = device,
                isLiveConnected = isLiveConnected,
                tiltProvider = { tiltState.value },
                onClick = {
                  if (settings.hapticsEnabled) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                  }
                  onOpenDetails(device.id)
                },
                onLongClick = {
                  if (settings.hapticsEnabled) {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                  }
                  quickActionDeviceId = device.id
                },
              )
            }

            item(key = "add_another_row") {
              Spacer(modifier = Modifier.height(2.dp))
              SecondaryActionButton(
                text = stringResource(R.string.home_empty_cta),
                leadingIcon = Icons.Rounded.Add,
                onClick = onOpenAdd,
                modifier = Modifier.fillMaxWidth().testTag("home_footer_add_button"),
              )
            }
          }
        }
      }
    }
  }

  // Reorder Bottom Sheet
  if (showReorderSheet) {
    ModalBottomSheet(
      onDismissRequest = { showReorderSheet = false },
      sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
      containerColor = colors.surfaceElevated,
      contentColor = colors.textPrimary,
    ) {
      Column(modifier = Modifier.fillMaxWidth().padding(bottom = 28.dp)) {
        Text(
          text = stringResource(R.string.home_reorder_title),
          style = MaterialTheme.typography.titleLarge,
          color = colors.textPrimary,
          modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        HorizontalDivider(color = colors.hairline)
        LazyColumn(modifier = Modifier.fillMaxWidth().testTag("reorder_device_list")) {
          itemsIndexed(devices, key = { _, item -> item.id }) { index, item ->
            Row(
              modifier =
                Modifier.fillMaxWidth()
                  .padding(start = 24.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(
                imageVector = deviceIconForKey(item.visualValue),
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(20.dp),
              )
              Spacer(modifier = Modifier.width(14.dp))
              Text(
                text = item.name,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
              )
              IconButton(
                onClick = { onMoveUp(item.id) },
                enabled = index > 0 && !isMutating,
                modifier = Modifier.testTag("reorder_up_${item.id}"),
              ) {
                Icon(
                  imageVector = Icons.Rounded.ArrowUpward,
                  contentDescription = stringResource(R.string.cd_move_up),
                  tint = if (index > 0) colors.textPrimary else colors.hairlineStrong,
                )
              }
              IconButton(
                onClick = { onMoveDown(item.id) },
                enabled = index < devices.lastIndex && !isMutating,
                modifier = Modifier.testTag("reorder_down_${item.id}"),
              ) {
                Icon(
                  imageVector = Icons.Rounded.ArrowDownward,
                  contentDescription = stringResource(R.string.cd_move_down),
                  tint =
                    if (index < devices.lastIndex) colors.textPrimary else colors.hairlineStrong,
                )
              }
            }
            if (index < devices.lastIndex) {
              HorizontalDivider(
                color = colors.hairline,
                modifier = Modifier.padding(start = 58.dp),
              )
            }
          }
        }
      }
    }
  }

  // Long-press Quick Manage Sheet
  if (quickActionDevice != null) {
    ModalBottomSheet(
      onDismissRequest = { quickActionDeviceId = null },
      containerColor = colors.surfaceElevated,
      contentColor = colors.textPrimary,
    ) {
      Column(modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        Text(
          text = quickActionDevice.name,
          style = MaterialTheme.typography.titleLarge,
          color = colors.textPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
        )
        HorizontalDivider(color = colors.hairline)
        QuickSheetRow(Icons.Rounded.Info, stringResource(R.string.details_title)) {
          val id = quickActionDevice.id
          quickActionDeviceId = null
          onOpenDetails(id)
        }
        QuickSheetRow(Icons.Rounded.Lock, stringResource(R.string.details_authenticate)) {
          val device = quickActionDevice
          quickActionDeviceId = null
          onOpenAuthenticate(device)
        }
        QuickSheetRow(Icons.Rounded.Edit, stringResource(R.string.action_customize)) {
          val id = quickActionDevice.id
          quickActionDeviceId = null
          onOpenCustomize(id)
        }
        if (devices.size >= 2) {
          QuickSheetRow(Icons.Rounded.SwapVert, stringResource(R.string.home_reorder_title)) {
            quickActionDeviceId = null
            showReorderSheet = true
          }
        }
        HorizontalDivider(color = colors.hairline, modifier = Modifier.padding(vertical = 4.dp))
        QuickSheetRow(
          icon = Icons.Rounded.DeleteOutline,
          label = stringResource(R.string.action_delete),
          tint = colors.statusError,
        ) {
          val id = quickActionDevice.id
          quickActionDeviceId = null
          deleteTargetId = id
        }
      }
    }
  }

  // Delete confirmation dialog (device removal stays strictly inside the main app)
  if (deleteTarget != null) {
    AlertDialog(
      onDismissRequest = { deleteTargetId = null },
      containerColor = colors.surfaceElevated,
      titleContentColor = colors.textPrimary,
      textContentColor = colors.textSecondary,
      title = { Text(stringResource(R.string.details_remove_confirm_title, deleteTarget.name)) },
      text = { Text(stringResource(R.string.details_remove_confirm_body)) },
      confirmButton = {
        TextButton(
          onClick = {
            onRemoveDevice(deleteTarget.id, deleteTarget.name)
            deleteTargetId = null
          },
          modifier = Modifier.testTag("confirm_delete_device_button"),
        ) {
          Text(stringResource(R.string.action_delete), color = colors.statusError)
        }
      },
      dismissButton = {
        TextButton(onClick = { deleteTargetId = null }) {
          Text(stringResource(R.string.action_cancel), color = colors.textPrimary)
        }
      },
    )
  }
}

@Composable
private fun QuickSheetRow(
  icon: ImageVector,
  label: String,
  tint: Color = WalletTheme.colors.textPrimary,
  onClick: () -> Unit,
) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .heightIn(min = 48.dp)
        .clickable(onClick = onClick)
        .padding(horizontal = 24.dp, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
    Text(text = label, style = MaterialTheme.typography.bodyLarge, color = tint)
  }
}
