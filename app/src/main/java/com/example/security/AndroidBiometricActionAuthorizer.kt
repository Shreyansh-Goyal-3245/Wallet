package com.example.security

import android.content.Context
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.example.core.model.SensitiveAction
import com.example.core.ports.ActionAuthorizer
import com.example.core.ports.BiometricStatus
import com.example.data.repository.SettingsRepository
import com.example.diagnostics.DiagnosticSeverity
import com.example.diagnostics.DiagnosticsRecorder
import com.example.diagnostics.NoOpDiagnosticsRecorder
import java.lang.ref.WeakReference
import java.security.Signature
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * WeakReference holder tracking the currently resumed [FragmentActivity] so
 * [AndroidBiometricActionAuthorizer] never leaks Activity references.
 */
object BiometricActivityHost {
  @Volatile private var activeActivityRef: WeakReference<FragmentActivity>? = null

  fun attach(activity: FragmentActivity) {
    activeActivityRef = WeakReference(activity)
  }

  fun detach(activity: FragmentActivity) {
    if (activeActivityRef?.get() === activity) {
      activeActivityRef = null
    }
  }

  fun current(): FragmentActivity? {
    val activity = activeActivityRef?.get() ?: return null
    return if (activity.isFinishing || activity.isDestroyed) null else activity
  }
}

/**
 * Real AndroidX BiometricPrompt action-based authorizer.
 *
 * Strictly enforces:
 * - NO app-launch lock (only [SensitiveAction.ADD_DEVICE], [EDIT_DEVICE], [REMOVE_DEVICE], [AUTHENTICATE_DEVICE]).
 * - Configurable toggle in Security settings for UI-gated actions.
 * - `BIOMETRIC_STRONG` only (no device-credential fallback) for auth-per-use `CryptoObject` keys.
 * - Explicit handling for cancel, lockout, permanent lockout, missing enrollment, and unavailable hardware.
 */
