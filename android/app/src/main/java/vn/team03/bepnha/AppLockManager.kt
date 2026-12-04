package vn.team03.bepnha

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

const val LOCK_GRACE_MS = 30_000L

class AppLockPolicy(
    private val gracePeriodMs: Long = LOCK_GRACE_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var backgroundedAt: Long? = null

    fun initialLocked(enabled: Boolean): Boolean = enabled

    fun onBackgrounded() {
        backgroundedAt = clock()
    }

    /** Consumes the background timestamp for this foreground transition. */
    fun shouldLockOnForeground(enabled: Boolean): Boolean {
        val since = backgroundedAt ?: return false
        reset()
        return enabled && clock() - since > gracePeriodMs
    }

    fun reset() {
        backgroundedAt = null
    }

    fun onUnlocked() = reset()
}

object AppLockManager {
    private const val AUTHENTICATORS = BiometricManager.Authenticators.BIOMETRIC_WEAK or
        BiometricManager.Authenticators.DEVICE_CREDENTIAL
    private const val SETUP_MESSAGE = "Hãy thiết lập khóa màn hình hoặc sinh trắc học trong Cài đặt."
    private const val RETRY_MESSAGE = "Chưa thể xác thực. Vui lòng thử lại."

    fun canAuthenticate(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BiometricManager.from(context).canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS
        } else {
            (context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isDeviceSecure == true
        }

    fun authenticate(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) {
        try {
            if (!canAuthenticate(activity)) {
                onError(SETUP_MESSAGE)
                return
            }
            if (activity.isFinishing || activity.supportFragmentManager.isStateSaved) {
                onError(RETRY_MESSAGE)
                return
            }

            val info = BiometricPrompt.PromptInfo.Builder().setTitle(title).setSubtitle(subtitle)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                info.setAllowedAuthenticators(AUTHENTICATORS)
            } else {
                @Suppress("DEPRECATION")
                info.setDeviceCredentialAllowed(true)
            }
            val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        onSuccess()
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        onError(when (errorCode) {
                            BiometricPrompt.ERROR_CANCELED,
                            BiometricPrompt.ERROR_USER_CANCELED,
                            BiometricPrompt.ERROR_NEGATIVE_BUTTON -> "Bạn đã hủy xác thực. Hãy bấm Mở khóa để thử lại."
                            BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL,
                            BiometricPrompt.ERROR_NO_BIOMETRICS -> SETUP_MESSAGE
                            BiometricPrompt.ERROR_LOCKOUT,
                            BiometricPrompt.ERROR_LOCKOUT_PERMANENT ->
                                "Xác thực đang bị khóa. Hãy mở khóa thiết bị rồi thử lại."
                            else -> RETRY_MESSAGE
                        })
                    }
                },
            )
            prompt.authenticate(info.build())
        } catch (_: IllegalStateException) {
            onError(RETRY_MESSAGE)
        } catch (_: SecurityException) {
            onError(RETRY_MESSAGE)
        }
    }
}
