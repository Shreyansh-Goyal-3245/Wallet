package com.example.ui.screens.hid

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.hid.BondedBtHost
import com.example.hid.HidKeymap
import com.example.hid.HidProbeSnapshot
import com.example.hid.HidProbeState
import com.example.hid.HidSpecialKey
import com.example.ui.components.LiquidGlassIconButton
import com.example.ui.components.PrimaryActionButton
import com.example.ui.components.SecondaryActionButton
import com.example.ui.components.WalletCanvas
import com.example.ui.theme.WalletTheme

@Composable
fun HidProbeScreen(
  snapshot: HidProbeSnapshot,
  customTestText: String,
  customTextError: String?,
  feedbackMessage: String?,
  isSending: Boolean,
  requiredPermissions: Array<String>,
  onBack: () -> Unit,
  onRefresh: () -> Unit,
  onStartProbe: () -> Unit,
  onStopProbe: () -> Unit,
  onConnectHost: (String) -> Unit,
  onDisconnectHost: () -> Unit,
  onCustomTextChange: (String) -> Unit,
  onSendPresetText: () -> Unit,
  onSendCustomText: () -> Unit,
  onSendSpecialKey: (HidSpecialKey) -> Unit,
  onDismissFeedback: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = WalletTheme.colors
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current

  val permissionLauncher =
    rememberLauncherForActivityResult(
      contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
      onRefresh()
    }

  val discoverableLauncher =
    rememberLauncherForActivityResult(
      contract = ActivityResultContracts.StartActivityForResult()
    ) {
      onRefresh()
    }

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) onRefresh()
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  val isConnected = snapshot.state == HidProbeState.CONNECTED

  WalletCanvas(modifier = modifier) {
    Column(
      modifier =
        Modifier.fillMaxSize()
          .widthIn(max = 600.dp)
          .align(Alignment.TopCenter)
          .navigationBarsPadding()
          .imePadding()
          .verticalScroll(rememberScrollState())
          .padding(bottom = 36.dp),
    ) {
      // Top bar
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        LiquidGlassIconButton(
          icon = Icons.AutoMirrored.Rounded.ArrowBack,
          contentDescription = stringResource(R.string.cd_back),
          onClick = onBack,
          modifier = Modifier.testTag("hid_probe_back_button"),
        )
        Text(
          text = stringResource(R.string.hid_probe_title),
          style = MaterialTheme.typography.titleLarge,
          color = colors.textPrimary,
          modifier = Modifier.semantics { heading() },
        )
        LiquidGlassIconButton(
          icon = Icons.Rounded.Refresh,
          contentDescription = stringResource(R.string.hid_probe_refresh_hosts),
          onClick = onRefresh,
          modifier = Modifier.testTag("hid_probe_refresh_button"),
        )
      }

      // Honest scope notice
      Text(
        text = stringResource(R.string.hid_probe_safe_notice),
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
        modifier =
          Modifier.fillMaxWidth()
            .background(colors.surfaceElevated)
            .padding(horizontal = 24.dp, vertical = 12.dp)
            .testTag("hid_probe_safe_notice"),
      )
      HorizontalDivider(color = colors.hairline)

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
            modifier = Modifier.weight(1f).testTag("hid_probe_feedback_text"),
          )
          TextButton(onClick = onDismissFeedback) {
            Text(stringResource(R.string.action_close), color = colors.textSecondary)
          }
        }
        HorizontalDivider(color = colors.hairline)
      }

      // Live diagnostics section
      ProbeSectionLabel("Hardware Status")
      HorizontalDivider(color = colors.hairline)
      ProbeStatusRow(label = "Overall status", value = snapshot.state.displayLabel)
      HorizontalDivider(color = colors.hairline, modifier = Modifier.padding(horizontal = 24.dp))
      ProbeStatusRow(label = "HID Device API", value = if (snapshot.apiSupported) "Available" else "Unavailable")
      HorizontalDivider(color = colors.hairline, modifier = Modifier.padding(horizontal = 24.dp))
      ProbeStatusRow(
        label = "Bluetooth permissions",
        value = if (snapshot.permissionsGranted) "Granted" else "Needed",
      )
      HorizontalDivider(color = colors.hairline, modifier = Modifier.padding(horizontal = 24.dp))
      ProbeStatusRow(
        label = "Bluetooth radio",
        value = if (snapshot.bluetoothEnabled) "On" else "Off",
      )
      HorizontalDivider(color = colors.hairline, modifier = Modifier.padding(horizontal = 24.dp))
      ProbeStatusRow(
        label = "HID_DEVICE proxy",
        value = if (snapshot.proxyAcquired) "Acquired" else "Not acquired",
      )
      HorizontalDivider(color = colors.hairline, modifier = Modifier.padding(horizontal = 24.dp))
      ProbeStatusRow(
        label = "SDP registerApp()",
        value = if (snapshot.appRegistered) "Registered" else "Not registered",
      )
      HorizontalDivider(color = colors.hairline, modifier = Modifier.padding(horizontal = 24.dp))
      ProbeStatusRow(
        label = "Connected host",
        value = snapshot.connectedHostName ?: "None",
      )
      HorizontalDivider(color = colors.hairline)

      Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text(
          text = snapshot.detail,
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
          modifier = Modifier.testTag("hid_probe_detail_text"),
        )
        if (!snapshot.lastEventSummary.isNullOrBlank()) {
          Text(
            text = "Last event: ${snapshot.lastEventSummary}",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
          )
        }
        Text(
          text = stringResource(R.string.hid_probe_hyperos_note),
          style = MaterialTheme.typography.labelSmall,
          color = colors.textSecondary,
        )

        if (!snapshot.permissionsGranted && requiredPermissions.isNotEmpty()) {
          PrimaryActionButton(
            text = stringResource(R.string.hid_probe_permissions_action),
            leadingIcon = Icons.Rounded.Bluetooth,
            onClick = { permissionLauncher.launch(requiredPermissions) },
            modifier = Modifier.fillMaxWidth().testTag("hid_probe_request_permissions_button"),
          )
        } else if (snapshot.serviceRunning || snapshot.appRegistered) {
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            SecondaryActionButton(
              text = stringResource(R.string.hid_probe_stop_action),
              onClick = onStopProbe,
              modifier = Modifier.weight(1f).testTag("hid_probe_stop_button"),
            )
            if (isConnected) {
              SecondaryActionButton(
                text = stringResource(R.string.hid_probe_disconnect),
                onClick = onDisconnectHost,
                modifier = Modifier.weight(1f).testTag("hid_probe_disconnect_button"),
              )
            }
          }
        } else {
          PrimaryActionButton(
            text = stringResource(R.string.hid_probe_start_action),
            leadingIcon = Icons.Rounded.Bluetooth,
            enabled = snapshot.apiSupported && snapshot.bluetoothEnabled,
            onClick = onStartProbe,
            modifier = Modifier.fillMaxWidth().testTag("hid_probe_start_button"),
          )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
          OutlinedButton(
            onClick = {
              runCatching {
                context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
              }
            },
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, colors.hairlineStrong),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("hid_probe_bt_settings_button"),
          ) {
            Text(
              text = stringResource(R.string.hid_probe_open_bt_settings),
              style = MaterialTheme.typography.labelMedium,
              color = colors.textPrimary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          OutlinedButton(
            onClick = {
              runCatching {
                val intent =
                  Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
                    putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120)
                  }
                discoverableLauncher.launch(intent)
              }
            },
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, colors.hairlineStrong),
            enabled = snapshot.bluetoothEnabled && snapshot.permissionsGranted,
            modifier =
              Modifier.weight(1f).heightIn(min = 48.dp).testTag("hid_probe_discoverable_button"),
          ) {
            Text(
              text = stringResource(R.string.hid_probe_make_discoverable),
              style = MaterialTheme.typography.labelMedium,
              color = if (snapshot.bluetoothEnabled && snapshot.permissionsGranted) colors.textPrimary else colors.textSecondary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }

      // Bonded Bluetooth hosts
      ProbeSectionLabel("Bonded Bluetooth Devices")
      HorizontalDivider(color = colors.hairline)
      if (snapshot.bondedHosts.isEmpty()) {
        Text(
          text = "No bonded devices found. Pair your phone and Windows laptop in Bluetooth Settings first, then refresh.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
          modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 18.dp),
        )
      } else {
        snapshot.bondedHosts.forEachIndexed { index, host ->
          BondedHostRow(
            host = host,
            isThisHostConnected = snapshot.connectedHostAddress == host.address,
            canConnect = snapshot.appRegistered && !isConnected,
            onConnect = { onConnectHost(host.address) },
            onDisconnect = onDisconnectHost,
          )
          if (index < snapshot.bondedHosts.lastIndex) {
            HorizontalDivider(
              color = colors.hairline,
              modifier = Modifier.padding(horizontal = 24.dp),
            )
          }
        }
      }
      HorizontalDivider(color = colors.hairline)

      // Harmless test input section
      ProbeSectionLabel(stringResource(R.string.hid_probe_test_input_title))
      HorizontalDivider(color = colors.hairline)
      Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Text(
          text = stringResource(R.string.hid_probe_test_input_desc),
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )

        PrimaryActionButton(
          text = stringResource(R.string.hid_probe_send_preset),
          leadingIcon = Icons.Rounded.Keyboard,
          enabled = isConnected && !isSending,
          onClick = onSendPresetText,
          modifier = Modifier.fillMaxWidth().testTag("hid_probe_send_preset_button"),
        )

        OutlinedTextField(
          value = customTestText,
          onValueChange = onCustomTextChange,
          singleLine = true,
          isError = customTextError != null,
          placeholder = { Text(stringResource(R.string.hid_probe_custom_placeholder)) },
          supportingText = {
            Row(modifier = Modifier.fillMaxWidth()) {
              Text(
                text = customTextError ?: "",
                color = colors.statusError,
                modifier = Modifier.weight(1f),
              )
              Text(
                text = "${customTestText.length}/${HidKeymap.MAX_TEST_TEXT_LENGTH}",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
              )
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
          modifier = Modifier.fillMaxWidth().testTag("hid_probe_custom_text_input"),
        )

        SecondaryActionButton(
          text = stringResource(R.string.hid_probe_send_custom),
          enabled = isConnected && !isSending && customTestText.isNotEmpty() && customTextError == null,
          onClick = onSendCustomText,
          modifier = Modifier.fillMaxWidth().testTag("hid_probe_send_custom_button"),
        )

        Spacer(modifier = Modifier.height(2.dp))
        Text(
          text = "Single test keys",
          style = MaterialTheme.typography.labelMedium,
          color = colors.textSecondary,
        )
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          HidSpecialKey.entries.forEach { key ->
            OutlinedButton(
              onClick = { onSendSpecialKey(key) },
              enabled = isConnected && !isSending,
              shape = RoundedCornerShape(12.dp),
              border = BorderStroke(1.dp, colors.hairlineStrong),
              modifier = Modifier.heightIn(min = 48.dp).testTag("hid_probe_key_${key.name}"),
            ) {
              Text(
                text = key.label,
                style = MaterialTheme.typography.labelMedium,
                color = if (isConnected && !isSending) colors.textPrimary else colors.textSecondary,
              )
            }
          }
        }
      }
      HorizontalDivider(color = colors.hairline)
    }
  }
}

