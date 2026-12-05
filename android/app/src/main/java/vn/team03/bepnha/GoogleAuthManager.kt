package vn.team03.bepnha

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import androidx.fragment.app.FragmentActivity
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed interface AuthResult {
    data class SignedIn(val account: AccountProfile) : AuthResult
    data object Cancelled : AuthResult
    data class Error(val message: String) : AuthResult
}

interface AuthGateway {
    suspend fun signInWithGoogle(activity: FragmentActivity): AuthResult
    suspend fun signOut(context: Context)
    fun currentSignedInAccount(context: Context): AccountProfile?
}

/** Pure state transition outcome for account sign-in/sign-out/guest flows (JVM-testable). */
internal data class AccountTransition(
    val state: PlannerState,
    val pendingWelcomeAccount: AccountProfile? = null,
    val authError: String? = null,
    val message: String? = null,
)

internal object AccountSessionLogic {
    const val SIGNED_OUT_MESSAGE = "Đã đăng xuất. Ứng dụng đang ở chế độ dùng thử trên máy."

    fun applyAuthResult(
        current: PlannerState,
        result: AuthResult,
        fromWelcome: Boolean,
    ): AccountTransition = when (result) {
        is AuthResult.SignedIn -> {
            val clean = result.account.copy(
                mode = AuthMode.GOOGLE,
                uid = result.account.uid.trim().take(128),
                email = result.account.email.trim().take(254),
                displayName = result.account.displayName.trim().take(80),
            )
            if (!clean.isSignedIn) {
                val err = GoogleAuthManager.GENERIC_ERROR_MESSAGE
                AccountTransition(
                    state = current,
                    authError = if (fromWelcome) err else null,
                    message = if (fromWelcome) null else err,
                )
            } else {
                val updated = current.copy(account = clean)
                AccountTransition(
                    state = updated,
                    pendingWelcomeAccount = if (fromWelcome) clean else null,
                    authError = null,
                    message = if (fromWelcome) null else "Đã đăng nhập bằng ${clean.email}.",
                )
            }
        }
        AuthResult.Cancelled -> AccountTransition(state = current)
        is AuthResult.Error -> AccountTransition(
            state = current,
            authError = if (fromWelcome) result.message else null,
            message = if (fromWelcome) null else result.message,
        )
    }

    fun continueAsGuest(current: PlannerState): PlannerState =
        current.copy(account = AccountProfile(mode = AuthMode.GUEST))

    fun signOut(current: PlannerState): AccountTransition = AccountTransition(
        state = current.copy(account = AccountProfile(mode = AuthMode.GUEST)),
        message = SIGNED_OUT_MESSAGE,
    )
}

object GoogleAuthManager : AuthGateway {
    private const val TAG = "BepNhaAuth"
    const val NOT_CONFIGURED_MESSAGE =
        "Chưa cấu hình đăng nhập Google trên bản cài này. Bạn có thể chọn Dùng thử ngay."
    const val NO_ACCOUNT_MESSAGE =
        "Máy chưa có tài khoản Google. Hãy thêm Gmail trong Cài đặt hoặc chọn Dùng thử ngay."
    const val NETWORK_ERROR_MESSAGE =
        "Không có kết nối mạng để đăng nhập Google. Bạn hãy thử lại hoặc chọn Dùng thử ngay."
    const val GENERIC_ERROR_MESSAGE =
        "Chưa thể đăng nhập Google lúc này. Bạn hãy thử lại hoặc chọn Dùng thử ngay."

    @SuppressLint("DiscouragedApi")
    fun resolveWebClientId(context: Context): String {
        val resId = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
        if (resId != 0) {
            val fromRes = runCatching { context.getString(resId).trim() }.getOrDefault("")
            if (fromRes.isNotBlank()) return fromRes
        }
        return BuildConfig.GOOGLE_WEB_CLIENT_ID.trim()
    }

