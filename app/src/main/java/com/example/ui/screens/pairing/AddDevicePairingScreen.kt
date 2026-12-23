package com.example.ui.screens.pairing

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.DevicesOther
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.core.ports.PairingMode
import com.example.hid.BondedBtHost
import com.example.hid.DiscoveredBtHost
import com.example.hid.HidProbeState
import com.example.ui.components.LiquidGlassIconButton
import com.example.ui.components.LiquidGlassSegmentedControl
import com.example.ui.components.LiquidGlassSurface
import com.example.ui.components.PrimaryActionButton
import com.example.ui.components.SecondaryActionButton
import com.example.ui.components.StatusDotLabel
import com.example.ui.components.WalletCanvas
import com.example.ui.theme.WalletTheme

@Composable
fun AddDevicePairingScreen(
  uiState: PairingUiState,
  requiredPermissions: Array<String>,
  onSelectMode: (PairingMode) -> Unit,
  onRefresh: () -> Unit,
  onPause: () -> Unit,
  onSelectExistingHost: (BondedBtHost) -> Unit,
  onStartDiscovery: () -> Unit,
  onStopDiscovery: () -> Unit,
  onPairNewHost: (DiscoveredBtHost) -> Unit,
  onRetryVerification: () -> Unit,
  onCancelVerification: () -> Unit,
  onDismissFeedback: () -> Unit,
  onHidVerified: (address: String, name: String) -> Unit,
  onConsumeVerifiedHost: () -> Unit,
  onWaitForWindows: () -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val colors = WalletTheme.colors
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val snap = uiState.hidSnapshot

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

  LaunchedEffect(uiState.verifiedHost) {
    val verified = uiState.verifiedHost ?: return@LaunchedEffect
    onConsumeVerifiedHost()
    onHidVerified(verified.address, verified.name)
  }

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_RESUME -> onRefresh()
        Lifecycle.Event.ON_PAUSE -> onPause()
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      onPause()
      lifecycleOwner.lifecycle.removeObserver(observer)
    }
  }

  val permissionsReady = snap.permissionsGranted && snap.scanPermissionGranted
  val needsPermissions = snap.apiSupported && !permissionsReady && requiredPermissions.isNotEmpty()

  WalletCanvas(modifier = modifier) {
    Column(
      modifier =
        Modifier.fillMaxSize()
          .widthIn(max = 600.dp)
          .align(Alignment.TopCenter)
          .verticalScroll(rememberScrollState())
          .navigationBarsPadding()
          .padding(horizontal = 20.dp)
          .padding(top = 18.dp, bottom = 112.dp),
      verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
      // Header
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(
            text = stringResource(R.string.pairing_title),
            style = MaterialTheme.typography.headlineLarge,
            color = colors.textPrimary,
            modifier = Modifier.semantics { heading() },
          )
          Text(
            text = stringResource(R.string.pairing_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
          )
        }
        LiquidGlassIconButton(
          icon = Icons.Rounded.Refresh,
          contentDescription = stringResource(R.string.hid_probe_refresh_hosts),
          onClick = onRefresh,
          modifier = Modifier.testTag("pairing_refresh_button"),
        )
      }

      // 3-step progression: Pair -> Verify HID -> Customize
      PairingStepStrip(currentStepIndex = uiState.currentStepIndex)

      // Option A / Option B toggle
      LiquidGlassSegmentedControl(
        options =
          listOf(
            stringResource(R.string.pairing_option_existing_tab),
            stringResource(R.string.pairing_option_new_tab),
          ),
        selectedIndex = if (uiState.mode == PairingMode.EXISTING_DEVICE) 0 else 1,
        onSelect = { index ->
          onSelectMode(if (index == 0) PairingMode.EXISTING_DEVICE else PairingMode.NEW_DEVICE)
        },
        optionTestTags = listOf("pairing_mode_existing", "pairing_mode_new"),
        modifier = Modifier.fillMaxWidth(),
      )

      // Live connection / bonding / failure status panel
      if (uiState.showsVerificationCard) {
        VerificationProgressCard(
          stage = uiState.stage,
          hostName = uiState.verifyingHostName ?: "your laptop",
          detail = uiState.statusMessage ?: snap.detail,
          errorCode = uiState.errorCode,
          isBusy = uiState.isBusy,
          elapsedSeconds = uiState.elapsedSeconds,
          timeoutSeconds = uiState.timeoutSeconds,
          canRetry = uiState.canRetry,
          canWaitForWindows =
            uiState.canWaitForWindows && snap.appRegistered && snap.proxyAcquired,
          onRetry = onRetryVerification,
          onWaitForWindows = onWaitForWindows,
          onCancel = onCancelVerification,
        )
      }

      // Feedback banner
      if (!uiState.feedbackMessage.isNullOrBlank()) {
        LiquidGlassSurface(cornerRadius = 18.dp, elevation = 4.dp) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              text = uiState.feedbackMessage,
              style = MaterialTheme.typography.bodySmall,
              color = colors.statusError,
              modifier = Modifier.weight(1f).testTag("pairing_feedback_text"),
            )
            TextButton(onClick = onDismissFeedback) {
              Text(stringResource(R.string.action_close), color = colors.textSecondary)
            }
          }
        }
      }

      // Honest environment status strip
      LiquidGlassSurface(
        cornerRadius = 24.dp,
        elevation = 8.dp,
        refractionOffsetFraction = 0.28f,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.fillMaxWidth().padding(18.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            val dotColor =
              when {
                !snap.apiSupported || !snap.bluetoothEnabled -> colors.statusError
                !permissionsReady -> colors.statusWarning
                snap.state == HidProbeState.CONNECTED && snap.appRegistered -> colors.statusPositive
                else -> colors.textSecondary
              }
            val label =
              when {
                !snap.apiSupported -> "Connection unavailable"
                !permissionsReady -> "Bluetooth permission needed"
                !snap.bluetoothEnabled -> "Bluetooth is off"
                snap.state == HidProbeState.CONNECTED && snap.appRegistered ->
                  "Connected · ${snap.connectedHostName ?: "Windows PC"}"
                else -> snap.state.displayLabel
              }
            StatusDotLabel(label = label, dotColor = dotColor)
            Icon(
              imageVector = Icons.Rounded.Bluetooth,
              contentDescription = stringResource(R.string.cd_bt_pairing),
              tint = colors.textSecondary,
              modifier = Modifier.size(18.dp),
            )
          }

          Text(
            text = stringResource(R.string.pairing_classic_hid_note),
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
          )

          if (needsPermissions) {
            PrimaryActionButton(
              text = stringResource(R.string.hid_probe_permissions_action),
              leadingIcon = Icons.Rounded.Bluetooth,
              onClick = { permissionLauncher.launch(requiredPermissions) },
              modifier = Modifier.fillMaxWidth().testTag("pairing_request_permissions_button"),
            )
          } else if (snap.apiSupported && !snap.bluetoothEnabled) {
            SecondaryActionButton(
              text = stringResource(R.string.hid_probe_open_bt_settings),
              leadingIcon = Icons.Rounded.Bluetooth,
              onClick = {
                runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
              },
              modifier = Modifier.fillMaxWidth().testTag("pairing_open_bt_settings_button"),
            )
          }
        }
      }

      // Main flow surface
      if (uiState.mode == PairingMode.EXISTING_DEVICE) {
        ExistingBluetoothDevicesSection(
          items = uiState.eligibleBondedHosts,
          hiddenUnsupportedCount = uiState.hiddenBondedUnsupportedCount,
          controlsEnabled = snap.apiSupported && permissionsReady && snap.bluetoothEnabled && !uiState.isBusy,
          onSelectHost = onSelectExistingHost,
          onSwitchToPairNew = { onSelectMode(PairingMode.NEW_DEVICE) },
          onOpenBtSettings = {
            runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
          },
        )
      } else {
        NewBluetoothDiscoverySection(
          hosts = uiState.eligibleDiscoveredHosts,
          hiddenUnsupportedCount = uiState.hiddenDiscoveredUnsupportedCount,
          isDiscovering = snap.isDiscovering,
          controlsEnabled = snap.apiSupported && permissionsReady && snap.bluetoothEnabled && !uiState.isBusy,
          onStartDiscovery = onStartDiscovery,
          onStopDiscovery = onStopDiscovery,
          onPairHost = onPairNewHost,
          onMakeDiscoverable = {
            runCatching {
              discoverableLauncher.launch(
                Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
                  putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120)
                }
              )
            }
          },
          onOpenBtSettings = {
            runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
          },
        )
      }
    }
  }
}

