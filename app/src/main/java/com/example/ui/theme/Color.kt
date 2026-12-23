package com.example.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

// Dark Titanium Palette (Default) — deep graphite, near-black, brushed silver, sculptural glass
val ObsidianCanvas = Color(0xFF08090C)
val ElevatedGraphite = Color(0xFF121419)
val CardMetalStartDark = Color(0xFF1D2027)
val CardMetalMidDark = Color(0xFF13151B)
val CardMetalEndDark = Color(0xFF191C22)
val HairlineDark = Color(0xFF23262E)
val HairlineStrongDark = Color(0xFF343844)
val SilverPrimaryDark = Color(0xFFF3F4F7)
val MutedGrayDark = Color(0xFF9095A3)
val SubtleSteelAccentDark = Color(0xFF7B9CE0)
val SubtleEmeraldDark = Color(0xFF3EC482)
val SubtleAmberDark = Color(0xFFD99B38)
val SubtleErrorDark = Color(0xFFE5606A)

// Light Metallic Palette (Optional) — architectural off-white, crystal aluminum, graphite ink
val PlatinumCanvas = Color(0xFFF3F4F8)
val ElevatedLight = Color(0xFFFFFFFF)
val CardMetalStartLight = Color(0xFFEDF0F5)
val CardMetalMidLight = Color(0xFFF9FAFC)
val CardMetalEndLight = Color(0xFFE5E9F0)
val HairlineLight = Color(0xFFDCDEE5)
val HairlineStrongLight = Color(0xFFC0C5D0)
val GraphiteInkLight = Color(0xFF111318)
val MutedSlateLight = Color(0xFF606673)
val SubtleSteelAccentLight = Color(0xFF2E5EA8)
val SubtleEmeraldLight = Color(0xFF187E4A)
val SubtleAmberLight = Color(0xFF9E6208)
val SubtleErrorLight = Color(0xFFB82A36)

@Immutable
data class WalletExtendedColors(
  val isDark: Boolean,
  val canvas: Color,
  val surfaceElevated: Color,
  val hairline: Color,
  val hairlineStrong: Color,
  val cardStart: Color,
  val cardMid: Color,
  val cardEnd: Color,
  val cardBorder: Color,
  val cardSheen: Color,
  val primaryButtonBg: Color,
  val primaryButtonFg: Color,
  val accent: Color,
  val textPrimary: Color,
  val textSecondary: Color,
  val statusPositive: Color,
  val statusWarning: Color,
  val statusError: Color,
  val bottomBarSurface: Color,
  // Liquid Glass optical tokens
  val glassFillTop: Color,
  val glassFillBottom: Color,
  val glassSpecular: Color,
  val glassRefraction: Color,
  val glassRimStart: Color,
  val glassRimMid: Color,
  val glassRimEnd: Color,
  val glassPillTop: Color,
  val glassPillBottom: Color,
  val glassPillBorder: Color,
  val glassShadow: Color,
  val ambientLightTop: Color,
  val ambientLightBottom: Color,
)

val DarkWalletColors =
  WalletExtendedColors(
    isDark = true,
    canvas = ObsidianCanvas,
    surfaceElevated = ElevatedGraphite,
    hairline = HairlineDark,
    hairlineStrong = HairlineStrongDark,
    cardStart = CardMetalStartDark,
    cardMid = CardMetalMidDark,
    cardEnd = CardMetalEndDark,
    cardBorder = Color(0xFF2E323C),
    cardSheen = Color.White.copy(alpha = 0.085f),
    primaryButtonBg = SilverPrimaryDark,
    primaryButtonFg = ObsidianCanvas,
    accent = SubtleSteelAccentDark,
    textPrimary = SilverPrimaryDark,
    textSecondary = MutedGrayDark,
    statusPositive = SubtleEmeraldDark,
    statusWarning = SubtleAmberDark,
    statusError = SubtleErrorDark,
    bottomBarSurface = Color(0xB8121419),
    glassFillTop = Color(0xC2212630),
    glassFillBottom = Color(0xB511141B),
    glassSpecular = Color.White.copy(alpha = 0.26f),
    glassRefraction = Color(0xFFB8C9E8).copy(alpha = 0.11f),
    glassRimStart = Color.White.copy(alpha = 0.36f),
    glassRimMid = Color.White.copy(alpha = 0.10f),
    glassRimEnd = Color(0xFF9EB4DC).copy(alpha = 0.22f),
    glassPillTop = Color.White.copy(alpha = 0.22f),
    glassPillBottom = Color.White.copy(alpha = 0.08f),
    glassPillBorder = Color.White.copy(alpha = 0.28f),
    glassShadow = Color.Black.copy(alpha = 0.44f),
    ambientLightTop = Color(0xFF283244).copy(alpha = 0.34f),
    ambientLightBottom = Color(0xFF1F2735).copy(alpha = 0.26f),
  )

val LightWalletColors =
  WalletExtendedColors(
    isDark = false,
    canvas = PlatinumCanvas,
    surfaceElevated = ElevatedLight,
    hairline = HairlineLight,
    hairlineStrong = HairlineStrongLight,
    cardStart = CardMetalStartLight,
    cardMid = CardMetalMidLight,
    cardEnd = CardMetalEndLight,
    cardBorder = Color(0xFFCFD4DE),
    cardSheen = Color.White.copy(alpha = 0.45f),
    primaryButtonBg = GraphiteInkLight,
    primaryButtonFg = PlatinumCanvas,
    accent = SubtleSteelAccentLight,
    textPrimary = GraphiteInkLight,
    textSecondary = MutedSlateLight,
    statusPositive = SubtleEmeraldLight,
    statusWarning = SubtleAmberLight,
    statusError = SubtleErrorLight,
    bottomBarSurface = Color(0xC9FFFFFF),
    glassFillTop = Color(0xD1FFFFFF),
    glassFillBottom = Color(0xBCF2F4F8),
    glassSpecular = Color.White.copy(alpha = 0.88f),
    glassRefraction = Color(0xFF7B9CE0).copy(alpha = 0.10f),
    glassRimStart = Color.White.copy(alpha = 0.96f),
    glassRimMid = Color(0xFFAEB6C4).copy(alpha = 0.26f),
    glassRimEnd = Color(0xFF6B85B5).copy(alpha = 0.24f),
    glassPillTop = Color.White.copy(alpha = 0.96f),
    glassPillBottom = Color(0xFFE6EAF2).copy(alpha = 0.80f),
    glassPillBorder = Color.White.copy(alpha = 0.92f),
    glassShadow = Color(0xFF161D2B).copy(alpha = 0.12f),
    ambientLightTop = Color(0xFFD5DCE8).copy(alpha = 0.54f),
    ambientLightBottom = Color(0xFFDCE2EE).copy(alpha = 0.40f),
  )
