package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.DevicesOther
import androidx.compose.material.icons.rounded.LaptopMac
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.TabletMac
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.model.VisualType
import com.example.ui.theme.WalletTheme

fun deviceIconForKey(key: String): ImageVector =
  when (key) {
    "laptop" -> Icons.Rounded.LaptopMac
    "tower_pc" -> Icons.Rounded.DesktopWindows
    "gaming_pc" -> Icons.Rounded.SportsEsports
    "phone" -> Icons.Rounded.PhoneAndroid
    "tablet" -> Icons.Rounded.TabletMac
    "watch" -> Icons.Rounded.Watch
    "workstation" -> Icons.Rounded.Computer
    else -> Icons.Rounded.DevicesOther
  }

/**
 * Architectural titanium canvas with delicate studio ambient light pools
 * so translucent Liquid Glass surfaces exhibit subtle depth and refraction.
 */
@Composable
fun WalletCanvas(
  modifier: Modifier = Modifier,
  content: @Composable BoxScope.() -> Unit,
) {
  val colors = WalletTheme.colors
  Box(modifier = modifier.fillMaxSize().background(colors.canvas)) {
    Canvas(modifier = Modifier.fillMaxSize()) {
      drawCircle(
        brush =
          Brush.radialGradient(
            colors = listOf(colors.ambientLightTop, Color.Transparent),
            center = Offset(size.width * 0.2f, size.height * 0.08f),
            radius = size.maxDimension * 0.58f,
          ),
        radius = size.maxDimension * 0.58f,
        center = Offset(size.width * 0.2f, size.height * 0.08f),
      )
      drawCircle(
        brush =
          Brush.radialGradient(
            colors = listOf(colors.ambientLightBottom, Color.Transparent),
            center = Offset(size.width * 0.85f, size.height * 0.92f),
            radius = size.maxDimension * 0.52f,
          ),
        radius = size.maxDimension * 0.52f,
        center = Offset(size.width * 0.85f, size.height * 0.92f),
      )
    }
    content()
  }
}

/**
 * Solid high-contrast primary action button (brushed silver on dark, graphite on light).
 */
@Composable
fun PrimaryActionButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  leadingIcon: ImageVector? = null,
  enabled: Boolean = true,
) {
  val colors = WalletTheme.colors
  Button(
    onClick = onClick,
    enabled = enabled,
    shape = RoundedCornerShape(16.dp),
    colors =
      ButtonDefaults.buttonColors(
        containerColor = colors.primaryButtonBg,
        contentColor = colors.primaryButtonFg,
        disabledContainerColor = colors.hairline,
        disabledContentColor = colors.textSecondary,
      ),
    contentPadding = PaddingValues(horizontal = 22.dp, vertical = 14.dp),
    elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
    modifier = modifier.heightIn(min = 52.dp),
  ) {
    if (leadingIcon != null) {
      Icon(
        imageVector = leadingIcon,
        contentDescription = null,
        modifier = Modifier.size(18.dp),
      )
      Spacer(modifier = Modifier.width(8.dp))
    }
    Text(
      text = text,
      style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

/**
 * Quiet translucent secondary action button.
 */
@Composable
fun SecondaryActionButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  leadingIcon: ImageVector? = null,
  enabled: Boolean = true,
  tint: Color? = null,
) {
  val colors = WalletTheme.colors
  val activeTint = tint ?: colors.textPrimary
  OutlinedButton(
    onClick = onClick,
    enabled = enabled,
    shape = RoundedCornerShape(16.dp),
    border =
      BorderStroke(
        1.dp,
        if (enabled) (tint?.copy(alpha = 0.45f) ?: colors.glassRimStart.copy(alpha = 0.45f))
        else colors.hairline,
      ),
    colors =
      ButtonDefaults.outlinedButtonColors(
        containerColor = colors.glassFillBottom.copy(alpha = if (colors.isDark) 0.42f else 0.65f),
        contentColor = activeTint,
        disabledContentColor = colors.textSecondary.copy(alpha = 0.5f),
      ),
    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 13.dp),
    modifier = modifier.heightIn(min = 50.dp),
  ) {
    if (leadingIcon != null) {
      Icon(imageVector = leadingIcon, contentDescription = null, modifier = Modifier.size(18.dp))
      Spacer(modifier = Modifier.width(8.dp))
    }
    Text(
      text = text,
      style = MaterialTheme.typography.labelLarge,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

/**
 * Minimal inline status indicator: small dot + crisp label.
 */
@Composable
fun StatusDotLabel(
  label: String,
  dotColor: Color,
  modifier: Modifier = Modifier,
  textColor: Color = WalletTheme.colors.textSecondary,
) {
  Row(
    modifier = modifier,
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Box(
      modifier = Modifier.size(6.dp).clip(CircleShape).background(dotColor),
    )
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
      color = textColor,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

/**
 * Sculpted hardware icon or emoji framed inside a subtle glass tile.
 */
@Composable
fun DeviceIconBadge(
  visualType: VisualType,
  visualValue: String,
  contentDescription: String?,
  modifier: Modifier = Modifier,
  size: Dp = 44.dp,
) {
  val colors = WalletTheme.colors
  val badgeShape = RoundedCornerShape(size * 0.30f)
  Box(
    modifier =
      modifier
        .size(size)
        .clip(badgeShape)
        .background(
          Brush.verticalGradient(listOf(colors.glassPillTop, colors.glassPillBottom))
        )
        .border(0.9.dp, colors.glassRimStart.copy(alpha = 0.4f), badgeShape),
    contentAlignment = Alignment.Center,
  ) {
    if (visualType == VisualType.EMOJI) {
      Text(
        text = visualValue.ifBlank { "💻" },
        fontSize = (size.value * 0.48f).sp,
      )
    } else {
      Icon(
        imageVector = deviceIconForKey(visualValue),
        contentDescription = contentDescription,
        tint = colors.textPrimary,
        modifier = Modifier.size(size * 0.52f),
      )
    }
  }
}
