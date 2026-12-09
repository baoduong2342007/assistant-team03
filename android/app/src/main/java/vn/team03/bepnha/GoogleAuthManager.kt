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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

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
            } else if (fromWelcome) {
                // Keep state.account as GUEST on disk until WelcomeSetup finishes, so killing the app mid-setup
                // never persists an incomplete account transition.
                AccountTransition(
                    state = current,
                    pendingWelcomeAccount = clean,
                    authError = null,
                    message = null,
                )
            } else {
                val updated = current.copy(account = clean)
                AccountTransition(
                    state = updated,
                    pendingWelcomeAccount = null,
                    authError = null,
                    message = "Đã đăng nhập bằng ${clean.email}.",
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

    /**
     * Reconciles persisted account metadata with the live Firebase Auth session on startup.
     * - When Firebase is unavailable in the build, leaves persisted state untouched.
     * - When Firebase is available and has no signed-in user, clears any stale Google account.
     * - When Firebase has a signed-in user and onboarding is complete, syncs UID/email/displayName.
     * - When onboarding is incomplete, keeps persisted state as GUEST (caller may resume WelcomeSetup).
     */
    fun reconcileLiveAccount(
        current: PlannerState,
        liveAccount: AccountProfile?,
        welcomeSeen: Boolean,
        firebaseAvailable: Boolean,
    ): PlannerState {
        if (!firebaseAvailable) return current
        if (liveAccount == null || !liveAccount.isSignedIn) {
            return if (current.account.isSignedIn) continueAsGuest(current) else current
        }
        if (!welcomeSeen) {
            return if (current.account.isSignedIn) continueAsGuest(current) else current
        }
        return if (current.account != liveAccount) current.copy(account = liveAccount) else current
    }
}

object GoogleAuthManager : AuthGateway {
    private const val TAG = "BepNhaAuth"
    private val firebaseMutex = Mutex()
    const val NOT_CONFIGURED_MESSAGE =
        "Chưa cấu hình đăng nhập Google trên bản cài này. Bạn có thể chọn Dùng thử ngay."
    const val NO_ACCOUNT_MESSAGE =
        "Máy chưa có tài khoản Google. Hãy thêm Gmail trong Cài đặt hoặc chọn Dùng thử ngay."
    const val NETWORK_ERROR_MESSAGE =
        "Không có kết nối mạng để đăng nhập Google. Bạn hãy thử lại hoặc chọn Dùng thử ngay."
    const val GENERIC_ERROR_MESSAGE =
        "Chưa thể đăng nhập Google lúc này. Bạn hãy thử lại hoặc chọn Dùng thử ngay."

    fun isFirebaseAvailable(context: Context): Boolean =
        BuildConfig.FIREBASE_CONFIGURED &&
            runCatching { FirebaseApp.getApps(context).isNotEmpty() }.getOrDefault(false) &&
            runCatching { FirebaseApp.getInstance() }.isSuccess

    internal fun generateHashedNonce(): String {
        val raw = ByteArray(32).also { SecureRandom().nextBytes(it) }
        return MessageDigest.getInstance("SHA-256").digest(raw).joinToString("") { "%02x".format(it) }
    }

    @SuppressLint("DiscouragedApi")
    fun resolveWebClientId(context: Context): String {
        val resId = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
        if (resId != 0) {
            val fromRes = runCatching { context.getString(resId).trim() }.getOrDefault("")
            if (fromRes.isNotBlank()) return fromRes
        }
        return BuildConfig.GOOGLE_WEB_CLIENT_ID.trim()
    }

    override suspend fun signInWithGoogle(activity: FragmentActivity): AuthResult =
        signInWithGoogle(activity) { true }

    suspend fun signInWithGoogle(
        activity: FragmentActivity,
        shouldProceed: () -> Boolean,
    ): AuthResult {
        if (!isFirebaseAvailable(activity)) {
            return AuthResult.Error(NOT_CONFIGURED_MESSAGE)
        }
        val webClientId = resolveWebClientId(activity)
        if (webClientId.isBlank()) {
            return AuthResult.Error(NOT_CONFIGURED_MESSAGE)
        }
        return try {
            val googleOption = GetSignInWithGoogleOption.Builder(webClientId)
                .setNonce(generateHashedNonce())
                .build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(googleOption)
                .build()
            val response = CredentialManager.create(activity).getCredential(activity, request)
            val credential = response.credential
            if (credential !is CustomCredential || credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                return AuthResult.Error(GENERIC_ERROR_MESSAGE)
            }
            val googleIdToken = GoogleIdTokenCredential.createFrom(credential.data)
            val account = signInFirebase(googleIdToken.idToken, shouldProceed)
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
        withContext(NonCancellable) {
            firebaseMutex.withLock {
                signOutLocked(context)
            }
        }
    }

    /**
     * Atomically verifies [isStillStale] under [firebaseMutex] before signing out [expectedUid],
     * eliminating any TOCTOU window where a newer sign-in with the same UID could be signed out.
     */
    suspend fun signOutIfStale(context: Context, expectedUid: String, isStillStale: () -> Boolean) {
        if (expectedUid.isBlank() || !isFirebaseAvailable(context)) return
        withContext(NonCancellable) {
            firebaseMutex.withLock {
                if (!isStillStale()) return@withLock
                val currentUid = runCatching { FirebaseAuth.getInstance().currentUser?.uid }.getOrNull()
                if (currentUid == expectedUid) {
                    signOutLocked(context)
                }
            }
        }
    }

    /**
     * Cleans up any leftover Firebase user under [firebaseMutex] when the app is confirmed
     * to be in unauthenticated guest state (e.g. a second sign-in attempt was cancelled after
     * an earlier abandoned attempt completed at Firebase).
     */
    suspend fun signOutIfUnauthenticated(context: Context, isStillUnauthenticated: () -> Boolean) {
        if (!isFirebaseAvailable(context)) return
        withContext(NonCancellable) {
            firebaseMutex.withLock {
                if (!isStillUnauthenticated()) return@withLock
                val hasUser = runCatching { FirebaseAuth.getInstance().currentUser != null }.getOrDefault(false)
                if (hasUser) {
                    signOutLocked(context)
                }
            }
        }
    }

    private suspend fun signOutLocked(context: Context) {
        if (isFirebaseAvailable(context)) {
            runCatching { FirebaseAuth.getInstance().signOut() }
        }
        runCatching {
            CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
        }
    }

    /**
     * Subscribes to Firebase Auth's AuthStateListener so startup reconciliation waits for
     * FirebaseAuth to finish restoring its persisted session instead of reading a transient null.
     * Returns a detach callback, or null when Firebase is unavailable in this build.
     */
    fun observeAuthState(context: Context, onChanged: (AccountProfile?) -> Unit): (() -> Unit)? {
        if (!isFirebaseAvailable(context)) return null
        val auth = runCatching { FirebaseAuth.getInstance() }.getOrNull() ?: return null
        val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
            val user = firebaseAuth.currentUser
            val email = user?.email.orEmpty().trim().take(254)
            val profile = if (user == null || email.isBlank()) {
                null
            } else {
                AccountProfile(
                    mode = AuthMode.GOOGLE,
                    uid = user.uid.trim().take(128),
                    email = email,
                    displayName = user.displayName.orEmpty().trim().take(80),
                )
            }
            onChanged(profile)
        }
        auth.addAuthStateListener(listener)
        return { runCatching { auth.removeAuthStateListener(listener) } }
    }

    override fun currentSignedInAccount(context: Context): AccountProfile? {
        if (!isFirebaseAvailable(context)) {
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

    /**
     * Serializes Firebase sign-in under [firebaseMutex], re-checking both caller liveness and
     * [shouldProceed] inside the lock immediately before issuing the Firebase exchange so a stale
     * credential can never overwrite a newer FirebaseAuth.currentUser.
     */
    internal suspend fun <T> runSerializedSignIn(
        shouldProceed: () -> Boolean,
        exchange: suspend () -> T,
    ): T {
        val callerContext = coroutineContext
        firebaseMutex.lock()
        val result = try {
            withContext(NonCancellable) {
                if (!callerContext.isActive || !shouldProceed()) {
                    throw CancellationException("Stale Google sign-in aborted before Firebase exchange")
                }
                exchange()
            }
        } finally {
            firebaseMutex.unlock()
        }
        callerContext.ensureActive()
        return result
    }

    private suspend fun signInFirebase(idToken: String, shouldProceed: () -> Boolean): AccountProfile =
        runSerializedSignIn(shouldProceed) {
            suspendCoroutine { cont ->
                val credential = GoogleAuthProvider.getCredential(idToken, null)
                FirebaseAuth.getInstance().signInWithCredential(credential)
                    .addOnSuccessListener { result ->
                        val user = result.user
                        val email = user?.email.orEmpty().trim().take(254)
                        if (user == null || email.isBlank()) {
                            cont.resumeWithException(IllegalStateException("Missing Gmail user info"))
                        } else {
                            cont.resume(
                                AccountProfile(
                                    mode = AuthMode.GOOGLE,
                                    uid = user.uid.trim().take(128),
                                    email = email,
                                    displayName = user.displayName.orEmpty().trim().take(80),
                                ),
                            )
                        }
                    }
                    .addOnFailureListener { error ->
                        cont.resumeWithException(error)
                    }
                    .addOnCanceledListener {
                        cont.resumeWithException(CancellationException("Firebase sign-in cancelled"))
                    }
            }
        }
}
