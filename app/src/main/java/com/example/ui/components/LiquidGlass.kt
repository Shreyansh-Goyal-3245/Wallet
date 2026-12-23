package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.WalletExtendedColors
import com.example.ui.theme.WalletTheme

/**
 * Physical Liquid Glass surface modifier.
 *
 * Combines:
 *  - Soft diffused ambient drop shadow lifting the surface independently.
 *  - Multi-stop frosted translucent vertical gradient fill.
 *  - Subtle diagonal optical refraction band.
 *  - Razor-thin top inner meniscus highlight simulating curved glass thickness.
 *  - Gradient rim-light edge stroke (specular top-left -> cool metallic bounce bottom-right).
 */
@Composable
fun Modifier.liquidGlassSurface(
  shape: Shape,
  elevation: Dp = 18.dp,
  cornerRadiusDp: Dp = 32.dp,
  colors: WalletExtendedColors = WalletTheme.colors,
  refractionOffsetFraction: Float = 0.35f,
): Modifier =
  this
    .shadow(
      elevation = elevation,
      shape = shape,
      ambientColor = colors.glassShadow,
      spotColor = colors.glassShadow,
    )
    .clip(shape)
    .background(
      brush =
        Brush.verticalGradient(
          colors = listOf(colors.glassFillTop, colors.glassFillBottom),
        ),
      shape = shape,
    )
    .drawBehind {
      val radiusPx = cornerRadiusDp.toPx().coerceAtMost(size.minDimension / 2f)
      // Diagonal optical refraction sheen shifting smoothly across the glass body
      val sheenCenterX = size.width * refractionOffsetFraction.coerceIn(0.12f, 0.88f)
      drawRoundRect(
        brush =
          Brush.radialGradient(
            colors = listOf(colors.glassRefraction, Color.Transparent),
            center = Offset(sheenCenterX, size.height * 0.18f),
            radius = size.maxDimension * 0.62f,
          ),
        cornerRadius = CornerRadius(radiusPx, radiusPx),
      )

      // Subtle inner horizontal meniscus highlight along the top bevel
      val insetX = radiusPx.coerceAtLeast(16.dp.toPx()) * 0.85f
      if (size.width > insetX * 2f) {
        drawLine(
          brush =
            Brush.horizontalGradient(
              colors = listOf(Color.Transparent, colors.glassSpecular, Color.Transparent),
              startX = insetX,
              endX = size.width - insetX,
            ),
          start = Offset(insetX, 1.5.dp.toPx()),
          end = Offset(size.width - insetX, 1.5.dp.toPx()),
          strokeWidth = 1.25.dp.toPx(),
          cap = StrokeCap.Round,
        )
      }

      // Delicate bottom inner bounce reflection
      val bottomInset = radiusPx.coerceAtLeast(18.dp.toPx())
      if (size.width > bottomInset * 2f) {
        drawLine(
          brush =
            Brush.horizontalGradient(
              colors =
                listOf(
                  Color.Transparent,
                  colors.glassRimEnd.copy(alpha = colors.glassRimEnd.alpha * 0.7f),
                  Color.Transparent,
                ),
              startX = bottomInset,
              endX = size.width - bottomInset,
            ),
          start = Offset(bottomInset, size.height - 1.dp.toPx()),
          end = Offset(size.width - bottomInset, size.height - 1.dp.toPx()),
          strokeWidth = 1.dp.toPx(),
          cap = StrokeCap.Round,
        )
      }
    }
    .border(
      width = 1.15.dp,
      brush =
        Brush.linearGradient(
          colors = listOf(colors.glassRimStart, colors.glassRimMid, colors.glassRimEnd),
          start = Offset.Zero,
          end = Offset(600f, 180f),
        ),
      shape = shape,
    )

/**
 * Container with curated Liquid Glass optical depth for stages, dialogs, and cards.
 */
