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
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.android.gms.tasks.Task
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

sealed interface AccountRefreshResult {
    data class Loaded(val profile: AccountProfile?) : AccountRefreshResult
    data class Error(val message: String) : AccountRefreshResult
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
        inlineError: Boolean = fromWelcome,
    ): AccountTransition = when (result) {
        is AuthResult.SignedIn -> {
            val clean = result.account.copy(
                mode = result.account.mode.takeIf { it != AuthMode.GUEST } ?: AuthMode.GOOGLE,
                uid = result.account.uid.trim().take(128),
                email = result.account.email.trim().take(254),
                displayName = result.account.displayName.trim().take(80),
            )
            if (!clean.isSignedIn) {
                val err = GoogleAuthManager.GENERIC_ERROR_MESSAGE
                AccountTransition(
                    state = current,
                    authError = if (inlineError) err else null,
                    message = if (inlineError) null else err,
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
            authError = if (inlineError) result.message else null,
            message = if (inlineError) null else result.message,
        )
    }

    fun continueAsGuest(current: PlannerState): PlannerState =
        current.copy(account = AccountProfile(mode = AuthMode.GUEST))

    fun signOut(current: PlannerState): AccountTransition = AccountTransition(
        state = current.copy(account = AccountProfile(mode = AuthMode.GUEST)),
        message = SIGNED_OUT_MESSAGE,
    )

    /** Pure handler for reloading an email account's verification status (JVM-testable). */
    fun applyAccountRefresh(current: AccountProfile, result: AccountRefreshResult): Pair<AccountProfile, String?> {
        if (!current.isSignedIn) return current to null
        return when (result) {
            is AccountRefreshResult.Error -> current to result.message
            is AccountRefreshResult.Loaded -> {
                val profile = result.profile ?: return current to GoogleAuthManager.SESSION_EXPIRED_MESSAGE
                if (profile.uid != current.uid) return current to GoogleAuthManager.SESSION_EXPIRED_MESSAGE
                val note = when {
                    profile.needsEmailVerification -> "Email vẫn chưa được xác minh. Bạn mở thư của Bếp Nhà và bấm vào link nhé."
                    current.needsEmailVerification -> "Đã xác minh email ${profile.email}."
                    else -> null
                }
                profile to note
            }
        }
    }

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
            onChanged(firebaseAuth.currentUser?.let(::profileOf))
        }
        auth.addAuthStateListener(listener)
        return { runCatching { auth.removeAuthStateListener(listener) } }
    }

    override fun currentSignedInAccount(context: Context): AccountProfile? {
        if (!isFirebaseAvailable(context)) {
            return null
        }
        val user = runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull() ?: return null
        return profileOf(user)
    }

    /** One app account for a Firebase user; email/password users get [AuthMode.EMAIL] and their verification state. */
    internal fun profileOf(user: FirebaseUser): AccountProfile? {
        val email = user.email.orEmpty().trim().take(254)
        if (email.isBlank()) return null
        val google = user.providerData.any { it.providerId == GoogleAuthProvider.PROVIDER_ID }
        return AccountProfile(
            mode = if (google) AuthMode.GOOGLE else AuthMode.EMAIL,
            uid = user.uid.trim().take(128),
            email = email,
            displayName = user.displayName.orEmpty().trim().take(80),
            emailVerified = google || user.isEmailVerified,
        )
    }

    // ---- Email and password ------------------------------------------------------------------

    /** Signs in with an existing email account. Same serialization and staleness rules as Google sign-in. */
    suspend fun signInWithEmail(context: Context, email: String, password: String, shouldProceed: () -> Boolean): AuthResult =
        emailAuth(context) {
            runSerializedSignIn(shouldProceed) {
                FirebaseAuth.getInstance().signInWithEmailAndPassword(email.trim(), password).awaitTask().user
            }
        }

    /** Creates an email account, then dispatches the verification email without blocking the sign-in. */
    suspend fun signUpWithEmail(context: Context, email: String, password: String, shouldProceed: () -> Boolean): AuthResult =
        emailAuth(context) {
            runSerializedSignIn(shouldProceed) {
                FirebaseAuth.getInstance().createUserWithEmailAndPassword(email.trim(), password).awaitTask().user
            }?.also { user ->
                user.sendEmailVerification().addOnFailureListener { error ->
                    if (BuildConfig.DEBUG) Log.w(TAG, "Verification email dispatch failed: ${error.javaClass.simpleName}")
                }
            }
        }

    /**
     * Sends a password reset link. Returns null when sent, or a message. With email enumeration protection on,
     * Firebase reports success for unknown addresses too, so the caller's wording must not confirm an account exists.
     */
    suspend fun sendPasswordReset(context: Context, email: String): String? {
        if (!isFirebaseAvailable(context)) return EMAIL_NOT_CONFIGURED_MESSAGE
        return try {
            FirebaseAuth.getInstance().sendPasswordResetEmail(email.trim()).awaitTask()
            null
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (error: Exception) { emailErrorMessage(error) }
    }

    /** Sends the verification email again to the signed-in email user. Returns null when sent, or a message. */
    suspend fun sendEmailVerification(context: Context): String? {
        if (!isFirebaseAvailable(context)) return EMAIL_NOT_CONFIGURED_MESSAGE
        val user = FirebaseAuth.getInstance().currentUser ?: return EMAIL_GENERIC_MESSAGE
        return try {
            user.sendEmailVerification().awaitTask()
            null
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (error: Exception) { emailErrorMessage(error) }
    }

    /** Reloads the signed-in user, so a verification done in the mail app shows up; surfaces network/auth errors. */
    suspend fun refreshAccount(context: Context): AccountRefreshResult {
        if (!isFirebaseAvailable(context)) return AccountRefreshResult.Error(EMAIL_NOT_CONFIGURED_MESSAGE)
        val user = FirebaseAuth.getInstance().currentUser ?: return AccountRefreshResult.Error(SESSION_EXPIRED_MESSAGE)
        return try {
            user.reload().awaitTask()
            val refreshed = FirebaseAuth.getInstance().currentUser?.let(::profileOf)
                ?: return AccountRefreshResult.Error(SESSION_EXPIRED_MESSAGE)
            AccountRefreshResult.Loaded(refreshed)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (BuildConfig.DEBUG) Log.w(TAG, "Account reload failed: ${(error as? FirebaseAuthException)?.errorCode ?: error.javaClass.simpleName}")
            AccountRefreshResult.Error(refreshErrorMessage(error))
        }
    }

    private fun refreshErrorMessage(error: Exception): String = when (error) {
        is FirebaseNetworkException, is IOException -> EMAIL_NETWORK_MESSAGE
        is FirebaseTooManyRequestsException -> EMAIL_ERRORS.getValue("ERROR_TOO_MANY_REQUESTS")
        is FirebaseAuthException -> mapAccountRefreshError(error.errorCode)
        else -> EMAIL_GENERIC_MESSAGE
    }

    private suspend fun emailAuth(context: Context, exchange: suspend () -> FirebaseUser?): AuthResult {
        if (!isFirebaseAvailable(context)) return AuthResult.Error(EMAIL_NOT_CONFIGURED_MESSAGE)
        return try {
            val profile = exchange()?.let(::profileOf) ?: return AuthResult.Error(EMAIL_GENERIC_MESSAGE)
            AuthResult.SignedIn(profile)
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (error: Exception) {
            if (BuildConfig.DEBUG) Log.w(TAG, "Email auth error: ${(error as? FirebaseAuthException)?.errorCode ?: error.javaClass.simpleName}")
            AuthResult.Error(emailErrorMessage(error))
        }
    }

    private fun emailErrorMessage(error: Exception): String = when (error) {
        is FirebaseNetworkException, is IOException -> EMAIL_NETWORK_MESSAGE
        is FirebaseTooManyRequestsException -> EMAIL_ERRORS.getValue("ERROR_TOO_MANY_REQUESTS")
        is FirebaseAuthException -> mapEmailAuthError(error.errorCode)
        else -> EMAIL_GENERIC_MESSAGE
    }

    const val EMAIL_NOT_CONFIGURED_MESSAGE = "Chưa cấu hình đăng nhập bằng email trên bản cài này. Bạn có thể chọn Dùng thử."
    const val EMAIL_NETWORK_MESSAGE = "Không có kết nối mạng. Bạn kiểm tra mạng rồi thử lại nhé."
    const val EMAIL_GENERIC_MESSAGE = "Chưa thể xử lý lúc này. Bạn thử lại sau nhé."
    const val SESSION_EXPIRED_MESSAGE = "Phiên đăng nhập đã hết hạn hoặc tài khoản không còn hoạt động. Bạn hãy đăng xuất rồi đăng nhập lại."
    private const val WRONG_CREDENTIALS = "Email hoặc mật khẩu chưa đúng."

    /** Firebase Auth error codes for email accounts, in the words shown to the family. */
    private val EMAIL_ERRORS = mapOf(
        "ERROR_INVALID_EMAIL" to "Email chưa đúng định dạng.",
        "ERROR_WRONG_PASSWORD" to WRONG_CREDENTIALS,
        "ERROR_USER_NOT_FOUND" to WRONG_CREDENTIALS,
        // With email enumeration protection, wrong email and wrong password both arrive as this code.
        "ERROR_INVALID_CREDENTIAL" to WRONG_CREDENTIALS,
        "ERROR_EMAIL_ALREADY_IN_USE" to "Email này đã có tài khoản. Bạn chuyển sang Đăng nhập, hoặc chọn Tiếp tục với Google nếu từng dùng Google.",
        "ERROR_WEAK_PASSWORD" to "Mật khẩu quá yếu. Hãy dùng ít nhất 8 ký tự.",
        "ERROR_TOO_MANY_REQUESTS" to "Bạn đã thử quá nhiều lần. Hãy đợi vài phút rồi thử lại.",
        "ERROR_USER_DISABLED" to "Tài khoản này đang bị khóa.",
        "ERROR_OPERATION_NOT_ALLOWED" to "Đăng nhập bằng email chưa được bật trên Firebase Console.",
        "ERROR_NETWORK_REQUEST_FAILED" to EMAIL_NETWORK_MESSAGE,
    )

    internal fun mapEmailAuthError(errorCode: String?): String = EMAIL_ERRORS[errorCode] ?: EMAIL_GENERIC_MESSAGE

    internal fun mapAccountRefreshError(errorCode: String?): String = when (errorCode) {
        "ERROR_USER_NOT_FOUND", "ERROR_USER_DISABLED", "ERROR_USER_TOKEN_EXPIRED", "ERROR_INVALID_USER_TOKEN" ->
            SESSION_EXPIRED_MESSAGE
        else -> mapEmailAuthError(errorCode)
    }

    private suspend fun <T> Task<T>.awaitTask(): T = suspendCoroutine { cont ->
        addOnSuccessListener { cont.resume(it) }
            .addOnFailureListener { cont.resumeWithException(it) }
            .addOnCanceledListener { cont.resumeWithException(CancellationException("Firebase task cancelled")) }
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
                        val profile = result.user?.let(::profileOf)
                        if (profile == null) cont.resumeWithException(IllegalStateException("Missing Gmail user info"))
                        else cont.resume(profile)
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
