package com.example.ui.screens.auth

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhonelinkLock
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.model.DeviceCard
import com.example.core.ports.AuthFlowState
import com.example.ui.components.DeviceIconBadge
import com.example.ui.components.LiquidGlassIconButton
import com.example.ui.components.LiquidGlassSurface
import com.example.ui.components.PrimaryActionButton
import com.example.ui.components.SecondaryActionButton
import com.example.ui.components.WalletCanvas
import com.example.ui.theme.WalletTheme

/**
 * Full Stage 2 real-product authentication experience covering every intended future state:
 * SelectDevice, Initiating, WaitingForRequest, PhoneAuthorization, BiometricRequired,
 * Succeeded, Failed, Cancelled, ConnectionUnavailable, and DeviceNotPaired.
 *
 * No fake success is ever triggered in Stage 2.
 */
@Composable
fun AuthenticationScreen(
  flowState: AuthFlowState,
  availableDevices: List<DeviceCard>,
  onBack: () -> Unit,
  onSelectDevice: (DeviceCard) -> Unit,
  onOpenAddDevice: () -> Unit,
  onRetry: () -> Unit,
  onCancel: () -> Unit,
  onApproveAuthorization: () -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val colors = WalletTheme.colors

  WalletCanvas(modifier = modifier) {
    Column(
      modifier =
        Modifier.fillMaxSize()
          .widthIn(max = 560.dp)
          .align(Alignment.TopCenter)
          .navigationBarsPadding()
          .padding(horizontal = 20.dp)
          .padding(top = 12.dp, bottom = 28.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        LiquidGlassIconButton(
          icon = Icons.AutoMirrored.Rounded.ArrowBack,
          contentDescription = stringResource(R.string.cd_back),
          onClick = onBack,
          modifier = Modifier.testTag("auth_back_button"),
        )
        Text(
          text = stringResource(R.string.auth_title),
          style = MaterialTheme.typography.titleLarge,
          color = colors.textPrimary,
          modifier = Modifier.semantics { heading() },
        )
        Spacer(modifier = Modifier.size(48.dp))
      }

      Spacer(modifier = Modifier.height(24.dp))

      AnimatedContent(
        targetState = flowState,
        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
        modifier = Modifier.weight(1f).fillMaxWidth(),
        label = "auth_state_content",
      ) { state ->
        Column(
          modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.Center,
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          AuthFlowStateContent(
            state = state,
            availableDevices = availableDevices,
            onSelectDevice = onSelectDevice,
            onOpenAddDevice = onOpenAddDevice,
            onRetry = onRetry,
            onCancel = onCancel,
            onClose = onBack,
            onApproveAuthorization = onApproveAuthorization,
          )
        }
      }
    }
  }
}