@Composable
private fun PairingStepStrip(currentStepIndex: Int) {
  val colors = WalletTheme.colors
  val steps =
    listOf(
      stringResource(R.string.pairing_step_pair),
      stringResource(R.string.pairing_step_hid),
      stringResource(R.string.pairing_step_customize),
    )
  Row(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    steps.forEachIndexed { idx, label ->
      val active = idx == currentStepIndex
      val completed = idx < currentStepIndex
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Box(
          modifier =
            Modifier.size(20.dp)
              .clip(CircleShape)
              .background(
                when {
                  active || completed -> colors.primaryButtonBg
                  else -> colors.surfaceElevated
                }
              )
              .border(
                1.dp,
                if (active || completed) colors.primaryButtonBg else colors.hairlineStrong,
                CircleShape,
              ),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = "${idx + 1}",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = if (active || completed) colors.primaryButtonFg else colors.textSecondary,
          )
        }
        Text(
          text = label,
          style = MaterialTheme.typography.labelMedium,
          color = if (active || completed) colors.textPrimary else colors.textSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      if (idx < steps.lastIndex) {
        HorizontalDivider(modifier = Modifier.weight(1f), color = colors.hairline)
      }
    }
  }
}

@Composable
private fun VerificationProgressCard(
  stage: PairingVerificationStage,
  hostName: String,
  detail: String,
  errorCode: String?,
  isBusy: Boolean,
  elapsedSeconds: Int,
  timeoutSeconds: Int,
  canRetry: Boolean,
  canWaitForWindows: Boolean,
  onRetry: () -> Unit,
  onWaitForWindows: () -> Unit,
  onCancel: () -> Unit,
) {
  val colors = WalletTheme.colors
  val isFailed = stage == PairingVerificationStage.FAILED
  val isConnected = stage == PairingVerificationStage.CONNECTED

  val title =
    when (stage) {
      PairingVerificationStage.BONDING -> "Pairing with $hostName…"
      PairingVerificationStage.INITIALIZING_BT,
      PairingVerificationStage.REQUESTING_HID_PROFILE,
      PairingVerificationStage.REGISTERING_HID -> "Preparing connection"
      PairingVerificationStage.HID_REGISTERED,
      PairingVerificationStage.CONNECTING_HOST -> "Connecting to $hostName"
      PairingVerificationStage.WAITING_WINDOWS_CONNECTION -> "Waiting for $hostName"
      PairingVerificationStage.CONNECTED -> "Connected"
      PairingVerificationStage.FAILED ->
        when (errorCode) {
          "HID_CONNECT_TIMEOUT" -> "Connection took too long"
          "HID_DISCONNECTED_DURING_VERIFY",
          "HID_VIRTUAL_CABLE_UNPLUG" -> "Laptop disconnected"
          "HID_PROXY_DISCONNECTED",
          "HID_PROXY_UNAVAILABLE",
          "HID_PROXY_TIMEOUT",
          "HID_PROXY_REJECTED",
          "HID_PROXY_EXCEPTION",
          "HID_PROXY_TYPE_MISMATCH",
          "HID_PROXY_NULL" -> "Bluetooth service disconnected"
          "HID_REGISTER_REJECTED",
          "HID_REGISTER_TIMEOUT",
          "HID_REGISTER_EXCEPTION",
          "HID_UNREGISTERED",
          "HID_NOT_REGISTERED" -> "Setup interrupted"
          "HID_CONNECT_REJECTED",
          "HID_CONNECT_EXCEPTION",
          "HID_CONNECT_BUSY" -> "Connection refused"
          "BT_DISABLED" -> "Bluetooth is off"
          "BT_PERMISSION_DENIED",
          "BT_PERMISSION_REVOKED" -> "Permission needed"
          "HOST_UNAVAILABLE",
          "HOST_NOT_BONDED",
          "HOST_BOND_LOST" -> "Laptop not paired"
          else -> "Could not connect"
        }
      PairingVerificationStage.IDLE -> ""
    }

  LiquidGlassSurface(
    cornerRadius = 22.dp,
    elevation = 10.dp,
    modifier = Modifier.fillMaxWidth().testTag("pairing_verification_card"),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        if (isFailed) {
          Box(
            modifier =
              Modifier.size(12.dp).clip(CircleShape).background(colors.statusError)
          )
        } else if (isConnected) {
          Box(
            modifier =
              Modifier.size(12.dp).clip(CircleShape).background(colors.statusPositive)
          )
        } else {
          CircularProgressIndicator(
            color = colors.textPrimary,
            strokeWidth = 2.dp,
            modifier = Modifier.size(20.dp),
          )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              text = title,
              style = MaterialTheme.typography.titleSmall,
              color = if (isFailed) colors.statusError else colors.textPrimary,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f).testTag("pairing_verification_stage_title"),
            )
            if (isBusy) {
              Text(
                text = "${elapsedSeconds}s / ${timeoutSeconds}s",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
                modifier = Modifier.testTag("pairing_verification_timer"),
              )
            }
          }
          Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
            modifier = Modifier.testTag("pairing_verification_detail"),
          )
          if (isFailed && errorCode == "HID_DISCONNECTED_DURING_VERIFY") {
            Text(
              text = stringResource(R.string.pairing_repair_tip_windows),
              style = MaterialTheme.typography.bodySmall,
              color = colors.textPrimary.copy(alpha = 0.88f),
              modifier = Modifier.testTag("pairing_repair_tip_windows"),
            )
          }
          if (isFailed) {
            Text(
              text = stringResource(R.string.pairing_see_diagnostics_hint),
              style = MaterialTheme.typography.labelSmall,
              color = colors.textSecondary.copy(alpha = 0.78f),
              modifier = Modifier.testTag("pairing_verification_diagnostics_hint"),
            )
          }
        }
        if (!isFailed) {
          TextButton(
            onClick = onCancel,
            modifier = Modifier.heightIn(min = 48.dp).testTag("pairing_cancel_verification_button"),
          ) {
            Icon(
              imageVector = Icons.Rounded.Close,
              contentDescription = stringResource(R.string.action_cancel),
              tint = colors.textSecondary,
              modifier = Modifier.size(18.dp),
            )
          }
        }
      }

      if (isFailed) {
        Column(
          modifier = Modifier.fillMaxWidth(),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            if (canRetry) {
              PrimaryActionButton(
                text = stringResource(R.string.action_try_again),
                onClick = onRetry,
                modifier = Modifier.weight(1f).testTag("pairing_retry_verification_button"),
              )
            }
            SecondaryActionButton(
              text = stringResource(R.string.action_cancel),
              onClick = onCancel,
              modifier = Modifier.weight(1f).testTag("pairing_cancel_verification_button"),
            )
          }
          if (canWaitForWindows) {
            SecondaryActionButton(
              text = stringResource(R.string.pairing_action_wait_windows),
              leadingIcon = Icons.Rounded.Bluetooth,
              onClick = onWaitForWindows,
              modifier = Modifier.fillMaxWidth().testTag("pairing_wait_windows_button"),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun ExistingBluetoothDevicesSection(
  items: List<BondedHostUiItem>,
  hiddenUnsupportedCount: Int,
  controlsEnabled: Boolean,
  onSelectHost: (BondedBtHost) -> Unit,
  onSwitchToPairNew: () -> Unit,
  onOpenBtSettings: () -> Unit,
) {
  val colors = WalletTheme.colors
  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(
      text = stringResource(R.string.pairing_existing_hint),
      style = MaterialTheme.typography.bodySmall,
      color = colors.textSecondary,
      modifier = Modifier.padding(horizontal = 4.dp),
    )

    if (items.isEmpty()) {
      LiquidGlassSurface(cornerRadius = 22.dp, elevation = 6.dp, modifier = Modifier.fillMaxWidth()) {
        Column(
          modifier = Modifier.fillMaxWidth().padding(20.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Text(
            text = stringResource(R.string.pairing_bonded_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
            modifier = Modifier.testTag("pairing_bonded_empty_text"),
          )
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            PrimaryActionButton(
              text = stringResource(R.string.pairing_option_new_tab),
              leadingIcon = Icons.AutoMirrored.Rounded.ArrowForward,
              onClick = onSwitchToPairNew,
              modifier = Modifier.weight(1f).testTag("pairing_empty_switch_new_button"),
            )
            SecondaryActionButton(
              text = "BT Settings",
              onClick = onOpenBtSettings,
              modifier = Modifier.weight(1f),
            )
          }
        }
      }
    } else {
      LiquidGlassSurface(cornerRadius = 24.dp, elevation = 8.dp, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth()) {
          items.forEachIndexed { index, item ->
            val isConnected = item.compatibility == DeviceCompatibilityStatus.CONNECTED
            val actionLabel =
              when {
                isConnected -> stringResource(R.string.pairing_status_connected)
                item.isPreviouslyVerified -> stringResource(R.string.pairing_action_reconnect)
                else -> stringResource(R.string.pairing_action_connect)
              }
            val statusColor =
              when (item.compatibility) {
                DeviceCompatibilityStatus.CONNECTED -> colors.statusPositive
                DeviceCompatibilityStatus.CHECKING -> colors.accent
                DeviceCompatibilityStatus.CONFIRMED_UNSUPPORTED -> colors.statusError
                else -> colors.textSecondary
              }
            val subtitleText =
              if (item.host.coexistence.likelySharedWithPhoneLink &&
                item.compatibility != DeviceCompatibilityStatus.CONFIRMED_UNSUPPORTED
              ) {
                "${item.compatibility.label} · Phone Link preserved"
              } else {
                item.compatibility.label
              }
            HostSelectionRow(
              name = item.displayName,
              subtitle = subtitleText,
              subtitleColor = statusColor,
              isComputer = item.host.isLikelyComputer,
              compatible = item.compatibility != DeviceCompatibilityStatus.CONFIRMED_UNSUPPORTED,
              actionLabel = actionLabel,
              enabled = controlsEnabled && !isConnected,
              testTag = "pairing_existing_host_${index}",
              onAction = { onSelectHost(item.host) },
            )
            if (index < items.lastIndex) {
              HorizontalDivider(
                color = colors.hairline,
                modifier = Modifier.padding(horizontal = 18.dp),
              )
            }
          }
        }
      }
    }

    if (hiddenUnsupportedCount > 0) {
      val noun = if (hiddenUnsupportedCount == 1) "device" else "devices"
      Text(
        text = "$hiddenUnsupportedCount unsupported Bluetooth $noun hidden.",
        style = MaterialTheme.typography.labelSmall,
        color = colors.textSecondary.copy(alpha = 0.78f),
        modifier = Modifier.padding(horizontal = 4.dp).testTag("pairing_hidden_bonded_count"),
      )
    }
  }
}

@Composable
private fun NewBluetoothDiscoverySection(
  hosts: List<DiscoveredBtHost>,
  hiddenUnsupportedCount: Int,
  isDiscovering: Boolean,
  controlsEnabled: Boolean,
  onStartDiscovery: () -> Unit,
  onStopDiscovery: () -> Unit,
  onPairHost: (DiscoveredBtHost) -> Unit,
  onMakeDiscoverable: () -> Unit,
  onOpenBtSettings: () -> Unit,
) {
  val colors = WalletTheme.colors
  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(
      text = stringResource(R.string.pairing_new_hint),
      style = MaterialTheme.typography.bodySmall,
      color = colors.textSecondary,
      modifier = Modifier.padding(horizontal = 4.dp),
    )

    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
      PrimaryActionButton(
        text =
          if (isDiscovering) stringResource(R.string.pairing_discover_stop)
          else stringResource(R.string.pairing_discover_start),
        leadingIcon = Icons.Rounded.BluetoothSearching,
        enabled = controlsEnabled || isDiscovering,
        onClick = if (isDiscovering) onStopDiscovery else onStartDiscovery,
        modifier = Modifier.weight(1f).testTag("pairing_discover_toggle_button"),
      )
    }

    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
      SecondaryActionButton(
        text = stringResource(R.string.hid_probe_make_discoverable),
        onClick = onMakeDiscoverable,
        enabled = controlsEnabled,
        modifier = Modifier.weight(1f).testTag("pairing_make_discoverable_button"),
      )
      SecondaryActionButton(
        text = "BT Settings",
        onClick = onOpenBtSettings,
        modifier = Modifier.weight(1f).testTag("pairing_new_open_bt_settings_button"),
      )
    }

    if (isDiscovering) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        CircularProgressIndicator(
          color = colors.textSecondary,
          strokeWidth = 2.dp,
          modifier = Modifier.size(16.dp),
        )
        Text(
          text = "Scanning nearby Windows PCs…",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
        )
      }
    }

    if (hosts.isEmpty()) {
      LiquidGlassSurface(cornerRadius = 22.dp, elevation = 6.dp, modifier = Modifier.fillMaxWidth()) {
        Text(
          text = stringResource(R.string.pairing_discover_empty),
          style = MaterialTheme.typography.bodyMedium,
          color = colors.textSecondary,
          modifier = Modifier.padding(20.dp).testTag("pairing_discover_empty_text"),
        )
      }
    } else {
      LiquidGlassSurface(cornerRadius = 24.dp, elevation = 8.dp, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth()) {
          hosts.forEachIndexed { index, host ->
            val rssiSuffix = host.rssi?.let { " · ${it} dBm" } ?: ""
            HostSelectionRow(
              name = host.name,
              subtitle = "Not paired$rssiSuffix",
              subtitleColor = colors.textSecondary,
              isComputer = host.isLikelyComputer,
              compatible = true,
              actionLabel = stringResource(R.string.pairing_action_pair),
              enabled = controlsEnabled,
              testTag = "pairing_discovered_host_${index}",
              onAction = { onPairHost(host) },
            )
            if (index < hosts.lastIndex) {
              HorizontalDivider(
                color = colors.hairline,
                modifier = Modifier.padding(horizontal = 18.dp),
              )
            }
          }
        }
      }
    }

    if (hiddenUnsupportedCount > 0) {
      val noun = if (hiddenUnsupportedCount == 1) "device" else "devices"
      Text(
        text = "$hiddenUnsupportedCount unsupported Bluetooth $noun hidden.",
        style = MaterialTheme.typography.labelSmall,
        color = colors.textSecondary.copy(alpha = 0.78f),
        modifier = Modifier.padding(horizontal = 4.dp).testTag("pairing_hidden_discovered_count"),
      )
    }
  }
}

