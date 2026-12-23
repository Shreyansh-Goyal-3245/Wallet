package com.example.diagnostics

/**
 * Strictly sanitizes diagnostic strings, exception messages, and stack traces before storing
 * locally or exporting as JSON. Never allows secrets, PINs, passwords, tokens, keys, emails,
 * or full Bluetooth MAC addresses to appear in diagnostic reports.
 */
object DiagnosticSanitizer {
  const val MAX_DESCRIPTION_LENGTH = 500
  const val MAX_EXCEPTION_LENGTH = 600
  const val MAX_STACK_TRACE_LENGTH = 2_400

  private val KEY_VALUE_SECRET_REGEX =
    Regex(
      pattern =
        """(?i)\b(pin|passcode|password|passwd|pwd|secret|token|bearer|apikey|api_key|private_key|credential|auth_token|authorization|session_key|encryption_key|biometric_data|fingerprint_template)\b\s*[:=]\s*("[^"]*"|'[^']*'|[^\s,;}\]]+)""",
    )

  private val BEARER_TOKEN_REGEX =
    Regex("""(?i)\bbearer\s+[A-Za-z0-9._~+/=-]+""")

  private val LONG_HEX_OR_BASE64_REGEX =
    Regex("""\b[A-Za-z0-9+/=_-]{32,}\b""")

  private val EMAIL_REGEX =
    Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")

  private val MAC_ADDRESS_REGEX =
    Regex("""\b([0-9A-Fa-f]{2}):([0-9A-Fa-f]{2}):([0-9A-Fa-f]{2}):([0-9A-Fa-f]{2}):([0-9A-Fa-f]{2}):([0-9A-Fa-f]{2})\b""")

  private val NUMERIC_PIN_PHRASE_REGEX =
    Regex("""(?i)\b(pin|passcode|password)\s+(?:is\s+|was\s+)?\d{4,12}\b""")

  fun sanitize(raw: String?, maxLength: Int = MAX_DESCRIPTION_LENGTH): String? {
    if (raw == null) return null
    val cleaned =
      raw
        .replace(BEARER_TOKEN_REGEX, "Bearer [REDACTED]")
        .replace(KEY_VALUE_SECRET_REGEX) { match -> "${match.groupValues[1]}=[REDACTED]" }
        .replace(NUMERIC_PIN_PHRASE_REGEX) { match -> "${match.groupValues[1]} [REDACTED]" }
        .replace(EMAIL_REGEX, "[REDACTED_EMAIL]")
        .replace(MAC_ADDRESS_REGEX) { match ->
          "${match.groupValues[1].uppercase()}:${match.groupValues[2].uppercase()}:**:**:**:${match.groupValues[6].uppercase()}"
        }
        .replace(LONG_HEX_OR_BASE64_REGEX) { match ->
          val token = match.value
          // Preserve Android/Java package or identifier names with dots; redact opaque secrets.
          if (token.contains('.') || token.contains("Bluetooth") || token.contains("Exception") ||
            token.contains("Wallet") || token.contains("Activity") || token.contains("Service") ||
            token.contains("ViewModel")
          ) {
            token
          } else {
            "[REDACTED_SECRET]"
          }
        }
        .trim()

    if (cleaned.isEmpty()) return null
    return if (cleaned.length > maxLength) cleaned.take(maxLength - 1) + "…" else cleaned
  }

  fun formatThrowable(throwable: Throwable?): Pair<String?, String?> {
    if (throwable == null) return null to null
    val details =
      sanitize(
        "${throwable.javaClass.name}: ${throwable.message.orEmpty()}",
        MAX_EXCEPTION_LENGTH,
      )
    val stack =
      sanitize(
        throwable.stackTraceToString(),
        MAX_STACK_TRACE_LENGTH,
      )
    return details to stack
  }
}
