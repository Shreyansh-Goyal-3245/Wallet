package com.example.core.model

enum class DeviceCategory(val label: String, val defaultIconKey: String) {
  LAPTOP("Windows Laptop", "laptop"),
  DESKTOP_PC("Desktop / Tower PC", "tower_pc"),
  GAMING_PC("Gaming PC", "gaming_pc"),
  SMARTPHONE("Smartphone", "phone"),
  TABLET("Tablet", "tablet"),
  SMARTWATCH("Smartwatch", "watch"),
  OTHER("Other Device", "device_generic"),
}

enum class VisualType {
  VECTOR_ICON,
  EMOJI,
}

enum class PairingState(val displayLabel: String) {
  UNPAIRED("Not paired"),
  PAIRED("Paired"),
}

enum class ConnectionState(val displayLabel: String) {
  DISCONNECTED("Not connected"),
  UNAVAILABLE("Unavailable"),
  CONNECTED("Connected"),
}

enum class SecurityState(val displayLabel: String) {
  LOCAL_ONLY("Local only"),
  HARDWARE_BACKED("Keystore backed"),
  HARDWARE_TEE("TEE backed"),
  STRONGBOX("StrongBox backed"),
  SOFTWARE_ONLY("Software keystore"),
}

enum class AuthAvailability(val displayLabel: String) {
  UNAVAILABLE("Unavailable"),
  READY("Ready"),
}

enum class ExecutionMode(val badgeLabel: String) {
  LOCAL_REAL("LOCAL"),
  TRANSPORT_UNAVAILABLE("UNAVAILABLE"),
}

enum class EventType {
  DEVICE_CREATED,
  DEVICE_EDITED,
  DEVICE_REORDERED,
  DEVICE_REMOVED,
  PAIRING_STARTED,
  PAIRING_COMPLETED,
  PAIRING_FAILED,
  PAIRING_CANCELLED,
  AUTH_ATTEMPTED,
  AUTH_SUCCEEDED,
  AUTH_FAILED,
  AUTH_CANCELLED,
  HISTORY_CLEARED,
  DATA_RESET,
}

enum class ThemeMode(val label: String) {
  DARK_TITANIUM("Dark Titanium"),
  LIGHT_METALLIC("Light Metallic"),
}

enum class HistoryFilter(val label: String) {
  ALL("All"),
  DEVICES("Devices"),
  PAIRING("Pairing"),
  AUTH("Auth"),
}

enum class SensitiveAction {
  ADD_DEVICE,
  EDIT_DEVICE,
  REMOVE_DEVICE,
  AUTHENTICATE_DEVICE,
}

data class DeviceCard(
  val id: String,
  val name: String,
  val category: DeviceCategory,
  val visualType: VisualType,
  val visualValue: String,
  val pairingState: PairingState,
  val connectionState: ConnectionState,
  val securityState: SecurityState,
  val authAvailability: AuthAvailability,
  val sortOrder: Int,
  val createdAt: Long,
  val updatedAt: Long,
  val lastActivityAt: Long?,
  val transportAddressReserved: String? = null,
)

data class ActivityLog(
  val id: Long,
  val deviceId: String?,
  val deviceNameSnapshot: String,
  val eventType: EventType,
  val executionMode: ExecutionMode,
  val summary: String,
  val timestamp: Long,
)

data class WalletSettings(
  val themeMode: ThemeMode = ThemeMode.DARK_TITANIUM,
  val motionEnabled: Boolean = true,
  val tiltSensitivity: Float = 0.65f,
  val hapticsEnabled: Boolean = true,
  val biometricActionAuthEnabled: Boolean = true,
  val hasSeededStarter: Boolean = false,
)