@Composable
private fun HostSelectionRow(
  name: String,
  subtitle: String,
  isComputer: Boolean,
  compatible: Boolean,
  actionLabel: String,
  enabled: Boolean,
  testTag: String,
  onAction: () -> Unit,
  subtitleColor: androidx.compose.ui.graphics.Color = WalletTheme.colors.textSecondary,
) {
  val colors = WalletTheme.colors
  Row(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Box(
      modifier =
        Modifier.size(40.dp)
          .clip(RoundedCornerShape(12.dp))
          .background(colors.surfaceElevated)
          .border(0.8.dp, colors.hairline, RoundedCornerShape(12.dp)),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = if (isComputer) Icons.Rounded.Computer else Icons.Rounded.DevicesOther,
        contentDescription = null,
        tint = if (compatible) colors.textPrimary else colors.textSecondary,
        modifier = Modifier.size(20.dp),
      )
    }
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        text = name,
        style = MaterialTheme.typography.titleSmall,
        color = if (compatible) colors.textPrimary else colors.textSecondary,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = subtitleColor,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    Spacer(modifier = Modifier.width(4.dp))
    Button(
      onClick = onAction,
      enabled = enabled,
      shape = RoundedCornerShape(12.dp),
      colors =
        ButtonDefaults.buttonColors(
          containerColor = colors.primaryButtonBg,
          contentColor = colors.primaryButtonFg,
          disabledContainerColor = colors.hairline,
          disabledContentColor = colors.textSecondary,
        ),
      contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
      elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
      modifier = Modifier.heightIn(min = 48.dp).testTag(testTag),
    ) {
      Text(
        text = actionLabel,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
        maxLines = 1,
      )
    }
  }
}