@Composable
fun AuthFlowStateContent(
  state: AuthFlowState,
  availableDevices: List<DeviceCard>,
  onSelectDevice: (DeviceCard) -> Unit,
  onOpenAddDevice: () -> Unit,
  onRetry: () -> Unit,
  onCancel: () -> Unit,
  onClose: () -> Unit,
  onApproveAuthorization: () -> Unit,
) {
  val colors = WalletTheme.colors

  when (state) {
    AuthFlowState.SelectDevice -> {
      LiquidGlassSurface(
        modifier = Modifier.fillMaxWidth().testTag("auth_select_device_card"),
        cornerRadius = 26.dp,
      ) {
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp)) {
          Text(
            text = stringResource(R.string.auth_select_device_title),
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
            modifier = Modifier.padding(horizontal = 24.dp),
          )
          Spacer(modifier = Modifier.height(4.dp))
          Text(
            text = stringResource(R.string.auth_select_device_body),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
            modifier = Modifier.padding(horizontal = 24.dp),
          )
          Spacer(modifier = Modifier.height(16.dp))
          if (availableDevices.isEmpty()) {
            Column(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
              Text(
                text = stringResource(R.string.home_empty_title),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textSecondary,
              )
              PrimaryActionButton(
                text = stringResource(R.string.home_empty_cta),
                onClick = onOpenAddDevice,
                modifier = Modifier.fillMaxWidth().testTag("auth_empty_add_button"),
              )
            }
          } else {
            HorizontalDivider(color = colors.hairline)
            availableDevices.forEachIndexed { idx, device ->
              Row(
                modifier =
                  Modifier.fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .clickable { onSelectDevice(device) }
                    .padding(horizontal = 24.dp, vertical = 12.dp)
                    .testTag("auth_select_device_${device.id}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
              ) {
                DeviceIconBadge(
                  visualType = device.visualType,
                  visualValue = device.visualValue,
                  contentDescription = null,
                  size = 40.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = device.name,
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  Text(
                    text = device.pairingState.displayLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                  )
                }
              }
              if (idx < availableDevices.lastIndex) {
                HorizontalDivider(
                  color = colors.hairline,
                  modifier = Modifier.padding(horizontal = 24.dp),
                )
              }
            }
          }
        }
      }
    }

    is AuthFlowState.Initiating -> {
      AuthStateCard(
        device = state.device,
        title = stringResource(R.string.auth_initiating_title),
        body = stringResource(R.string.auth_initiating_body),
        testTag = "auth_state_initiating",
        visual = {
          CircularProgressIndicator(
            color = colors.textPrimary,
            strokeWidth = 2.dp,
            modifier = Modifier.size(30.dp),
          )
        },
        actions = {
          SecondaryActionButton(
            text = stringResource(R.string.action_cancel),
            onClick = onCancel,
            modifier = Modifier.fillMaxWidth().testTag("auth_cancel_button"),
          )
        },
      )
    }

    is AuthFlowState.WaitingForRequest -> {
      AuthStateCard(
        device = state.device,
        title = stringResource(R.string.auth_waiting_title),
        body = stringResource(R.string.auth_waiting_body),
        testTag = "auth_state_waiting",
        visual = {
          Icon(
            imageVector = Icons.Rounded.PhonelinkLock,
            contentDescription = null,
            tint = colors.textPrimary,
            modifier = Modifier.size(32.dp),
          )
        },
        actions = {
          SecondaryActionButton(
            text = stringResource(R.string.action_cancel),
            onClick = onCancel,
            modifier = Modifier.fillMaxWidth().testTag("auth_cancel_button"),
          )
        },
      )
    }

    is AuthFlowState.PhoneAuthorization -> {
      AuthStateCard(
        device = state.device,
        title = stringResource(R.string.auth_authorize_title),
        body = stringResource(R.string.auth_authorize_body),
        testTag = "auth_state_phone_authorization",
        visual = {
          Icon(
            imageVector = Icons.Rounded.Lock,
            contentDescription = null,
            tint = colors.textPrimary,
            modifier = Modifier.size(30.dp),
          )
        },
        actions = {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            SecondaryActionButton(
              text = stringResource(R.string.action_cancel),
              onClick = onCancel,
              modifier = Modifier.weight(1f).testTag("auth_cancel_button"),
            )
            PrimaryActionButton(
              text = stringResource(R.string.auth_approve),
              onClick = onApproveAuthorization,
              modifier = Modifier.weight(1f).testTag("auth_approve_button"),
            )
          }
        },
      )
    }

    is AuthFlowState.BiometricRequired -> {
      AuthStateCard(
        device = state.device,
        title = stringResource(R.string.auth_biometric_title),
        body = stringResource(R.string.auth_biometric_body),
        testTag = "auth_state_biometric_required",
        visual = {
          Icon(
            imageVector = Icons.Rounded.Fingerprint,
            contentDescription = null,
            tint = colors.accent,
            modifier = Modifier.size(34.dp),
          )
        },
        actions = {
          SecondaryActionButton(
            text = stringResource(R.string.action_close),
            onClick = onClose,
            modifier = Modifier.fillMaxWidth().testTag("auth_close_button"),
          )
        },
      )
    }

    is AuthFlowState.Succeeded -> {
      AuthStateCard(
        device = state.device,
        title = stringResource(R.string.auth_success_title),
        body = stringResource(R.string.auth_success_body),
        testTag = "auth_state_succeeded",
        accentColor = colors.statusPositive,
        visual = {
          Icon(
            imageVector = Icons.Rounded.Check,
            contentDescription = null,
            tint = colors.statusPositive,
            modifier = Modifier.size(32.dp),
          )
        },
        actions = {
          PrimaryActionButton(
            text = stringResource(R.string.action_done),
            onClick = onClose,
            modifier = Modifier.fillMaxWidth().testTag("auth_done_button"),
          )
        },
      )
    }

    is AuthFlowState.Failed -> {
      AuthStateCard(
        device = state.device,
        title = stringResource(R.string.auth_failed_title),
        body = state.reason,
        testTag = "auth_state_failed",
        accentColor = colors.statusError,
        visual = {
          Icon(
            imageVector = Icons.Rounded.ErrorOutline,
            contentDescription = null,
            tint = colors.statusError,
            modifier = Modifier.size(32.dp),
          )
        },
        actions = {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            SecondaryActionButton(
              text = stringResource(R.string.action_close),
              onClick = onClose,
              modifier = Modifier.weight(1f).testTag("auth_close_button"),
            )
            PrimaryActionButton(
              text = stringResource(R.string.action_retry),
              onClick = onRetry,
              modifier = Modifier.weight(1f).testTag("auth_retry_button"),
            )
          }
        },
      )
    }

    is AuthFlowState.Cancelled -> {
      AuthStateCard(
        device = state.device,
        title = stringResource(R.string.auth_cancelled_title),
        body = stringResource(R.string.auth_cancelled_body),
        testTag = "auth_state_cancelled",
        visual = {
          Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = null,
            tint = colors.textSecondary,
            modifier = Modifier.size(30.dp),
          )
        },
        actions = {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            SecondaryActionButton(
              text = stringResource(R.string.action_close),
              onClick = onClose,
              modifier = Modifier.weight(1f).testTag("auth_close_button"),
            )
            PrimaryActionButton(
              text = stringResource(R.string.action_retry),
              onClick = onRetry,
              modifier = Modifier.weight(1f).testTag("auth_retry_button"),
            )
          }
        },
      )
    }

    is AuthFlowState.ConnectionUnavailable -> {
      AuthStateCard(
        device = state.device,
        title = stringResource(R.string.auth_unavailable_title),
        body = state.reason,
        testTag = "auth_state_connection_unavailable",
        visual = {
          Icon(
            imageVector = Icons.Rounded.WifiOff,
            contentDescription = null,
            tint = colors.textSecondary,
            modifier = Modifier.size(30.dp),
          )
        },
        actions = {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            SecondaryActionButton(
              text = stringResource(R.string.action_close),
              onClick = onClose,
              modifier = Modifier.weight(1f).testTag("auth_close_button"),
            )
            PrimaryActionButton(
              text = stringResource(R.string.action_retry),
              onClick = onRetry,
              modifier = Modifier.weight(1f).testTag("auth_retry_button"),
            )
          }
        },
      )
    }

    is AuthFlowState.DeviceNotPaired -> {
      AuthStateCard(
        device = state.device,
        title = stringResource(R.string.auth_not_paired_title),
        body = stringResource(R.string.auth_not_paired_body),
        testTag = "auth_state_not_paired",
        visual = {
          Icon(
            imageVector = Icons.Rounded.LinkOff,
            contentDescription = null,
            tint = colors.textSecondary,
            modifier = Modifier.size(30.dp),
          )
        },
        actions = {
          PrimaryActionButton(
            text = stringResource(R.string.action_close),
            onClick = onClose,
            modifier = Modifier.fillMaxWidth().testTag("auth_close_button"),
          )
        },
      )
    }
  }
}

