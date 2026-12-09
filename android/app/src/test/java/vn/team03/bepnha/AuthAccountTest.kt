package vn.team03.bepnha

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import javax.crypto.spec.SecretKeySpec

class AuthAccountTest {
    @Test fun accountJsonRoundTripsGoogleAndGuestProfiles() {
        val signedIn = AccountProfile(
            mode = AuthMode.GOOGLE,
            uid = "uid-12345",
            email = "giadinh@gmail.com",
            displayName = "Nhà cô Mai",
        )
        val parsed = accountFrom(accountJson(signedIn))
        assertEquals(signedIn, parsed)
        assertTrue(parsed.isSignedIn)
        assertEquals("Nhà cô Mai", parsed.suggestedFamilyName)

        val guest = AccountProfile(mode = AuthMode.GUEST)
        val parsedGuest = accountFrom(accountJson(guest))
        assertEquals(AccountProfile(mode = AuthMode.GUEST), parsedGuest)
        assertFalse(parsedGuest.isSignedIn)
    }

    @Test fun legacyStateWithoutAccountDefaultsToGuest() {
        assertEquals(AccountProfile(mode = AuthMode.GUEST), accountFrom(null))
        assertEquals(AccountProfile(mode = AuthMode.GUEST), accountFrom(JSONObject()))
        assertEquals(
            AccountProfile(mode = AuthMode.GUEST),
            accountFrom(JSONObject().put("mode", "unknown").put("email", "a@gmail.com")),
        )
        assertEquals(
            AccountProfile(mode = AuthMode.GUEST),
            accountFrom(JSONObject().put("mode", "google").put("email", "   ")),
        )
    }

    @Test fun encryptedAccountPayloadHidesEmailAndUidAndRoundTrips() {
        val key = SecretKeySpec(ByteArray(32) { (it + 7).toByte() }, "AES")
        val cipher = AesGcmCipher { key }
        val account = AccountProfile(
            mode = AuthMode.GOOGLE,
            uid = "firebase-uid-secret-999",
            email = "bepnha.test@gmail.com",
            displayName = "Bà Lan",
        )
        val payload = JSONObject().put("account", accountJson(account)).toString()
        val encrypted = cipher.encrypt(payload)

        assertFalse(encrypted.contains(account.email))
        assertFalse(encrypted.contains(account.uid))

        val decrypted = cipher.decrypt(encrypted)
        assertNotNull(decrypted)
        val restored = accountFrom(JSONObject(decrypted!!).optJSONObject("account"))
        assertEquals(account, restored)
    }

    @Test fun assistantSnapshotNeverIncludesAccountEmailOrUid() {
        val account = AccountProfile(
            mode = AuthMode.GOOGLE,
            uid = "uid-private-778899",
            email = "private.family@gmail.com",
            displayName = "Cô Hương",
        )
        val state = AssistantTestCatalog.state().copy(account = account)
        val snapshot = AssistantGateway.snapshot(
            AssistantTestCatalog.engine,
            state,
            AssistantTestCatalog.day,
            Screen.TODAY,
            null,
        )
        val serialized = snapshot.toString()

        assertFalse(snapshot.has("account"))
        assertFalse(serialized.contains(account.email))
        assertFalse(serialized.contains(account.uid))
        assertFalse(serialized.contains(account.displayName))
    }

    @Test fun welcomeSignInSuccessSetsPendingAccountWithoutSnackbar() {
        val base = AssistantTestCatalog.state()
        val account = AccountProfile(
            mode = AuthMode.GOOGLE,
            uid = "uid-welcome",
            email = "welcome@gmail.com",
            displayName = "Gia đình An",
        )
        val transition = AccountSessionLogic.applyAuthResult(
            current = base,
            result = AuthResult.SignedIn(account),
            fromWelcome = true,
        )

        // Welcome sign-in keeps persisted state as GUEST until WelcomeSetup completes.
        assertFalse(transition.state.account.isSignedIn)
        assertEquals(account, transition.pendingWelcomeAccount)
        assertNull(transition.authError)
        assertNull(transition.message)
    }

