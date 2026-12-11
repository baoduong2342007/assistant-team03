package vn.team03.bepnha

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Email and password accounts: storage, sign-in transitions, verification state and error wording. */
class EmailAccountTest {
    private val email = AccountProfile(mode = AuthMode.EMAIL, uid = "uid-email-1", email = "me@example.com", emailVerified = false)

    @Test fun emailAccountRoundTripsWithItsVerificationState() {
        val parsed = accountFrom(accountJson(email))
        assertEquals(email, parsed)
        assertTrue(parsed.isSignedIn)
        assertTrue(parsed.needsEmailVerification)
        val verified = email.copy(emailVerified = true)
        assertEquals(verified, accountFrom(accountJson(verified)))
        assertFalse(verified.needsEmailVerification)
    }

    @Test fun olderSavedGoogleAccountsStayVerified() {
        // Written before email accounts existed: no "email_verified" field.
        val legacy = JSONObject().put("mode", "google").put("uid", "u1").put("email", "a@gmail.com").put("display_name", "")
        val parsed = accountFrom(legacy)
        assertEquals(AuthMode.GOOGLE, parsed.mode)
        assertTrue(parsed.emailVerified)
        assertFalse(parsed.needsEmailVerification)
        // An email account without the field is treated as not verified yet, so the reminder shows.
        assertTrue(accountFrom(JSONObject().put("mode", "email").put("uid", "u2").put("email", "b@example.com")).needsEmailVerification)
    }

    @Test fun signingInWithEmailKeepsTheEmailMode() {
        val state = PlannerState(date = LocalDate.of(2026, 12, 11))
        val fromSettings = AccountSessionLogic.applyAuthResult(state, AuthResult.SignedIn(email), fromWelcome = false)
        assertEquals(AuthMode.EMAIL, fromSettings.state.account.mode)
        assertFalse(fromSettings.state.account.emailVerified)
        val fromWelcome = AccountSessionLogic.applyAuthResult(state, AuthResult.SignedIn(email), fromWelcome = true)
        assertEquals(AuthMode.EMAIL, fromWelcome.pendingWelcomeAccount?.mode)
        // Google results still come back as Google.
        val google = AccountProfile(mode = AuthMode.GOOGLE, uid = "g1", email = "g@gmail.com")
        assertEquals(AuthMode.GOOGLE, AccountSessionLogic.applyAuthResult(state, AuthResult.SignedIn(google), false).state.account.mode)
        // Family screen email modal (fromWelcome = false, inlineError = true) shows errors inline and signs in directly.
        val modalError = AccountSessionLogic.applyAuthResult(state, AuthResult.Error("Email hoặc mật khẩu chưa đúng."), fromWelcome = false, inlineError = true)
        assertEquals("Email hoặc mật khẩu chưa đúng.", modalError.authError)
        assertNull(modalError.message)
        val modalSignedIn = AccountSessionLogic.applyAuthResult(state, AuthResult.SignedIn(email), fromWelcome = false, inlineError = true)
        assertEquals(email, modalSignedIn.state.account)
        assertNull(modalSignedIn.pendingWelcomeAccount)
        assertNull(modalSignedIn.authError)
    }

    @Test fun accountRefreshUpdatesVerificationAndSurfacesErrorsCleanly() {
        // Network/auth error keeps the current account and surfaces the error message.
        val (errAccount, errNote) = AccountSessionLogic.applyAccountRefresh(email, AccountRefreshResult.Error(GoogleAuthManager.EMAIL_NETWORK_MESSAGE))
        assertEquals(email, errAccount)
        assertEquals(GoogleAuthManager.EMAIL_NETWORK_MESSAGE, errNote)

        // Null user while signed in reports session expired instead of silently doing nothing.
        val (nullAccount, nullNote) = AccountSessionLogic.applyAccountRefresh(email, AccountRefreshResult.Loaded(null))
        assertEquals(email, nullAccount)
        assertEquals(GoogleAuthManager.SESSION_EXPIRED_MESSAGE, nullNote)

        // Mismatched UID reports session expired instead of silently doing nothing.
        val other = email.copy(uid = "uid-other", emailVerified = true)
        val (otherAccount, otherNote) = AccountSessionLogic.applyAccountRefresh(email, AccountRefreshResult.Loaded(other))
        assertEquals(email, otherAccount)
        assertEquals(GoogleAuthManager.SESSION_EXPIRED_MESSAGE, otherNote)

        // Still unverified reminds the user.
        val (stillAccount, stillNote) = AccountSessionLogic.applyAccountRefresh(email, AccountRefreshResult.Loaded(email))
        assertEquals(email, stillAccount)
        assertTrue(stillNote.orEmpty().contains("chưa được xác minh"))

        // Unverified -> verified updates the profile and confirms verification.
        val verified = email.copy(emailVerified = true)
        val (doneAccount, doneNote) = AccountSessionLogic.applyAccountRefresh(email, AccountRefreshResult.Loaded(verified))
        assertEquals(verified, doneAccount)
        assertTrue(doneNote.orEmpty().contains("Đã xác minh"))

        // Reload error mapping maps deleted/expired accounts to session expired, not wrong password.
        for (code in listOf("ERROR_USER_NOT_FOUND", "ERROR_USER_DISABLED", "ERROR_USER_TOKEN_EXPIRED", "ERROR_INVALID_USER_TOKEN")) {
            assertEquals(code, GoogleAuthManager.SESSION_EXPIRED_MESSAGE, GoogleAuthManager.mapAccountRefreshError(code))
        }
    }

    @Test fun emailErrorsAreExplainedInVietnameseWithoutRevealingAccounts() {
        val wrong = GoogleAuthManager.mapEmailAuthError("ERROR_WRONG_PASSWORD")
        // Unknown email and wrong password read the same, so the screen does not tell who has an account.
        assertEquals(wrong, GoogleAuthManager.mapEmailAuthError("ERROR_USER_NOT_FOUND"))
        assertEquals(wrong, GoogleAuthManager.mapEmailAuthError("ERROR_INVALID_CREDENTIAL"))
        assertTrue(GoogleAuthManager.mapEmailAuthError("ERROR_EMAIL_ALREADY_IN_USE").contains("đã có tài khoản"))
        assertTrue(GoogleAuthManager.mapEmailAuthError("ERROR_WEAK_PASSWORD").contains("8 ký tự"))
        assertEquals(GoogleAuthManager.EMAIL_NETWORK_MESSAGE, GoogleAuthManager.mapEmailAuthError("ERROR_NETWORK_REQUEST_FAILED"))
        assertEquals(GoogleAuthManager.EMAIL_GENERIC_MESSAGE, GoogleAuthManager.mapEmailAuthError("ERROR_SOMETHING_NEW"))
        assertEquals(GoogleAuthManager.EMAIL_GENERIC_MESSAGE, GoogleAuthManager.mapEmailAuthError(null))
    }

    @Test fun guestIsNeverSignedIn() {
        assertFalse(AccountProfile().isSignedIn)
        assertFalse(AccountProfile(mode = AuthMode.EMAIL, email = "").isSignedIn)
        assertNull(AccountProfile().takeIf { it.needsEmailVerification })
    }
}
