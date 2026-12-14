package com.voxentra.feature.review

import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

sealed interface AuthResult {
    data object Success : AuthResult
    data object Cancelled : AuthResult
    data class Error(val code: Int, val message: String) : AuthResult
    /** No biometric/credential available — the caller decides (e.g. explicit tap only). */
    data class Unavailable(val reason: String) : AuthResult
}

/**
 * Official BiometricPrompt wrapper. Authenticates the person to unlock a Voxentra session step only.
 * It is never presented as, or used in place of, the M-PESA PIN.
 */
class DeviceAuthenticator(private val activity: FragmentActivity) {

    private val authenticators: Int =
        if (Build.VERSION.SDK_INT >= 30) Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL
        else Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL

    fun availability(): Int = BiometricManager.from(activity).canAuthenticate(authenticators)

    suspend fun authenticate(title: String, subtitle: String): AuthResult {
        when (val a = availability()) {
            BiometricManager.BIOMETRIC_SUCCESS -> Unit
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> return AuthResult.Unavailable("none_enrolled")
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> return AuthResult.Unavailable("no_hardware")
            else -> return AuthResult.Unavailable("status_$a")
        }
        return suspendCancellableCoroutine { cont ->
            val prompt = BiometricPrompt(
                activity, ContextCompat.getMainExecutor(activity),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        if (cont.isActive) cont.resume(AuthResult.Success)
                    }
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        if (!cont.isActive) return
                        val cancelled = errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                            errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON || errorCode == BiometricPrompt.ERROR_CANCELED
                        cont.resume(if (cancelled) AuthResult.Cancelled else AuthResult.Error(errorCode, errString.toString()))
                    }
                    // onAuthenticationFailed: a single unrecognised attempt; the prompt stays open.
                },
            )
            prompt.authenticate(
                BiometricPrompt.PromptInfo.Builder()
                    .setTitle(title)
                    .setSubtitle(subtitle)
                    .setAllowedAuthenticators(authenticators)
                    .setConfirmationRequired(true)
                    .build(),
            )
            cont.invokeOnCancellation { prompt.cancelAuthentication() }
        }
    }
}
