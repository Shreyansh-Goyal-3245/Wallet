package com.example.core.model

object DeviceValidation {
  const val MAX_NAME_LENGTH = 32

  sealed interface ValidationResult {
    data class Valid(val sanitized: String) : ValidationResult

    data class Invalid(val reason: Reason) : ValidationResult

    enum class Reason {
      EMPTY,
      TOO_LONG,
      CONTROL_CHARACTERS,
    }
  }

  fun validateName(raw: String): ValidationResult {
    if (raw.any { it.isISOControl() && it != '\t' && it != ' ' }) {
      return ValidationResult.Invalid(ValidationResult.Reason.CONTROL_CHARACTERS)
    }
    val trimmed = raw.trim().replace(Regex("\\s+"), " ")
    return when {
      trimmed.isEmpty() -> ValidationResult.Invalid(ValidationResult.Reason.EMPTY)
      trimmed.length > MAX_NAME_LENGTH -> ValidationResult.Invalid(ValidationResult.Reason.TOO_LONG)
      else -> ValidationResult.Valid(trimmed)
    }
  }
}

object DeviceIconCatalog {
  data class IconOption(val key: String, val label: String)

  val defaultIcons: List<IconOption> =
    listOf(
      IconOption("laptop", "Laptop"),
      IconOption("tower_pc", "Tower PC"),
      IconOption("gaming_pc", "Gaming"),
      IconOption("phone", "Phone"),
      IconOption("tablet", "Tablet"),
      IconOption("watch", "Watch"),
      IconOption("workstation", "Home PC"),
      IconOption("device_generic", "Device"),
    )

  val defaultEmojis: List<String> =
    listOf("💻", "🖥️", "🎮", "📱", "⌚", "🔐", "🛡️", "⚡", "🏠", "✨", "🚀", "🧊")
}

object WalletLogger {
  // Strictly avoids logging credentials, keys, biometric states, or raw user-entered device names.
  fun debug(tag: String, message: String) {
    if (com.example.BuildConfig.DEBUG) {
      android.util.Log.d("Wallet/$tag", message)
    }
  }

  fun warn(tag: String, message: String) {
    android.util.Log.w("Wallet/$tag", message)
  }
}