@Composable
fun LiquidGlassSurface(
  modifier: Modifier = Modifier,
  cornerRadius: Dp = 24.dp,
  elevation: Dp = 12.dp,
  refractionOffsetFraction: Float = 0.3f,
  content: @Composable BoxScope.() -> Unit,
) {
  val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
  Box(
    modifier =
      modifier.liquidGlassSurface(
        shape = shape,
        elevation = elevation,
        cornerRadiusDp = cornerRadius,
        refractionOffsetFraction = refractionOffsetFraction,
      ),
    content = content,
  )
}

/**
 * Sculptural circular Liquid Glass icon button (guaranteed 48dp touch target).
 */
@Composable
fun LiquidGlassIconButton(
  icon: ImageVector,
  contentDescription: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  tint: Color = WalletTheme.colors.textPrimary,
) {
  val colors = WalletTheme.colors
  val shape = CircleShape
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()
  val pressScale by
    animateFloatAsState(
      targetValue = if (isPressed && enabled) 0.92f else 1f,
      animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
      label = "glass_icon_press_scale",
    )
  Box(
    modifier =
      modifier
        .size(48.dp)
        .graphicsLayer {
          scaleX = pressScale
          scaleY = pressScale
        }
        .liquidGlassSurface(
          shape = shape,
          elevation = 8.dp,
          cornerRadiusDp = 24.dp,
          colors = colors,
          refractionOffsetFraction = 0.28f,
        )
        .clickable(
          enabled = enabled,
          role = Role.Button,
          interactionSource = interactionSource,
          indication = ripple(bounded = true, color = colors.textPrimary.copy(alpha = 0.16f)),
          onClick = onClick,
        ),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = contentDescription,
      tint = if (enabled) tint else colors.textSecondary.copy(alpha = 0.45f),
      modifier = Modifier.size(21.dp),
    )
  }
}

/**
 * Expressive floating Liquid Glass bottom navigation dock.
 *
 * Floats independently above system gesture/navigation bars with translucent frosted depth,
 * curved glass rim refraction, top meniscus highlight, and a spring-physics sliding selection
 * pill that tracks the active destination smoothly.
 */
data class GlassDockItem(
  val route: String,
  val label: String,
  val selectedIcon: ImageVector,
  val unselectedIcon: ImageVector,
  val testTag: String,
)