    override suspend fun signInWithGoogle(activity: FragmentActivity): AuthResult {
        if (!BuildConfig.FIREBASE_CONFIGURED || runCatching { FirebaseApp.getApps(activity).isEmpty() }.getOrDefault(true)) {
            return AuthResult.Error(NOT_CONFIGURED_MESSAGE)
        }
        val webClientId = resolveWebClientId(activity)
        if (webClientId.isBlank()) {
            return AuthResult.Error(NOT_CONFIGURED_MESSAGE)
        }
        return try {
            val googleOption = GetSignInWithGoogleOption.Builder(webClientId).build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(googleOption)
                .build()
            val response = CredentialManager.create(activity).getCredential(activity, request)
            val credential = response.credential
            if (credential !is CustomCredential || credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                return AuthResult.Error(GENERIC_ERROR_MESSAGE)
            }
            val googleIdToken = GoogleIdTokenCredential.createFrom(credential.data)
            val account = signInFirebase(googleIdToken.idToken)
            AuthResult.SignedIn(account)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: GetCredentialCancellationException) {
            AuthResult.Cancelled
        } catch (_: NoCredentialException) {
            AuthResult.Error(NO_ACCOUNT_MESSAGE)
        } catch (_: FirebaseNetworkException) {
            AuthResult.Error(NETWORK_ERROR_MESSAGE)
        } catch (_: IOException) {
            AuthResult.Error(NETWORK_ERROR_MESSAGE)
        } catch (error: GoogleIdTokenParsingException) {
            if (BuildConfig.DEBUG) Log.w(TAG, "Google ID token parse failed: ${error.javaClass.simpleName}")
            AuthResult.Error(GENERIC_ERROR_MESSAGE)
        } catch (error: FirebaseAuthException) {
            if (BuildConfig.DEBUG) Log.w(TAG, "FirebaseAuth error: ${error.errorCode}")
            AuthResult.Error(mapFirebaseAuthError(error.errorCode))
        } catch (error: GetCredentialException) {
            val detail = error.errorMessage?.toString() ?: error.message
            if (BuildConfig.DEBUG) Log.w(TAG, "CredentialManager error (${error.javaClass.simpleName}): ${error.type} / $detail")
            AuthResult.Error(mapCredentialError(error.type, detail))
        } catch (error: Exception) {
            if (BuildConfig.DEBUG) Log.w(TAG, "Unexpected sign-in error: ${error.javaClass.simpleName}")
            AuthResult.Error(GENERIC_ERROR_MESSAGE)
        }
    }

    override suspend fun signOut(context: Context) {
        if (BuildConfig.FIREBASE_CONFIGURED && runCatching { FirebaseApp.getApps(context).isNotEmpty() }.getOrDefault(false)) {
            runCatching { FirebaseAuth.getInstance().signOut() }
        }
        runCatching {
            CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
        }
    }

    override fun currentSignedInAccount(context: Context): AccountProfile? {
        if (!BuildConfig.FIREBASE_CONFIGURED || runCatching { FirebaseApp.getApps(context).isEmpty() }.getOrDefault(true)) {
            return null
        }
        val user = runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull() ?: return null
        val email = user.email.orEmpty().trim().take(254)
        if (email.isBlank()) return null
        return AccountProfile(
            mode = AuthMode.GOOGLE,
            uid = user.uid.trim().take(128),
            email = email,
            displayName = user.displayName.orEmpty().trim().take(80),
        )
    }

    internal fun mapCredentialError(type: String?, detail: String?): String {
        val text = detail.orEmpty()
        val isNoAccount = text.contains("no credential", ignoreCase = true) ||
            text.contains("matching credential", ignoreCase = true) ||
            text.contains("no account", ignoreCase = true)
        if (isNoAccount) return NO_ACCOUNT_MESSAGE
        val isNetwork = text.contains("network", ignoreCase = true) ||
            text.contains("offline", ignoreCase = true) ||
            text.contains("connection", ignoreCase = true)
        return if (isNetwork) NETWORK_ERROR_MESSAGE else GENERIC_ERROR_MESSAGE
    }

    internal fun mapFirebaseAuthError(errorCode: String?): String = when (errorCode) {
        "ERROR_USER_DISABLED" -> "Tài khoản Google này hiện đang bị vô hiệu hóa."
        "ERROR_OPERATION_NOT_ALLOWED" -> "Đăng nhập Google chưa được bật trên Firebase Console."
        "ERROR_NETWORK_REQUEST_FAILED" -> NETWORK_ERROR_MESSAGE
        else -> GENERIC_ERROR_MESSAGE
    }

    private suspend fun signInFirebase(idToken: String): AccountProfile = suspendCancellableCoroutine { cont ->
        val credential = GoogleAuthProvider.getCredential(idToken, null)
        FirebaseAuth.getInstance().signInWithCredential(credential)
            .addOnSuccessListener { result ->
                val user = result.user
                val email = user?.email.orEmpty().trim().take(254)
                if (user == null || email.isBlank()) {
                    if (cont.isActive) {
                        cont.resumeWithException(IllegalStateException("Missing Gmail user info"))
                    }
                } else {
                    val account = AccountProfile(
                        mode = AuthMode.GOOGLE,
                        uid = user.uid.trim().take(128),
                        email = email,
                        displayName = user.displayName.orEmpty().trim().take(80),
                    )
                    if (cont.isActive) cont.resume(account)
                }
            }
            .addOnFailureListener { error ->
                if (cont.isActive) cont.resumeWithException(error)
            }
    }
}
