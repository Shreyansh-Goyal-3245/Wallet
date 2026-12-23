package com.example.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.model.ThemeMode
import com.example.core.model.WalletLogger
import com.example.core.model.WalletSettings
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.walletSettingsDataStore: DataStore<Preferences> by
  preferencesDataStore(
    name = "wallet_settings",
    corruptionHandler =
      ReplaceFileCorruptionHandler {
        WalletLogger.warn("SettingsStore", "Preferences file corrupted; restoring safe defaults.")
        emptyPreferences()
      },
  )

interface SettingsRepository {
  val settingsFlow: Flow<WalletSettings>

  suspend fun getSettingsOnce(): WalletSettings

  suspend fun setThemeMode(mode: ThemeMode)

  suspend fun setMotionEnabled(enabled: Boolean)

  suspend fun setTiltSensitivity(sensitivity: Float)

  suspend fun setHapticsEnabled(enabled: Boolean)

  suspend fun setBiometricActionAuthEnabled(enabled: Boolean)

  suspend fun markStarterSeeded()
}

class DataStoreSettingsRepository(private val dataStore: DataStore<Preferences>) :
  SettingsRepository {

  constructor(context: Context) : this(context.applicationContext.walletSettingsDataStore)

  private object Keys {
    val THEME_MODE = stringPreferencesKey("theme_mode")
    val MOTION_ENABLED = booleanPreferencesKey("motion_enabled")
    val TILT_SENSITIVITY = floatPreferencesKey("tilt_sensitivity")
    val HAPTICS_ENABLED = booleanPreferencesKey("haptics_enabled")
    val BIOMETRIC_ACTION_AUTH_ENABLED = booleanPreferencesKey("biometric_action_auth_enabled")
    val HAS_SEEDED_STARTER = booleanPreferencesKey("has_seeded_starter")
  }

  override val settingsFlow: Flow<WalletSettings> =
    dataStore.data
      .catch { exception ->
        if (exception is IOException) {
          WalletLogger.warn("SettingsStore", "IO error reading preferences; using defaults.")
          emit(emptyPreferences())
        } else {
          throw exception
        }
      }
      .map { prefs -> prefs.toWalletSettings() }

  override suspend fun getSettingsOnce(): WalletSettings = settingsFlow.first()

  override suspend fun setThemeMode(mode: ThemeMode) {
    dataStore.edit { it[Keys.THEME_MODE] = mode.name }
  }

  override suspend fun setMotionEnabled(enabled: Boolean) {
    dataStore.edit { it[Keys.MOTION_ENABLED] = enabled }
  }

  override suspend fun setTiltSensitivity(sensitivity: Float) {
    dataStore.edit { it[Keys.TILT_SENSITIVITY] = sensitivity.coerceIn(0.25f, 1.0f) }
  }

  override suspend fun setHapticsEnabled(enabled: Boolean) {
    dataStore.edit { it[Keys.HAPTICS_ENABLED] = enabled }
  }

  override suspend fun setBiometricActionAuthEnabled(enabled: Boolean) {
    dataStore.edit { it[Keys.BIOMETRIC_ACTION_AUTH_ENABLED] = enabled }
  }

  override suspend fun markStarterSeeded() {
    dataStore.edit { it[Keys.HAS_SEEDED_STARTER] = true }
  }

  private fun Preferences.toWalletSettings(): WalletSettings {
    val rawTheme = this[Keys.THEME_MODE]
    val mode =
      runCatching { if (rawTheme != null) ThemeMode.valueOf(rawTheme) else ThemeMode.DARK_TITANIUM }
        .getOrDefault(ThemeMode.DARK_TITANIUM)
    return WalletSettings(
      themeMode = mode,
      motionEnabled = this[Keys.MOTION_ENABLED] ?: true,
      tiltSensitivity = (this[Keys.TILT_SENSITIVITY] ?: 0.65f).coerceIn(0.25f, 1.0f),
      hapticsEnabled = this[Keys.HAPTICS_ENABLED] ?: true,
      biometricActionAuthEnabled = this[Keys.BIOMETRIC_ACTION_AUTH_ENABLED] ?: true,
      hasSeededStarter = this[Keys.HAS_SEEDED_STARTER] ?: false,
    )
  }
}