@Composable
fun LiquidGlassBottomDock(
  items: List<GlassDockItem>,
  selectedIndex: Int,
  onSelect: (GlassDockItem) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = WalletTheme.colors
  val safeIndex = selectedIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
  val dockShape = remember { RoundedCornerShape(34.dp) }
  val refractionFraction by
    animateFloatAsState(
      targetValue =
        if (items.size <= 1) 0.5f else 0.18f + (safeIndex.toFloat() / (items.size - 1)) * 0.64f,
      animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessLow),
      label = "dock_refraction_pos",
    )

  Box(
    modifier =
      modifier
        .fillMaxWidth()
        .windowInsetsPadding(WindowInsets.navigationBars)
        .padding(horizontal = 18.dp, vertical = 10.dp),
    contentAlignment = Alignment.Center,
  ) {
    BoxWithConstraints(
      modifier =
        Modifier.widthIn(max = 460.dp)
          .fillMaxWidth()
          .height(68.dp)
          .liquidGlassSurface(
            shape = dockShape,
            elevation = 22.dp,
            cornerRadiusDp = 34.dp,
            colors = colors,
            refractionOffsetFraction = refractionFraction,
          )
          .padding(horizontal = 6.dp, vertical = 6.dp)
          .testTag("liquid_glass_bottom_dock"),
    ) {
      val slotCount = items.size.coerceAtLeast(1)
      val slotWidth = maxWidth / slotCount
      val pillOffsetX by
        animateDpAsState(
          targetValue = slotWidth * safeIndex,
          animationSpec =
            spring(
              dampingRatio = 0.70f,
              stiffness = Spring.StiffnessMediumLow,
            ),
          label = "dock_pill_offset",
        )

      // Sliding liquid selection lens
      Box(
        modifier =
          Modifier.offset(x = pillOffsetX)
            .width(slotWidth)
            .fillMaxHeight()
            .padding(horizontal = 2.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(
              Brush.verticalGradient(
                colors = listOf(colors.glassPillTop, colors.glassPillBottom),
              )
            )
            .drawBehind {
              // Inner curved glass lens top gleam
              val inset = 14.dp.toPx()
              if (size.width > inset * 2f) {
                drawLine(
                  brush =
                    Brush.horizontalGradient(
                      colors =
                        listOf(
                          Color.Transparent,
                          colors.glassSpecular.copy(alpha = if (colors.isDark) 0.42f else 0.95f),
                          Color.Transparent,
                        ),
                      startX = inset,
                      endX = size.width - inset,
                    ),
                  start = Offset(inset, 1.2.dp.toPx()),
                  end = Offset(size.width - inset, 1.2.dp.toPx()),
                  strokeWidth = 1.dp.toPx(),
                  cap = StrokeCap.Round,
                )
              }
            }
            .border(
              width = 0.9.dp,
              color = colors.glassPillBorder,
              shape = RoundedCornerShape(28.dp),
            )
      )

      // Tab items
      Row(modifier = Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        items.forEachIndexed { index, item ->
          val isSelected = index == safeIndex
          val iconTint by
            animateColorAsState(
              targetValue = if (isSelected) colors.textPrimary else colors.textSecondary,
              animationSpec = tween(durationMillis = 180),
              label = "dock_icon_tint_$index",
            )
          val iconScale by
            animateFloatAsState(
              targetValue = if (isSelected) 1.07f else 0.96f,
              animationSpec =
                spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
              label = "dock_icon_scale_$index",
            )

          Column(
            modifier =
              Modifier.weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(28.dp))
                .clickable(
                  interactionSource = remember { MutableInteractionSource() },
                  indication =
                    ripple(bounded = true, color = colors.textPrimary.copy(alpha = 0.14f)),
                  role = Role.Tab,
                  onClick = { onSelect(item) },
                )
                .semantics {
                  selected = isSelected
                  contentDescription = item.label
                }
                .testTag(item.testTag),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
          ) {
            Icon(
              imageVector = if (isSelected) item.selectedIcon else item.unselectedIcon,
              contentDescription = null,
              tint = iconTint,
              modifier =
                Modifier.size(21.dp).graphicsLayer {
                  scaleX = iconScale
                  scaleY = iconScale
                },
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
              text = item.label,
              style =
                MaterialTheme.typography.labelSmall.copy(
                  fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                ),
              color = iconTint,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }
  }
}

/**
 * Matching floating Liquid Glass rail for expanded tablet/foldable screens.
 */
@Composable
fun LiquidGlassNavigationRail(
  items: List<GlassDockItem>,
  selectedIndex: Int,
  onSelect: (GlassDockItem) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = WalletTheme.colors
  val railShape = remember { RoundedCornerShape(30.dp) }
  val safeIndex = selectedIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))

  Box(
    modifier = modifier.fillMaxHeight().padding(start = 14.dp, top = 20.dp, bottom = 20.dp),
    contentAlignment = Alignment.CenterStart,
  ) {
    Column(
      modifier =
        Modifier.width(78.dp)
          .liquidGlassSurface(
            shape = railShape,
            elevation = 18.dp,
            cornerRadiusDp = 30.dp,
            colors = colors,
            refractionOffsetFraction = 0.5f,
          )
          .padding(vertical = 12.dp, horizontal = 6.dp)
          .testTag("liquid_glass_nav_rail"),
      verticalArrangement = Arrangement.spacedBy(8.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      items.forEachIndexed { index, item ->
        val isSelected = index == safeIndex
        val tint by
          animateColorAsState(
            targetValue = if (isSelected) colors.textPrimary else colors.textSecondary,
            animationSpec = tween(180),
            label = "rail_tint_$index",
          )
        Column(
          modifier =
            Modifier.fillMaxWidth()
              .heightIn(min = 56.dp)
              .clip(RoundedCornerShape(22.dp))
              .then(
                if (isSelected) {
                  Modifier.background(
                      Brush.verticalGradient(
                        listOf(colors.glassPillTop, colors.glassPillBottom)
                      )
                    )
                    .border(0.9.dp, colors.glassPillBorder, RoundedCornerShape(22.dp))
                } else {
                  Modifier
                }
              )
              .clickable(
                role = Role.Tab,
                onClick = { onSelect(item) },
              )
              .semantics {
                selected = isSelected
                contentDescription = item.label
              }
              .padding(vertical = 8.dp)
              .testTag(item.testTag),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.Center,
        ) {
          Icon(
            imageVector = if (isSelected) item.selectedIcon else item.unselectedIcon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(21.dp),
          )
          Spacer(modifier = Modifier.height(3.dp))
          Text(
            text = item.label,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}

/**
 * Animated sliding Liquid Glass segmented toggle used for Theme & Pairing mode selectors.
 */
@Composable
fun LiquidGlassSegmentedControl(
  options: List<String>,
  selectedIndex: Int,
  onSelect: (Int) -> Unit,
  modifier: Modifier = Modifier,
  optionTestTags: List<String> = emptyList(),
) {
  val colors = WalletTheme.colors
  val safeIndex = selectedIndex.coerceIn(0, (options.size - 1).coerceAtLeast(0))
  val trackShape = remember { RoundedCornerShape(16.dp) }

  BoxWithConstraints(
    modifier =
      modifier
        .heightIn(min = 50.dp)
        .liquidGlassSurface(
          shape = trackShape,
          elevation = 6.dp,
          cornerRadiusDp = 16.dp,
          colors = colors,
          refractionOffsetFraction =
            if (options.size <= 1) 0.5f else 0.25f + (safeIndex.toFloat() / (options.size - 1)) * 0.5f,
        )
        .padding(4.dp),
  ) {
    val count = options.size.coerceAtLeast(1)
    val segmentWidth = maxWidth / count
    val pillOffset by
      animateDpAsState(
        targetValue = segmentWidth * safeIndex,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "segment_pill_offset",
      )

    Box(
      modifier =
        Modifier.offset(x = pillOffset)
          .width(segmentWidth)
          .height(42.dp)
          .clip(RoundedCornerShape(12.dp))
          .background(
            Brush.verticalGradient(
              listOf(colors.glassPillTop, colors.glassPillBottom)
            )
          )
          .border(0.9.dp, colors.glassPillBorder, RoundedCornerShape(12.dp))
    )

    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      options.forEachIndexed { idx, label ->
        val isSelected = idx == safeIndex
        val textColor by
          animateColorAsState(
            targetValue = if (isSelected) colors.textPrimary else colors.textSecondary,
            animationSpec = tween(160),
            label = "segment_text_$idx",
          )
        Box(
          modifier =
            Modifier.weight(1f)
              .heightIn(min = 42.dp)
              .clip(RoundedCornerShape(12.dp))
              .clickable(
                role = Role.Tab,
                onClick = { onSelect(idx) },
              )
              .semantics { selected = isSelected }
              .then(
                optionTestTags.getOrNull(idx)?.let { Modifier.testTag(it) } ?: Modifier
              ),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = label,
            style =
              MaterialTheme.typography.labelLarge.copy(
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
              ),
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}

/**
 * Helper to draw a subtle radial ambient glow inside a glass container using Canvas coordinates.
 */
fun androidx.compose.ui.graphics.drawscope.DrawScope.drawGlassAmbientPool(
  center: Offset,
  radius: Float,
  color: Color,
) {
  drawRoundRect(
    brush =
      Brush.radialGradient(
        colors = listOf(color, Color.Transparent),
        center = center,
        radius = radius,
      ),
    topLeft = Offset.Zero,
    size = Size(size.width, size.height),
  )
}