    @Test fun familySignInSuccessPreservesExistingMealsDietAndFavorites() {
        val base = AssistantTestCatalog.state().copy(
            diet = DietProfile(allergens = setOf("shrimp"), tags = setOf("low_salt")),
            favorites = setOf("pork"),
        )
        val account = AccountProfile(
            mode = AuthMode.GOOGLE,
            uid = "uid-family",
            email = "family@gmail.com",
            displayName = "Nhà Minh",
        )
        val transition = AccountSessionLogic.applyAuthResult(
            current = base,
            result = AuthResult.SignedIn(account),
            fromWelcome = false,
        )

        assertEquals(account, transition.state.account)
        assertEquals(base.plans, transition.state.plans)
        assertEquals(base.diet, transition.state.diet)
        assertEquals(base.favorites, transition.state.favorites)
        assertNull(transition.pendingWelcomeAccount)
        assertNull(transition.authError)
        assertEquals("Đã đăng nhập bằng family@gmail.com.", transition.message)
    }

    @Test fun cancelledAndErrorResultsDoNotCorruptState() {
        val base = AssistantTestCatalog.state()

        val cancelled = AccountSessionLogic.applyAuthResult(base, AuthResult.Cancelled, fromWelcome = true)
        assertEquals(base, cancelled.state)
        assertNull(cancelled.authError)
        assertNull(cancelled.message)

        val welcomeError = AccountSessionLogic.applyAuthResult(
            base,
            AuthResult.Error(GoogleAuthManager.NETWORK_ERROR_MESSAGE),
            fromWelcome = true,
        )
        assertEquals(base, welcomeError.state)
        assertEquals(GoogleAuthManager.NETWORK_ERROR_MESSAGE, welcomeError.authError)
        assertNull(welcomeError.message)

        val familyError = AccountSessionLogic.applyAuthResult(
            base,
            AuthResult.Error(GoogleAuthManager.NO_ACCOUNT_MESSAGE),
            fromWelcome = false,
        )
        assertEquals(base, familyError.state)
        assertNull(familyError.authError)
        assertEquals(GoogleAuthManager.NO_ACCOUNT_MESSAGE, familyError.message)
    }

    @Test fun guestAndSignOutKeepLocalDataAndReturnToGuestMode() {
        val signedIn = AssistantTestCatalog.state().copy(
            account = AccountProfile(AuthMode.GOOGLE, "uid-1", "me@gmail.com", "Nhà mình"),
            favorites = setOf("pork"),
            diet = DietProfile(allergens = setOf("peanut")),
        )

        val guestState = AccountSessionLogic.continueAsGuest(signedIn)
        assertEquals(AuthMode.GUEST, guestState.account.mode)
        assertFalse(guestState.account.isSignedIn)
        assertEquals(signedIn.plans, guestState.plans)

        val signedOut = AccountSessionLogic.signOut(signedIn)
        assertEquals(AuthMode.GUEST, signedOut.state.account.mode)
        assertFalse(signedOut.state.account.isSignedIn)
        assertEquals(signedIn.plans, signedOut.state.plans)
        assertEquals(signedIn.favorites, signedOut.state.favorites)
        assertEquals(signedIn.diet, signedOut.state.diet)
        assertEquals(AccountSessionLogic.SIGNED_OUT_MESSAGE, signedOut.message)
    }

    @Test fun firebaseAuthErrorCodesMapToFriendlyVietnameseMessages() {
        assertTrue(GoogleAuthManager.mapFirebaseAuthError("ERROR_USER_DISABLED").contains("vô hiệu hóa"))
        assertTrue(GoogleAuthManager.mapFirebaseAuthError("ERROR_OPERATION_NOT_ALLOWED").contains("Firebase Console"))
        assertEquals(
            GoogleAuthManager.NETWORK_ERROR_MESSAGE,
            GoogleAuthManager.mapFirebaseAuthError("ERROR_NETWORK_REQUEST_FAILED"),
        )
        assertEquals(
            GoogleAuthManager.GENERIC_ERROR_MESSAGE,
            GoogleAuthManager.mapFirebaseAuthError("UNKNOWN_CODE"),
        )
    }

