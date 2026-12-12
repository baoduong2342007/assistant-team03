package vn.team03.bepnha

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OnboardingUiTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var app: Application

    @Before fun resetLocalState() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        app = context.applicationContext as Application
        context.getSharedPreferences("bep_nha_planner_v2", 0).edit().clear().commit()
        context.getSharedPreferences(PlannerStorage.WELCOME_PREFS, 0).edit().clear().commit()
        context.getSharedPreferences("bep_nha_chat", 0).edit().clear().commit()
        ReminderStore.synchronize(context, "[]")
    }

    @After fun cleanupLocalState() {
        compose.waitForIdle()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.getSharedPreferences("bep_nha_planner_v2", 0).edit().clear().commit()
        context.getSharedPreferences(PlannerStorage.WELCOME_PREFS, 0).edit().clear().commit()
        context.getSharedPreferences("bep_nha_chat", 0).edit().clear().commit()
        ReminderStore.synchronize(context, "[]")
    }

    private fun fakeActions() = NativeActions(
        notifications = {},
        exactAlarms = {},
        calendar = {},
        copy = {},
        pickTime = { _, _ -> },
        signInWithGoogle = { it(AuthResult.Cancelled) },
        signOutGoogle = { it() },
        emailAuth = { _, _, _, done -> done(AuthResult.Cancelled) },
        sendPasswordReset = { _, done -> done(null) },
    )

    private fun setAppContent(vm: PlannerViewModel) {
        compose.setContent {
            val baseDensity = LocalDensity.current
            BepNhaTheme {
                val mealPhoto = ImageBitmap.imageResource(R.drawable.family_meal)
                CompositionLocalProvider(
                    LocalMealPhoto provides mealPhoto,
                    LocalDensity provides Density(baseDensity.density, fontScale = 1f),
                ) {
                    BepNhaApp(vm, fakeActions())
                }
            }
        }
    }

    @Test fun fullHybridFlowCoversStagesOneThroughFour() {
        val vm = PlannerViewModel(app, SavedStateHandle())
        setAppContent(vm)

        // Stage 1 appears after Guest entry and allows toggling Simple Mode.
        compose.onNodeWithTag("welcome-guest").performScrollTo().performClick()
        compose.onNodeWithTag("onboarding-intro").assertIsDisplayed()
        compose.onNodeWithTag("onboarding-intro-simple-mode").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(vm.state.simpleMode) }

        // Enter Stage 2 Spotlight (Step 1 / 3).
        compose.onNodeWithTag("onboarding-intro-start").performClick()
        compose.onNodeWithTag("spotlight-dock").assertIsDisplayed()
        compose.onNodeWithTag("spotlight-step-label").assertTextEquals("Bước 1 / 3")

        // Tap the real highlighted action button on Step 1 -> opens Assistant and shows Stage 3 hint.
        compose.onNodeWithTag("home-ai-plan-next").performClick()
        compose.onNodeWithTag("assistant-screen").assertIsDisplayed()
        compose.onNodeWithTag("hint-assistant-tools").assertIsDisplayed()
        compose.onNodeWithTag("hint-assistant-tools-dismiss").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("hint-assistant-tools").assertDoesNotExist()

        // Returning to Home resumes Spotlight seamlessly at Step 2 / 3.
        compose.runOnIdle { vm.back() }
        compose.onNodeWithTag("spotlight-step-label").assertTextEquals("Bước 2 / 3")

        // Advance to Step 3 / 3 (Bottom Navigation), then tap Profile tab to finish Stage 2.
        compose.onNodeWithTag("spotlight-next").performClick()
        compose.onNodeWithTag("spotlight-step-label").assertTextEquals("Bước 3 / 3")
        compose.onNodeWithTag("tab-profile").performClick()
        compose.runOnIdle { assertNull(vm.onboarding.spotlightStep) }

        // Stage 3 hint on Profile appears when diet is empty.
        compose.onNodeWithTag("profile-hub").performScrollToNode(hasTestTag("hint-profile-diet"))
        compose.onNodeWithTag("hint-profile-diet").assertIsDisplayed()
        compose.onNodeWithTag("hint-profile-diet-dismiss").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("hint-profile-diet").assertDoesNotExist()

        // Stage 4: Replay tutorial from Profile jumps back to Home Step 1 and re-enables Stage 3 hints.
        compose.onNodeWithTag("profile-hub").performScrollToNode(hasTestTag("profile-row-tutorial"))
        compose.onNodeWithTag("profile-row-tutorial").performClick()
        compose.onNodeWithTag("spotlight-dock").assertIsDisplayed()
        compose.onNodeWithTag("spotlight-step-label").assertTextEquals("Bước 1 / 3")
        compose.runOnIdle {
            assertEquals(SpotlightStep.ASK_MEAL, vm.onboarding.spotlightStep)
            assertTrue(vm.shouldShowHint(FeatureHint.ASSISTANT_TOOLS))
            assertTrue(vm.shouldShowHint(FeatureHint.PROFILE_DIET))
        }
    }

    @Test fun upgradedExistingUserSkipsStagesOneAndTwoButSeesStageThreeHints() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.getSharedPreferences(PlannerStorage.WELCOME_PREFS, 0).edit().putBoolean("seen", true).commit()

        val vm = PlannerViewModel(app, SavedStateHandle())
        setAppContent(vm)

        compose.onNodeWithTag("onboarding-intro").assertDoesNotExist()
        compose.onNodeWithTag("spotlight-dock").assertDoesNotExist()
        compose.onNodeWithTag("hero-ask-kitchen").assertIsDisplayed()
        compose.runOnIdle {
            assertFalse(vm.showOnboardingIntro)
            assertNull(vm.activeHomeSpotlight)
            assertTrue(vm.shouldShowHint(FeatureHint.PLAN_MODES))
        }

        // Entering Plan tab shows Stage 3 hint once.
        compose.onNodeWithTag("tab-plan").performClick()
        compose.onNodeWithTag("hint-plan-modes").assertIsDisplayed()
        compose.onNodeWithTag("hint-plan-modes-dismiss").performClick()
        compose.onNodeWithTag("hint-plan-modes").assertDoesNotExist()
    }
}
