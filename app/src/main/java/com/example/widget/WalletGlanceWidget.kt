package com.example.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.example.MainActivity
import com.example.R
import com.example.core.model.ConnectionState
import com.example.core.model.DeviceCard
import com.example.core.model.PairingState
import com.example.core.model.ThemeMode
import com.example.di.WalletAppContainer
import com.example.ui.navigation.NavRoutes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Snapshot state passed into Glance composition so RemoteViews stay clean and deterministic.
 */
data class WalletWidgetState(
  val primaryDevice: DeviceCard? = null,
  val deviceCount: Int = 0,
  val isDark: Boolean = true,
) {
  val statusLabel: String
    get() {
      val device = primaryDevice ?: return "No devices"
      return when {
        device.pairingState == PairingState.PAIRED &&
          device.connectionState == ConnectionState.CONNECTED -> "Connected"
        device.pairingState == PairingState.PAIRED -> "Paired"
        else -> "Not paired"
      }
    }
}

object WalletWidgetUpdater {
  suspend fun refreshAll(context: Context) {
    runCatching { WalletGlanceWidget().updateAll(context.applicationContext) }
  }
}

/**
 * Stage 2 Wallet Home-Screen Widget built with Jetpack Glance.
 *
 * Adapted to Android RemoteViews limitations with layered Liquid Glass-inspired
 * drawables matching the main app's Dark Titanium and Light Metallic palettes.
 * Never fakes authentication success and never exposes destructive removal controls.
 */
class WalletGlanceWidget : GlanceAppWidget() {

  override val sizeMode: SizeMode = SizeMode.Exact

  override suspend fun provideGlance(context: Context, id: GlanceId) {
    val state =
      withContext(Dispatchers.IO) {
        val container = WalletAppContainer.get(context.applicationContext)
        val settings = container.settingsRepository.getSettingsOnce()
        val devices = container.walletRepository.getAllDevicesOnce()
        WalletWidgetState(
          primaryDevice = devices.firstOrNull(),
          deviceCount = devices.size,
          isDark = settings.themeMode == ThemeMode.DARK_TITANIUM,
        )
      }

    provideContent { WalletWidgetContent(context = context, state = state) }
  }
}

@Composable
private fun WalletWidgetContent(context: Context, state: WalletWidgetState) {
  val size = LocalSize.current
  val isCompact = size.width < 220.dp || size.height < 120.dp

  val bgRes = if (state.isDark) R.drawable.widget_glass_bg_dark else R.drawable.widget_glass_bg_light
  val primaryBtnBg =
    if (state.isDark) R.drawable.widget_primary_btn_dark else R.drawable.widget_primary_btn_light
  val secondaryBtnBg =
    if (state.isDark) R.drawable.widget_secondary_btn_dark else R.drawable.widget_secondary_btn_light

  val textPrimary =
    ColorProvider(if (state.isDark) Color(0xFFF3F4F7) else Color(0xFF111318))
  val textSecondary =
    ColorProvider(if (state.isDark) Color(0xFF9095A3) else Color(0xFF606673))
  val primaryBtnText =
    ColorProvider(if (state.isDark) Color(0xFF08090C) else Color(0xFFF3F4F8))
  val secondaryBtnText = textPrimary

  val addDeviceIntent =
    Intent(context, MainActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
      putExtra(MainActivity.EXTRA_START_ROUTE, NavRoutes.ADD)
    }

  val openHomeIntent =
    Intent(context, MainActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }

  Box(
    modifier =
      GlanceModifier.fillMaxSize()
        .background(ImageProvider(bgRes))
        .cornerRadius(26.dp)
        .padding(if (isCompact) 14.dp else 18.dp),
    contentAlignment = Alignment.Center,
  ) {
    val device = state.primaryDevice
    if (device == null) {
      // Honest minimal empty state matching the main app
      Column(
        modifier = GlanceModifier.fillMaxSize().clickable(actionStartActivity(openHomeIntent)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.Start,
      ) {
        Text(
          text = "Wallet",
          style =
            TextStyle(
              color = textSecondary,
              fontSize = 12.sp,
              fontWeight = FontWeight.Medium,
            ),
        )
        Spacer(modifier = GlanceModifier.height(4.dp))
        Text(
          text = "No devices",
          style =
            TextStyle(
              color = textPrimary,
              fontSize = if (isCompact) 16.sp else 19.sp,
              fontWeight = FontWeight.Bold,
            ),
          maxLines = 1,
        )
        Spacer(modifier = GlanceModifier.height(if (isCompact) 10.dp else 14.dp))
        Box(
          modifier =
            GlanceModifier.fillMaxWidth()
              .background(ImageProvider(primaryBtnBg))
              .cornerRadius(14.dp)
              .clickable(actionStartActivity(addDeviceIntent))
              .padding(vertical = 10.dp, horizontal = 14.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = "Add Device",
            style =
              TextStyle(
                color = primaryBtnText,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
              ),
            maxLines = 1,
          )
        }
      }
    } else {
      val authIntent =
        Intent(context, WidgetAuthActivity::class.java).apply {
          flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
          putExtra(WidgetAuthActivity.EXTRA_DEVICE_ID, device.id)
        }

      Column(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = Alignment.Vertical.CenterVertically,
      ) {
        Row(
          modifier = GlanceModifier.fillMaxWidth().clickable(actionStartActivity(openHomeIntent)),
          verticalAlignment = Alignment.Vertical.CenterVertically,
        ) {
          Column(modifier = GlanceModifier.defaultWeight()) {
            Text(
              text = device.name,
              style =
                TextStyle(
                  color = textPrimary,
                  fontSize = if (isCompact) 15.sp else 18.sp,
                  fontWeight = FontWeight.Bold,
                ),
              maxLines = 1,
            )
            Spacer(modifier = GlanceModifier.height(2.dp))
            Text(
              text = "${device.category.label} · ${state.statusLabel}",
              style =
                TextStyle(
                  color = textSecondary,
                  fontSize = 11.sp,
                  fontWeight = FontWeight.Normal,
                ),
              maxLines = 1,
            )
          }
        }

        Spacer(modifier = GlanceModifier.height(if (isCompact) 10.dp else 14.dp))

        Row(
          modifier = GlanceModifier.fillMaxWidth(),
          verticalAlignment = Alignment.Vertical.CenterVertically,
        ) {
          Box(
            modifier =
              GlanceModifier.defaultWeight()
                .background(ImageProvider(primaryBtnBg))
                .cornerRadius(14.dp)
                .clickable(actionStartActivity(authIntent))
                .padding(vertical = 10.dp, horizontal = 12.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = "Authenticate",
              style =
                TextStyle(
                  color = primaryBtnText,
                  fontSize = 13.sp,
                  fontWeight = FontWeight.Bold,
                ),
              maxLines = 1,
            )
          }

          Spacer(modifier = GlanceModifier.width(8.dp))

          Box(
            modifier =
              GlanceModifier.background(ImageProvider(secondaryBtnBg))
                .cornerRadius(14.dp)
                .clickable(actionStartActivity(addDeviceIntent))
                .padding(vertical = 10.dp, horizontal = 14.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = "Add",
              style =
                TextStyle(
                  color = secondaryBtnText,
                  fontSize = 13.sp,
                  fontWeight = FontWeight.Medium,
                ),
              maxLines = 1,
            )
          }
        }
      }
    }
  }
}