@Composable
private fun ProbeSectionLabel(label: String) {
  Text(
    text = label.uppercase(),
    style = MaterialTheme.typography.labelSmall,
    color = WalletTheme.colors.textSecondary,
    modifier = Modifier.padding(start = 24.dp, top = 22.dp, bottom = 8.dp),
  )
}

@Composable
private fun ProbeStatusRow(label: String, value: String) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 14.dp),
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
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun BondedHostRow(
  host: BondedBtHost,
  isThisHostConnected: Boolean,
  canConnect: Boolean,
  onConnect: () -> Unit,
  onDisconnect: () -> Unit,
) {
  val colors = WalletTheme.colors
  Row(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        text = host.name,
        style = MaterialTheme.typography.bodyLarge,
        color = colors.textPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = "${host.deviceClassLabel} · ${host.address}",
        style = MaterialTheme.typography.labelSmall,
        color = colors.textSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    if (isThisHostConnected) {
      OutlinedButton(
        onClick = onDisconnect,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, colors.hairlineStrong),
        modifier = Modifier.heightIn(min = 48.dp).testTag("hid_host_disconnect_${host.address}"),
      ) {
        Text(
          text = stringResource(R.string.hid_probe_disconnect),
          style = MaterialTheme.typography.labelMedium,
          color = colors.textPrimary,
        )
      }
    } else {
      OutlinedButton(
        onClick = onConnect,
        enabled = canConnect,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, colors.hairlineStrong),
        modifier = Modifier.heightIn(min = 48.dp).testTag("hid_host_connect_${host.address}"),
      ) {
        Text(
          text = stringResource(R.string.hid_probe_connect),
          style = MaterialTheme.typography.labelMedium,
          color = if (canConnect) colors.textPrimary else colors.textSecondary,
        )
      }
    }
  }
}
