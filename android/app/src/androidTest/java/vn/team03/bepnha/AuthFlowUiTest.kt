package vn.team03.bepnha

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AuthFlowUiTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var app: Application

    @Before fun resetLocalState() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        app = context.applicationContext as Application
        context.getSharedPreferences("bep_nha_planner_v2", 0).edit().clear().commit()
        context.getSharedPreferences(PlannerStorage.WELCOME_PREFS, 0).edit().clear().commit()
        ReminderStore.synchronize(context, "[]")
    }

    private fun fakeActions(
        onSignIn: ((AuthResult) -> Unit) -> Unit = { it(AuthResult.Cancelled) },
        onSignOut: (() -> Unit) -> Unit = { it() },
        onEmail: (Boolean, String, String, (AuthResult) -> Unit) -> Unit = { _, _, _, done -> done(AuthResult.Cancelled) },
        onReset: (String, (String?) -> Unit) -> Unit = { _, done -> done(null) },
    ) = NativeActions(
        notifications = {},
        exactAlarms = {},
        calendar = {},
        copy = {},
        pickTime = { _, _ -> },
        signInWithGoogle = onSignIn,
        signOutGoogle = onSignOut,
        emailAuth = onEmail,
        sendPasswordReset = onReset,
    )

    private fun setAppContent(vm: PlannerViewModel, actions: NativeActions) {
        compose.setContent {
            BepNhaTheme {
                val mealPhoto = ImageBitmap.imageResource(R.drawable.family_meal)
                CompositionLocalProvider(LocalMealPhoto provides mealPhoto) {
                    BepNhaApp(vm, actions)
                }
            }
        }
    }

    @Test fun welcomeShowsLoginErrorThenSignInAndBackCancelsTemporarySession() {
        val vm = PlannerViewModel(app, SavedStateHandle())
        var attempt = 0
        var signOutCount = 0
        val signedInAccount = AccountProfile(
            mode = AuthMode.GOOGLE,
            uid = "uid-ui-1",
            email = "giadinh.ui@gmail.com",
            displayName = "Nhà cô Mai",
        )
        val actions = fakeActions(
            onSignIn = { callback ->
                attempt++
                if (attempt == 1) callback(AuthResult.Error(GoogleAuthManager.NETWORK_ERROR_MESSAGE))
                else callback(AuthResult.SignedIn(signedInAccount))
            },
            onSignOut = { done ->
                signOutCount++
                done()
            },
        )
        setAppContent(vm, actions)

        // Welcome intro displays primary Login and secondary Guest actions.
        compose.onNodeWithTag("welcome-login").assertIsDisplayed().assertTextContains("Tiếp tục với Google")
        compose.onNodeWithTag("welcome-guest").performScrollTo().assertIsDisplayed().assertTextContains("Dùng thử", substring = true)

        // First tap returns network error and renders inline banner.
        compose.onNodeWithTag("welcome-login").performClick()
        compose.onNodeWithTag("welcome-auth-error").assertIsDisplayed()
        compose.onNodeWithText(GoogleAuthManager.NETWORK_ERROR_MESSAGE).assertIsDisplayed()

        // Second tap succeeds and transitions to WelcomeSetup without persisting account prematurely.
        compose.onNodeWithTag("welcome-login").performClick()
        compose.onNodeWithTag("welcome-setup").assertIsDisplayed()
        compose.onNodeWithTag("welcome-signed-in-email")
            .assertIsDisplayed()
            .assertTextContains("giadinh.ui@gmail.com", substring = true)
        compose.onNodeWithTag("welcome-name").assertTextContains("Nhà cô Mai")
        compose.runOnIdle {
            assertFalse(vm.state.account.isSignedIn)
            assertEquals(signedInAccount, vm.pendingWelcomeAccount)
        }

        // Going back from WelcomeSetup cancels the temporary sign-in cleanly.
        compose.onNodeWithTag("welcome-back").performClick()
        compose.onNodeWithTag("welcome-login").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(1, signOutCount)
            assertFalse(vm.state.account.isSignedIn)
            assertNull(vm.pendingWelcomeAccount)
        }
    }

    @Test fun guestCanEnterAppAndSignInThenSignOutFromFamilyScreen() {
        val vm = PlannerViewModel(app, SavedStateHandle())
        var signOutCount = 0
        val signedInAccount = AccountProfile(
            mode = AuthMode.GOOGLE,
            uid = "uid-ui-2",
            email = "bepnha.family@gmail.com",
            displayName = "Gia đình An",
        )
        val actions = fakeActions(
            onSignIn = { callback -> callback(AuthResult.SignedIn(signedInAccount)) },
            onSignOut = { done ->
                signOutCount++
                done()
            },
        )
        setAppContent(vm, actions)

        // Enter as guest.
        compose.onNodeWithTag("welcome-guest").performScrollTo().performClick()
        compose.onNodeWithTag("home-greeting").assertIsDisplayed()

        // Navigate to Family screen and bring AccountCard cleanly into view.
        compose.onNodeWithTag("more-menu").performClick()
        compose.onNodeWithContentDescription("Thông tin gia đình").performClick()
        compose.onNodeWithTag("family-list").performScrollToNode(hasTestTag("account-card"))
        compose.onNodeWithTag("account-status").assertTextEquals("Đang dùng thử (Khách)")

        // Sign in from Family screen and verify signed-in email appears.
        compose.onNodeWithTag("account-google-signin").performClick()
        compose.onNodeWithTag("family-list").performScrollToNode(hasTestTag("account-card"))
        compose.onNodeWithTag("account-status").assertTextEquals("Đã đăng nhập Gmail")
        compose.onNodeWithTag("account-email").assertTextEquals("bepnha.family@gmail.com")

        // Sign out via confirmation dialog and return to Guest mode.
        compose.onNodeWithTag("family-list").performScrollToNode(hasTestTag("account-sign-out"))
        compose.onNodeWithTag("account-sign-out").assertIsDisplayed().performClick()
        compose.onNodeWithText("Đăng xuất tài khoản?").assertIsDisplayed()
        compose.onNodeWithTag("account-sign-out-confirm").performClick()
        compose.onNodeWithTag("family-list").performScrollToNode(hasTestTag("account-card"))
        compose.onNodeWithTag("account-status").assertTextEquals("Đang dùng thử (Khách)")
        compose.runOnIdle {
            assertEquals(1, signOutCount)
            assertFalse(vm.state.account.isSignedIn)
        }
    }

    @Test fun guestCanSignInWithEmailFromFamilyScreen() {
        val vm = PlannerViewModel(app, SavedStateHandle())
        val emailAccount = AccountProfile(AuthMode.EMAIL, "uid-email-family", "nha@example.com", "", emailVerified = false)
        var attempts = 0
        setAppContent(vm, fakeActions(onEmail = { _, _, _, done ->
            attempts++
            if (attempts == 1) done(AuthResult.Error(GoogleAuthManager.mapEmailAuthError("ERROR_INVALID_CREDENTIAL")))
            else done(AuthResult.SignedIn(emailAccount))
        }))

        // Enter as guest and open Family -> AccountCard.
        compose.onNodeWithTag("welcome-guest").performScrollTo().performClick()
        compose.onNodeWithTag("home-greeting").assertIsDisplayed()
        compose.onNodeWithTag("more-menu").performClick()
        compose.onNodeWithContentDescription("Thông tin gia đình").performClick()
        compose.onNodeWithTag("family-list").performScrollToNode(hasTestTag("account-email-signin"))
        compose.onNodeWithTag("account-email-signin").performClick()

        // Modal opens without Guest/Google buttons; wrong password shows inline error inside modal
        // and submit button returns to its idle label (never stuck on "Đang đăng nhập…").
        compose.onNodeWithTag("auth-close").assertIsDisplayed()
        compose.onNodeWithTag("welcome-guest").assertDoesNotExist()
        compose.onNodeWithTag("auth-email").performTextInput("nha@example.com")
        compose.onNodeWithTag("auth-password").performTextInput("sai-mat-khau")
        compose.onNodeWithTag("auth-submit").performScrollTo().performClick()
        compose.onNodeWithTag("welcome-auth-error").assertIsDisplayed()
        compose.onNodeWithTag("auth-submit").assertTextEquals("Đăng nhập")

        // Closing the modal clears authError cleanly; reopening has no stale error banner.
        compose.onNodeWithTag("auth-close").performClick()
        compose.onNodeWithTag("auth-close").assertDoesNotExist()
        compose.runOnIdle { assertNull(vm.authError) }
        compose.onNodeWithTag("account-email-signin").performClick()
        compose.onNodeWithTag("welcome-auth-error").assertDoesNotExist()

        // Retry succeeds, closes the modal, and shows signed-in email status on AccountCard.
        compose.onNodeWithTag("auth-email").performTextInput("nha@example.com")
        compose.onNodeWithTag("auth-password").performTextInput("Matkhau123")
        compose.onNodeWithTag("auth-submit").performScrollTo().performClick()
        compose.onNodeWithTag("auth-close").assertDoesNotExist()
        compose.onNodeWithTag("family-list").performScrollToNode(hasTestTag("account-card"))
        compose.onNodeWithTag("account-status").assertTextEquals("Đã đăng nhập bằng email")
        compose.onNodeWithTag("account-email").assertTextEquals("nha@example.com")
        compose.runOnIdle { assertEquals(emailAccount, vm.state.account) }
    }

    @Test fun emailModalDisablesCloseAndTabsWhileAuthIsInFlight() {
        val vm = PlannerViewModel(app, SavedStateHandle())
        val emailAccount = AccountProfile(AuthMode.EMAIL, "uid-email-busy", "busy@example.com", "", emailVerified = true)
        var pendingDone: ((AuthResult) -> Unit)? = null
        setAppContent(vm, fakeActions(onEmail = { _, _, _, done -> pendingDone = done }))

        compose.onNodeWithTag("welcome-guest").performScrollTo().performClick()
        compose.onNodeWithTag("more-menu").performClick()
        compose.onNodeWithContentDescription("Thông tin gia đình").performClick()
        compose.onNodeWithTag("family-list").performScrollToNode(hasTestTag("account-email-signin"))
        compose.onNodeWithTag("account-email-signin").performClick()

        compose.onNodeWithTag("auth-email").performTextInput("busy@example.com")
        compose.onNodeWithTag("auth-password").performTextInput("Matkhau123")
        compose.onNodeWithTag("auth-submit").performScrollTo().performClick()

        compose.onNodeWithTag("auth-close").assertIsNotEnabled()
        compose.onNodeWithTag("auth-tab-signup").assertIsNotEnabled()
        compose.onNodeWithTag("auth-submit").assertTextEquals("Đang đăng nhập…")

        compose.runOnIdle { pendingDone?.invoke(AuthResult.SignedIn(emailAccount)) }
        compose.onNodeWithTag("auth-close").assertDoesNotExist()
        compose.runOnIdle { assertEquals(emailAccount, vm.state.account) }
    }

    @Test fun passwordResetLocksNavigationWhileInFlightAndStaleRefreshErrorIsIgnored() {
        val vm = PlannerViewModel(app, SavedStateHandle())
        var pendingReset: ((String?) -> Unit)? = null
        setAppContent(vm, fakeActions(onReset = { _, done -> pendingReset = done }))

        // Open Forgot Password, start a reset, and verify Back is locked while in flight.
        compose.onNodeWithTag("auth-email").performTextInput("reset@example.com")
        compose.onNodeWithTag("auth-forgot").performClick()
        compose.onNodeWithTag("auth-reset-send").performClick()
        compose.onNodeWithTag("auth-back").assertIsNotEnabled()
        compose.onNodeWithTag("auth-reset-send").assertIsNotEnabled()
        compose.runOnIdle { assertTrue(vm.passwordResetBusy) }

        // Completing with an error surfaces the banner and re-enables Back.
        compose.runOnIdle { pendingReset?.invoke(GoogleAuthManager.EMAIL_NETWORK_MESSAGE) }
        compose.onNodeWithTag("auth-reset-error").assertIsDisplayed()
        compose.onNodeWithTag("auth-back").assertIsEnabled()

        // Retry succeeds and transitions to SentPage cleanly.
        compose.onNodeWithTag("auth-reset-send").performClick()
        compose.runOnIdle { pendingReset?.invoke(null) }
        compose.onNodeWithTag("auth-sent-text").assertIsDisplayed()
        compose.runOnIdle { assertFalse(vm.passwordResetBusy) }

        // Epoch guard: switching accounts invalidates an in-flight refresh error from the previous session.
        compose.runOnIdle {
            val firstAccount = AccountProfile(AuthMode.EMAIL, "uid-r1", "reset@example.com", "", emailVerified = false)
            val secondAccount = AccountProfile(AuthMode.EMAIL, "uid-r2", "other@example.com", "", emailVerified = false)
            val token1 = vm.onGoogleSignInStarted()
            vm.onGoogleSignInResult(AuthResult.SignedIn(firstAccount), fromWelcome = false, token = token1)
            val refreshEpoch = vm.currentAuthEpoch()
            vm.signOutAccount()
            val token2 = vm.onGoogleSignInStarted()
            vm.onGoogleSignInResult(AuthResult.SignedIn(secondAccount), fromWelcome = false, token = token2)
            val signedInMessage = vm.message
            vm.onAccountRefreshed(AccountRefreshResult.Error(GoogleAuthManager.EMAIL_NETWORK_MESSAGE), expectedEpoch = refreshEpoch)
            assertEquals(signedInMessage, vm.message)
        }
    }

    @Test fun staleSignInCallbackAfterWipeIsIgnoredEvenWhenNewerSignInStartsWithSameUid() {
        val vm = PlannerViewModel(app, SavedStateHandle())
        setAppContent(vm, fakeActions())
        val sameUidAccount = AccountProfile(AuthMode.GOOGLE, "uid-same", "same@gmail.com", "Nhà mình")

        var tokenA: Int? = null
        compose.runOnIdle {
            tokenA = vm.onGoogleSignInStarted()
            assertNotNull(tokenA)
            // Wipe invalidates attempt A.
            vm.wipeAllLocalData()
        }
        // Wait for wipe completion so attempt B can start.
        compose.waitUntil(5_000) { !vm.wipeInProgress }

        compose.runOnIdle {
            val tokenB = vm.onGoogleSignInStarted()
            assertNotNull(tokenB)
            assertNotEquals(tokenA, tokenB)

            // Late callback from attempt A (even with the same UID) must be ignored and must not cancel B.
            vm.onGoogleSignInResult(AuthResult.SignedIn(sameUidAccount), fromWelcome = true, token = tokenA)
            assertNull(vm.pendingWelcomeAccount)
            assertTrue(vm.authBusy)

            // Attempt B callback succeeds cleanly.
            vm.onGoogleSignInResult(AuthResult.SignedIn(sameUidAccount), fromWelcome = true, token = tokenB)
            assertEquals(sameUidAccount, vm.pendingWelcomeAccount)
            assertFalse(vm.authBusy)
        }
    }

    @Test fun signUpTabValidatesFieldsThenOpensFamilySetup() {
        val vm = PlannerViewModel(app, SavedStateHandle())
        val created = AccountProfile(AuthMode.EMAIL, "uid-email-ui", "me@example.com", "", emailVerified = false)
        var request: Triple<Boolean, String, String>? = null
        setAppContent(vm, fakeActions(onEmail = { signUp, email, password, done ->
            request = Triple(signUp, email, password)
            done(AuthResult.SignedIn(created))
        }))

        compose.onNodeWithTag("auth-tab-signup").performClick()
        compose.onNodeWithTag("auth-submit").performScrollTo().performClick()
        compose.onNodeWithText("Bạn nhập email nhé.").assertIsDisplayed()

        compose.onNodeWithTag("auth-email").performTextInput("me@example.com")
        // The checklist stays folded until the first character, then follows every character typed.
        compose.onNodeWithTag("auth-password-checklist").assertDoesNotExist()
        compose.onNodeWithTag("auth-password").performTextInput("ngan")
        compose.onNodeWithTag("auth-password-checklist").assertIsDisplayed()
        compose.onNodeWithTag("auth-rule-1").assertContentDescriptionEquals("Đã đạt: Có chữ thường (a–z)")
        compose.onNodeWithTag("auth-rule-0").assertContentDescriptionEquals("Chưa đạt: Ít nhất 8 ký tự")
        compose.onNodeWithTag("auth-confirm").performTextInput("khac")
        compose.onNodeWithTag("auth-submit").performScrollTo().performClick()
        compose.onNodeWithText("Mật khẩu nhập lại chưa khớp.").assertExists()
        compose.runOnIdle { assertNull(request) }

        // Long enough and matching, but no capital letter: still not sent.
        compose.onNodeWithTag("auth-password").performTextClearance()
        compose.onNodeWithTag("auth-password").performTextInput("matkhau123")
        compose.onNodeWithTag("auth-confirm").performTextClearance()
        compose.onNodeWithTag("auth-confirm").performTextInput("matkhau123")
        compose.onNodeWithTag("auth-rule-2").assertContentDescriptionEquals("Chưa đạt: Có chữ hoa (A–Z)")
        compose.onNodeWithTag("auth-submit").performScrollTo().performClick()
        compose.runOnIdle { assertNull(request) }

        compose.onNodeWithTag("auth-password").performTextClearance()
        compose.onNodeWithTag("auth-password").performTextInput("Matkhau123")
        compose.onNodeWithTag("auth-confirm").performTextClearance()
        compose.onNodeWithTag("auth-confirm").performTextInput("Matkhau123")
        for (rule in 0..3) compose.onNodeWithTag("auth-rule-$rule").assertContentDescriptionContains("Đã đạt", substring = true)
        compose.onNodeWithTag("auth-submit").performScrollTo().performClick()

        compose.onNodeWithTag("welcome-setup").assertIsDisplayed()
        compose.onNodeWithTag("welcome-signed-in-email").assertTextContains("me@example.com", substring = true)
        compose.runOnIdle {
            assertEquals(Triple(true, "me@example.com", "Matkhau123"), request)
            assertEquals(created, vm.pendingWelcomeAccount)
        }
    }

    @Test fun wrongPasswordShowsBannerOnLoginTab() {
        val vm = PlannerViewModel(app, SavedStateHandle())
        setAppContent(vm, fakeActions(onEmail = { _, _, _, done ->
            done(AuthResult.Error(GoogleAuthManager.mapEmailAuthError("ERROR_INVALID_CREDENTIAL")))
        }))
        compose.onNodeWithTag("auth-email").performTextInput("me@example.com")
        compose.onNodeWithTag("auth-password").performTextInput("sai-mat-khau")
        compose.onNodeWithTag("auth-submit").performScrollTo().performClick()
        compose.onNodeWithTag("welcome-auth-error").assertIsDisplayed()
        compose.onNodeWithText("Email hoặc mật khẩu chưa đúng.").assertIsDisplayed()
        compose.runOnIdle { assertNull(vm.pendingWelcomeAccount) }

        // The error belongs to the login tab: switching to sign-up clears it, and it does not come back.
        compose.onNodeWithTag("auth-tab-signup").performClick()
        compose.onNodeWithTag("welcome-auth-error").assertDoesNotExist()
        compose.onNodeWithTag("auth-tab-login").performClick()
        compose.onNodeWithTag("welcome-auth-error").assertDoesNotExist()
        compose.runOnIdle { assertNull(vm.authError) }
    }

    @Test fun forgotPasswordSendsALinkAndKeepsTheWordingNeutral() {
        val vm = PlannerViewModel(app, SavedStateHandle())
        val sentTo = mutableListOf<String>()
        setAppContent(vm, fakeActions(onReset = { email, done -> sentTo += email; done(null) }))

        compose.onNodeWithTag("auth-email").performTextInput("me@example.com")
        compose.onNodeWithTag("auth-forgot").performClick()
        // The email typed on the login tab is carried over.
        compose.onNodeWithTag("auth-reset-email").assertTextContains("me@example.com")
        compose.onNodeWithTag("auth-reset-send").performClick()

        compose.onNodeWithTag("auth-sent-text").assertTextContains("Nếu me@example.com có tài khoản", substring = true)
        compose.onNodeWithTag("auth-resend").assertIsNotEnabled()
        compose.onNodeWithTag("auth-back-to-login").performScrollTo().performClick()
        compose.onNodeWithTag("auth-tab-login").assertIsDisplayed().assertIsSelected()
        compose.runOnIdle { assertEquals(listOf("me@example.com"), sentTo) }
    }
}
