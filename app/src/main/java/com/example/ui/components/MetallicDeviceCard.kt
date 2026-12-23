package com.example.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.model.ConnectionState
import com.example.core.model.DeviceCard
import com.example.core.model.PairingState
import com.example.sensors.TiltState
import com.example.ui.theme.WalletTheme

/**
 * Refined brushed-titanium card with Liquid Glass rim highlights and lifecycle-aware tilt sheen.
 * Shows honest real-product state only — never fake pairing or fake connection states.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MetallicDeviceCard(
  device: DeviceCard,
  tiltProvider: () -> TiltState,
  onClick: () -> Unit,
  onLongClick: () -> Unit,
  modifier: Modifier = Modifier,
  interactive: Boolean = true,
  compactPreview: Boolean = false,
  isLiveConnected: Boolean = false,
) {
  val colors = WalletTheme.colors
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()
  val pressScale by
    animateFloatAsState(
      targetValue = if (isPressed && interactive) 0.978f else 1f,
      animationSpec =
        spring(
          dampingRatio = Spring.DampingRatioNoBouncy,
          stiffness = Spring.StiffnessMedium,
        ),
      label = "card_press_scale",
    )

  val cardShape = remember { RoundedCornerShape(22.dp) }
  val metallicBrush =
    remember(colors.cardStart, colors.cardMid, colors.cardEnd) {
      Brush.linearGradient(
        colors = listOf(colors.cardStart, colors.cardMid, colors.cardEnd),
        start = Offset.Zero,
        end = Offset(720f, 380f),
      )
    }

  val isPaired = device.pairingState == PairingState.PAIRED
  val isConnected = isPaired && (isLiveConnected || device.connectionState == ConnectionState.CONNECTED)
  val statusLabel =
    when {
      isConnected -> "Connected"
      isPaired -> "Disconnected"
      else -> "Not paired"
    }
  val statusColor =
    when {
      isConnected -> colors.statusPositive
      isPaired -> colors.textSecondary
      else -> colors.textSecondary.copy(alpha = 0.65f)
    }

  val a11ySummary = "${device.name}, ${device.category.label}. Status: $statusLabel."

  Box(
    modifier =
      modifier
        .fillMaxWidth()
        .heightIn(min = if (compactPreview) 132.dp else 148.dp)
        .graphicsLayer {
          val tilt = tiltProvider()
          rotationX = -tilt.pitchDeg * 0.62f
          rotationY = tilt.rollDeg * 0.62f
          scaleX = pressScale
          scaleY = pressScale
          cameraDistance = 16f * density
        }
        .shadow(
          elevation = 12.dp,
          shape = cardShape,
          ambientColor = colors.glassShadow,
          spotColor = colors.glassShadow,
        )
        .clip(cardShape)
        .background(metallicBrush)
        .border(
          width = 1.dp,
          brush =
            Brush.linearGradient(
              colors = listOf(colors.glassRimStart, colors.cardBorder, colors.glassRimEnd),
              start = Offset.Zero,
              end = Offset(700f, 320f),
            ),
          shape = cardShape,
        )
        .semantics(mergeDescendants = true) { contentDescription = a11ySummary }
        .then(
          if (interactive) {
            Modifier.combinedClickable(
              interactionSource = interactionSource,
              indication = null,
              role = Role.Button,
              onClick = onClick,
              onLongClick = onLongClick,
            )
          } else {
            Modifier
          }
        )
        .testTag("device_card_${device.id}")
  ) {
    // Moving brushed-titanium specular sheen + subtle top glass meniscus edge
    Canvas(modifier = Modifier.fillMaxSize()) {
      val tilt = tiltProvider()
      val highlightX = size.width * (0.45f - (tilt.rollDeg / 28f)).coerceIn(0.14f, 0.86f)
      val highlightY = size.height * (0.24f + (tilt.pitchDeg / 28f)).coerceIn(0.10f, 0.80f)
      drawCircle(
        brush =
          Brush.radialGradient(
            colors = listOf(colors.cardSheen, Color.Transparent),
            center = Offset(highlightX, highlightY),
            radius = size.maxDimension * 0.68f,
          ),
        radius = size.maxDimension * 0.68f,
        center = Offset(highlightX, highlightY),
      )

      val inset = 22.dp.toPx()
      if (size.width > inset * 2f) {
        drawLine(
          brush =
            Brush.horizontalGradient(
              colors = listOf(Color.Transparent, colors.glassSpecular.copy(alpha = 0.65f), Color.Transparent),
              startX = inset,
              endX = size.width - inset,
            ),
          start = Offset(inset, 1.dp.toPx()),
          end = Offset(size.width - inset, 1.dp.toPx()),
          strokeWidth = 1.dp.toPx(),
          cap = StrokeCap.Round,
        )
      }
    }

    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp),
      verticalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        DeviceIconBadge(
          visualType = device.visualType,
          visualValue = device.visualValue,
          contentDescription = null,
          size = 44.dp,
        )
        StatusDotLabel(
          label = statusLabel,
          dotColor = statusColor,
          modifier = Modifier.padding(start = 12.dp),
        )
      }

      Spacer(modifier = Modifier.height(22.dp))

      Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = device.name,
          style = MaterialTheme.typography.titleLarge,
          color = colors.textPrimary,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = device.category.label,
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}
