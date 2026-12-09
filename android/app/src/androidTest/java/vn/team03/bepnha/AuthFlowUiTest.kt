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
    ) = NativeActions(
        notifications = {},
        exactAlarms = {},
        calendar = {},
        copy = {},
        pickTime = { _, _ -> },
        signInWithGoogle = onSignIn,
        signOutGoogle = onSignOut,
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
        compose.onNodeWithTag("welcome-login").assertIsDisplayed().assertTextContains("Đăng nhập")
        compose.onNodeWithTag("welcome-guest").assertIsDisplayed().assertTextContains("Dùng thử ngay")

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
        compose.onNodeWithTag("welcome-guest").performClick()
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
        compose.onNodeWithTag("account-sign-out").assertIsDisplayed().performClick()
        compose.onNodeWithText("Đăng xuất tài khoản?").assertIsDisplayed()
        compose.onNode(hasText("Đăng xuất") and hasClickAction() and !hasTestTag("account-sign-out")).performClick()
        compose.onNodeWithTag("account-status").assertTextEquals("Đang dùng thử (Khách)")
        compose.runOnIdle {
            assertEquals(1, signOutCount)
            assertFalse(vm.state.account.isSignedIn)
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
}