    @Test fun credentialManagerErrorsMapToFriendlyVietnameseMessages() {
        assertEquals(
            GoogleAuthManager.NO_ACCOUNT_MESSAGE,
            GoogleAuthManager.mapCredentialError("TYPE", "Cannot find a matching credential."),
        )
        assertEquals(
            GoogleAuthManager.NO_ACCOUNT_MESSAGE,
            GoogleAuthManager.mapCredentialError("TYPE", "No account available on device"),
        )
        assertEquals(
            GoogleAuthManager.NETWORK_ERROR_MESSAGE,
            GoogleAuthManager.mapCredentialError("TYPE", "A network error occurred"),
        )
        assertEquals(
            GoogleAuthManager.GENERIC_ERROR_MESSAGE,
            GoogleAuthManager.mapCredentialError("TYPE", "Developer console is not set up correctly"),
        )
    }

    @Test fun suggestedFamilyNameTrimsAndCapsLength() {
        val longName = "  " + "A".repeat(50) + "  "
        val account = AccountProfile(AuthMode.GOOGLE, "u", "u@gmail.com", longName)
        assertEquals(35, account.suggestedFamilyName.length)
        assertFalse(account.suggestedFamilyName.startsWith(" "))
    }

    @Test fun reconcileLiveAccountClearsStaleSessionAndSyncsMismatchedUid() {
        val accountA = AccountProfile(AuthMode.GOOGLE, "uid-a", "a@gmail.com", "Nhà A")
        val accountB = AccountProfile(AuthMode.GOOGLE, "uid-b", "b@gmail.com", "Nhà B")
        val baseSignedIn = AssistantTestCatalog.state().copy(account = accountA)

        // Without Firebase configured, persisted local account is left untouched.
        assertEquals(
            baseSignedIn,
            AccountSessionLogic.reconcileLiveAccount(baseSignedIn, null, welcomeSeen = true, firebaseAvailable = false),
        )

        // When Firebase is available and has no live session, stale local Google account reverts to GUEST.
        val cleared = AccountSessionLogic.reconcileLiveAccount(baseSignedIn, null, welcomeSeen = true, firebaseAvailable = true)
        assertFalse(cleared.account.isSignedIn)
        assertEquals(AuthMode.GUEST, cleared.account.mode)

        // When Firebase is signed in as a different UID after onboarding, local account syncs to the live UID.
        val synced = AccountSessionLogic.reconcileLiveAccount(baseSignedIn, accountB, welcomeSeen = true, firebaseAvailable = true)
        assertEquals(accountB, synced.account)

        // Before onboarding finishes, persisted state stays GUEST even if a live Firebase user exists.
        val incomplete = AccountSessionLogic.reconcileLiveAccount(baseSignedIn, accountA, welcomeSeen = false, firebaseAvailable = true)
        assertFalse(incomplete.account.isSignedIn)
    }

    @Test fun generateHashedNonceProducesDistinctSha256Hex() {
        val first = GoogleAuthManager.generateHashedNonce()
        val second = GoogleAuthManager.generateHashedNonce()
        assertEquals(64, first.length)
        assertTrue(first.all { it in '0'..'9' || it in 'a'..'f' })
        assertNotEquals(first, second)
    }

    @Test fun serializedSignInAbortsStaleAttemptBeforeOverwritingNewerFirebaseUser() = runBlocking {
        var currentFirebaseUid: String? = null
        var currentEpoch = 1
        val epochA = currentEpoch

        // Simulate wipe + newer sign-in B completing before stale attempt A enters Firebase exchange.
        currentEpoch = 2
        val epochB = currentEpoch
        val accountB = AccountProfile(AuthMode.GOOGLE, "uid-b", "b@gmail.com", "Nhà B")
        val signedInB = GoogleAuthManager.runSerializedSignIn(shouldProceed = { epochB == currentEpoch }) {
            currentFirebaseUid = accountB.uid
            accountB
        }
        assertEquals(accountB, signedInB)
        assertEquals("uid-b", currentFirebaseUid)

        // Late credential from attempt A must abort inside the lock before touching Firebase.
        var staleExchangeInvoked = false
        val thrown = runCatching {
            GoogleAuthManager.runSerializedSignIn(shouldProceed = { epochA == currentEpoch }) {
                staleExchangeInvoked = true
                currentFirebaseUid = "uid-a"
                AccountProfile(AuthMode.GOOGLE, "uid-a", "a@gmail.com", "Nhà A")
            }
        }.exceptionOrNull()

        assertTrue(thrown is CancellationException)
        assertFalse(staleExchangeInvoked)
        assertEquals("uid-b", currentFirebaseUid)
    }
}