@Composable
private fun AuthStateCard(
  device: DeviceCard,
  title: String,
  body: String,
  testTag: String,
  accentColor: Color = WalletTheme.colors.textSecondary,
  visual: @Composable () -> Unit,
  actions: @Composable () -> Unit,
) {
  val colors = WalletTheme.colors

  LiquidGlassSurface(
    modifier =
      Modifier.fillMaxWidth()
        .semantics { liveRegion = LiveRegionMode.Polite }
        .testTag(testTag),
    cornerRadius = 28.dp,
    elevation = 16.dp,
    refractionOffsetFraction = 0.42f,
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      LiquidGlassSurface(
        modifier = Modifier.size(72.dp),
        cornerRadius = 36.dp,
        elevation = 8.dp,
        refractionOffsetFraction = 0.3f,
      ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          visual()
        }
      }

      Spacer(modifier = Modifier.height(22.dp))

      Text(
        text = title,
        style = MaterialTheme.typography.headlineSmall,
        color = colors.textPrimary,
        textAlign = TextAlign.Center,
      )
      Spacer(modifier = Modifier.height(8.dp))
      Text(
        text = body,
        style = MaterialTheme.typography.bodyMedium,
        color = colors.textSecondary,
        textAlign = TextAlign.Center,
      )

      Spacer(modifier = Modifier.height(22.dp))
      HorizontalDivider(color = colors.hairline)
      Spacer(modifier = Modifier.height(16.dp))

      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        DeviceIconBadge(
          visualType = device.visualType,
          visualValue = device.visualValue,
          contentDescription = null,
          size = 40.dp,
        )
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = device.name,
            style = MaterialTheme.typography.bodyLarge,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = "${device.category.label} · ${device.pairingState.displayLabel}",
            style = MaterialTheme.typography.bodySmall,
            color = accentColor.copy(alpha = 0.85f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }

      Spacer(modifier = Modifier.height(26.dp))
      actions()
    }
  }
}
