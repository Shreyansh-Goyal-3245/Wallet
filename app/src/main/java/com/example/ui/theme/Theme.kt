package com.example.ui.theme

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.example.core.model.ThemeMode

private val WalletDarkColorScheme =
  darkColorScheme(
    primary = SilverPrimaryDark,
    onPrimary = ObsidianCanvas,
    primaryContainer = Color(0xFF23252C),
    onPrimaryContainer = SilverPrimaryDark,
    secondary = MutedGrayDark,
    onSecondary = ObsidianCanvas,
    secondaryContainer = ElevatedGraphite,
    onSecondaryContainer = SilverPrimaryDark,
    tertiary = SubtleEmeraldDark,
    onTertiary = ObsidianCanvas,
    background = ObsidianCanvas,
    onBackground = SilverPrimaryDark,
    surface = ElevatedGraphite,
    onSurface = SilverPrimaryDark,
    surfaceVariant = Color(0xFF191B20),
    onSurfaceVariant = MutedGrayDark,
    outline = HairlineStrongDark,
    outlineVariant = HairlineDark,
    error = SubtleErrorDark,
    onError = Color.White,
  )

private val WalletLightColorScheme =
  lightColorScheme(
    primary = GraphiteInkLight,
    onPrimary = PlatinumCanvas,
    primaryContainer = Color(0xFFE4E6EC),
    onPrimaryContainer = GraphiteInkLight,
    secondary = MutedSlateLight,
    onSecondary = Color.White,
    secondaryContainer = ElevatedLight,
    onSecondaryContainer = GraphiteInkLight,
    tertiary = SubtleEmeraldLight,
    onTertiary = Color.White,
    background = PlatinumCanvas,
    onBackground = GraphiteInkLight,
    surface = ElevatedLight,
    onSurface = GraphiteInkLight,
    surfaceVariant = Color(0xFFEBEDF2),
    onSurfaceVariant = MutedSlateLight,
    outline = HairlineStrongLight,
    outlineVariant = HairlineLight,
    error = SubtleErrorLight,
    onError = Color.White,
  )

val LocalWalletColors = staticCompositionLocalOf { DarkWalletColors }

object WalletTheme {
  val colors: WalletExtendedColors
    @Composable @ReadOnlyComposable get() = LocalWalletColors.current
}

@Composable
fun WalletTheme(
  themeMode: ThemeMode = ThemeMode.DARK_TITANIUM,
  content: @Composable () -> Unit,
) {
  val isDark = themeMode == ThemeMode.DARK_TITANIUM
  val colorScheme = if (isDark) WalletDarkColorScheme else WalletLightColorScheme
  val extendedColors = if (isDark) DarkWalletColors else LightWalletColors

  val view = LocalView.current
  if (!view.isInEditMode) {
    SideEffect {
      val window = (view.context as? Activity)?.window ?: return@SideEffect
      val controller = WindowCompat.getInsetsController(window, view)
      controller.isAppearanceLightStatusBars = !isDark
      controller.isAppearanceLightNavigationBars = !isDark
    }
  }

  CompositionLocalProvider(LocalWalletColors provides extendedColors) {
    MaterialTheme(
      colorScheme = colorScheme,
      typography = WalletTypography,
      shapes = WalletShapes,
      content = content,
    )
  }
}