class AndroidBiometricActionAuthorizer(
  context: Context,
  private val settingsRepository: SettingsRepository,
  private val diagnostics: DiagnosticsRecorder = NoOpDiagnosticsRecorder,
) : ActionAuthorizer {

  private val appContext = context.applicationContext

  private val uiAllowedAuthenticators: Int
    get() =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        BiometricManager.Authenticators.BIOMETRIC_STRONG or
          BiometricManager.Authenticators.DEVICE_CREDENTIAL
      } else {
        BiometricManager.Authenticators.BIOMETRIC_STRONG
      }

  override val isBiometricActive: Boolean
    get() = checkHardwareBiometricStatus(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
      BiometricStatus.READY

  override suspend fun currentStatus(): BiometricStatus {
    val settings = settingsRepository.getSettingsOnce()
    if (!settings.biometricActionAuthEnabled) {
      return BiometricStatus.DISABLED_BY_USER
    }
    return checkHardwareBiometricStatus(uiAllowedAuthenticators)
  }

  fun canUseStrongBiometricCrypto(): Boolean =
    checkHardwareBiometricStatus(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
      BiometricStatus.READY

  override suspend fun authorize(action: SensitiveAction): ActionAuthorizer.AuthorizationResult {
    val settings = settingsRepository.getSettingsOnce()
    if (!settings.biometricActionAuthEnabled) {
      return ActionAuthorizer.AuthorizationResult.PermittedPassThrough("DISABLED_BY_SETTING")
    }

    val authenticators = uiAllowedAuthenticators
    val capability = BiometricManager.from(appContext).canAuthenticate(authenticators)
    when (capability) {
      BiometricManager.BIOMETRIC_SUCCESS -> Unit
      BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> {
        diagnostics.record(
          severity = DiagnosticSeverity.WARNING,
          component = "BiometricAuth",
          operation = "authorize(${action.name})",
          errorCode = "BIOMETRIC_NOT_ENROLLED",
          description = "No fingerprint or screen lock is enrolled.",
          retrySafe = false,
        )
        return ActionAuthorizer.AuthorizationResult.BiometricNotEnrolled(
          "No fingerprint or screen lock is enrolled on this phone."
        )
      }
      BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
      BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE,
      BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED,
      BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED -> {
        diagnostics.record(
          severity = DiagnosticSeverity.ERROR,
          component = "BiometricAuth",
          operation = "authorize(${action.name})",
          errorCode = "BIOMETRIC_CAPABILITY_$capability",
          description = "Biometric authentication is unavailable on this device.",
          retrySafe = false,
        )
        return ActionAuthorizer.AuthorizationResult.Unavailable(
          "Biometric authentication is currently unavailable on this device."
        )
      }
      else -> {
        diagnostics.record(
          severity = DiagnosticSeverity.ERROR,
          component = "BiometricAuth",
          operation = "authorize(${action.name})",
          errorCode = "BIOMETRIC_UNKNOWN_$capability",
          description = "Biometric verification could not be started.",
          retrySafe = true,
        )
        return ActionAuthorizer.AuthorizationResult.Unavailable(
          "Biometric verification could not be started."
        )
      }
    }

    val activity =
      withContext(Dispatchers.Main) { BiometricActivityHost.current() }
        ?: return ActionAuthorizer.AuthorizationResult.Unavailable(
          "Open Wallet to confirm this action."
        )

    val (title, subtitle) =
      when (action) {
        SensitiveAction.ADD_DEVICE ->
          "Confirm new device" to "Verify identity to add a device to Wallet."
        SensitiveAction.EDIT_DEVICE ->
          "Confirm device edit" to "Verify identity to update this device."
        SensitiveAction.REMOVE_DEVICE ->
          "Confirm removal" to "Verify identity to remove this device and its key."
        SensitiveAction.AUTHENTICATE_DEVICE ->
          "Authorize device action" to "Verify identity to continue."
      }

    return withContext(Dispatchers.Main) {
      suspendCancellableCoroutine { cont ->
        val executor = ContextCompat.getMainExecutor(activity)
        val callback =
          object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
              if (cont.isActive) {
                val method =
                  if (result.authenticationType == BiometricPrompt.AUTHENTICATION_RESULT_TYPE_DEVICE_CREDENTIAL) {
                    "DEVICE_CREDENTIAL"
                  } else {
                    "BIOMETRIC_STRONG"
                  }
                cont.resume(ActionAuthorizer.AuthorizationResult.Authorized(method))
              }
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
              if (!cont.isActive) return
              val mapped =
                when (errorCode) {
                  BiometricPrompt.ERROR_USER_CANCELED,
                  BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                  BiometricPrompt.ERROR_CANCELED -> ActionAuthorizer.AuthorizationResult.Cancelled
                  BiometricPrompt.ERROR_LOCKOUT ->
                    ActionAuthorizer.AuthorizationResult.Lockout(
                      permanent = false,
                      reason = "Too many attempts. Try again shortly.",
                    )
                  BiometricPrompt.ERROR_LOCKOUT_PERMANENT ->
                    ActionAuthorizer.AuthorizationResult.Lockout(
                      permanent = true,
                      reason = "Biometrics locked. Unlock your phone with your PIN or password.",
                    )
                  BiometricPrompt.ERROR_NO_BIOMETRICS,
                  BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL ->
                    ActionAuthorizer.AuthorizationResult.BiometricNotEnrolled(
                      errString.toString()
                    )
                  BiometricPrompt.ERROR_HW_NOT_PRESENT,
                  BiometricPrompt.ERROR_HW_UNAVAILABLE ->
                    ActionAuthorizer.AuthorizationResult.Unavailable(errString.toString())
                  else -> ActionAuthorizer.AuthorizationResult.Denied(errString.toString())
                }
              if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                errorCode != BiometricPrompt.ERROR_CANCELED
              ) {
                diagnostics.record(
                  severity = DiagnosticSeverity.WARNING,
                  component = "BiometricAuth",
                  operation = "onAuthenticationError(${action.name})",
                  errorCode = "BIOMETRIC_ERR_$errorCode",
                  description = "Biometric authorization failed (code $errorCode).",
                  retrySafe = errorCode != BiometricPrompt.ERROR_LOCKOUT_PERMANENT,
                )
              }
              cont.resume(mapped)
            }

            override fun onAuthenticationFailed() {
              // Prompt remains open for retry; final error/cancel arrives in callback above.
            }
          }

        val prompt = BiometricPrompt(activity, executor, callback)
        val promptInfoBuilder =
          BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(authenticators)
            .setConfirmationRequired(true)

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
          promptInfoBuilder.setNegativeButtonText("Cancel")
        }

        cont.invokeOnCancellation { prompt.cancelAuthentication() }
        prompt.authenticate(promptInfoBuilder.build())
      }
    }
  }

  override suspend fun authorizeSignature(
    action: SensitiveAction,
    deviceName: String,
    signature: Signature,
  ): ActionAuthorizer.CryptoAuthorizationResult {
    val capability =
      BiometricManager.from(appContext)
        .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
    if (capability != BiometricManager.BIOMETRIC_SUCCESS) {
      return ActionAuthorizer.CryptoAuthorizationResult.Unavailable(
        when (capability) {
          BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ->
            "Enroll a strong biometric (fingerprint) in phone settings to sign requests."
          else -> "Strong biometric hardware is unavailable for key signing."
        }
      )
    }

    val activity =
      withContext(Dispatchers.Main) { BiometricActivityHost.current() }
        ?: return ActionAuthorizer.CryptoAuthorizationResult.Unavailable(
          "Foreground authorization window is unavailable."
        )

    return withContext(Dispatchers.Main) {
      suspendCancellableCoroutine { cont ->
        val executor = ContextCompat.getMainExecutor(activity)
        val callback =
          object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
              if (!cont.isActive) return
              val unlocked = result.cryptoObject?.signature
              if (unlocked != null) {
                cont.resume(ActionAuthorizer.CryptoAuthorizationResult.Authorized(unlocked))
              } else {
                cont.resume(
                  ActionAuthorizer.CryptoAuthorizationResult.Failed(
                    "Hardware signature handle was not returned."
                  )
                )
              }
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
              if (!cont.isActive) return
              val mapped =
                when (errorCode) {
                  BiometricPrompt.ERROR_USER_CANCELED,
                  BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                  BiometricPrompt.ERROR_CANCELED ->
                    ActionAuthorizer.CryptoAuthorizationResult.Cancelled(errString.toString())
                  BiometricPrompt.ERROR_LOCKOUT ->
                    ActionAuthorizer.CryptoAuthorizationResult.Lockout(
                      permanent = false,
                      reason = "Too many attempts. Wait before retrying.",
                    )
                  BiometricPrompt.ERROR_LOCKOUT_PERMANENT ->
                    ActionAuthorizer.CryptoAuthorizationResult.Lockout(
                      permanent = true,
                      reason = "Biometric locked out. Unlock phone with PIN/password first.",
                    )
                  BiometricPrompt.ERROR_HW_UNAVAILABLE,
                  BiometricPrompt.ERROR_HW_NOT_PRESENT,
                  BiometricPrompt.ERROR_NO_BIOMETRICS ->
                    ActionAuthorizer.CryptoAuthorizationResult.Unavailable(errString.toString())
                  else -> ActionAuthorizer.CryptoAuthorizationResult.Failed(errString.toString())
                }
              cont.resume(mapped)
            }
          }

        val prompt = BiometricPrompt(activity, executor, callback)
        val promptInfo =
          BiometricPrompt.PromptInfo.Builder()
            .setTitle("Approve $deviceName")
            .setSubtitle("Verify with biometric to sign this authentication challenge.")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .setNegativeButtonText("Cancel")
            .setConfirmationRequired(true)
            .build()

        cont.invokeOnCancellation { prompt.cancelAuthentication() }
        prompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(signature))
      }
    }
  }

  private fun checkHardwareBiometricStatus(authenticators: Int): BiometricStatus =
    when (BiometricManager.from(appContext).canAuthenticate(authenticators)) {
      BiometricManager.BIOMETRIC_SUCCESS -> BiometricStatus.READY
      BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> BiometricStatus.NOT_ENROLLED
      else -> BiometricStatus.UNAVAILABLE
    }
}
