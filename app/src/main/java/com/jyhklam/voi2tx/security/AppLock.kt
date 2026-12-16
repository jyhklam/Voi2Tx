package com.jyhklam.voi2tx.security

import android.content.Context
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Optional app lock (R15). When on, the app shows a lock screen at start and after it has been in
 * the background for the chosen time, until the person passes the phone's own biometric or screen
 * lock check. It hides content from casual access; the data itself is protected by Android's app
 * sandbox, not by this lock. Quick capture still works while locked, because it reveals nothing.
 */
class AppLock(
    private val enabled: () -> Boolean,
    private val lockAfterMillis: () -> Long,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _locked = MutableStateFlow(enabled())
    val locked: StateFlow<Boolean> = _locked.asStateFlow()
    private var backgroundedAt: Long? = null

    fun onBackground() {
        if (enabled()) backgroundedAt = clock()
    }

    fun onForeground() {
        val since = backgroundedAt ?: return
        backgroundedAt = null
        if (enabled() && clock() - since >= lockAfterMillis()) _locked.value = true
    }

    /** Locks now, for example right after the person turns the lock on. */
    fun lockNow() {
        if (enabled()) _locked.value = true
    }

    fun unlocked() {
        _locked.value = false
        backgroundedAt = null
    }

    /** Turning the lock off also clears a lock in place. */
    fun disabled() = unlocked()

    companion object {
        /** Strong biometrics or the screen lock on Android 11+; on 9 and 10 the platform only allows weak biometrics with the screen lock. */
        val AUTHENTICATORS = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) BIOMETRIC_STRONG or DEVICE_CREDENTIAL else BIOMETRIC_WEAK or DEVICE_CREDENTIAL

        /** True when the phone has a screen lock (or biometrics) the app lock can use. */
        fun available(context: Context): Boolean =
            BiometricManager.from(context).canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS

        /** Shows the phone's own check. [onResult] gets true on success, false when cancelled or failed. */
        fun prompt(activity: FragmentActivity, title: String, subtitle: String, onResult: (Boolean) -> Unit) {
            val prompt = BiometricPrompt(
                activity,
                ContextCompat.getMainExecutor(activity),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onResult(true)
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onResult(false)
                },
            )
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setAllowedAuthenticators(AUTHENTICATORS)
                .build()
            prompt.authenticate(info)
        }
    }
}
