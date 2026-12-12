package vn.team03.bepnha

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingTest {
    @Test fun defaultStateMatchesUpgradedExistingUser() {
        val state = OnboardingState()
        assertFalse(state.introPending)
        assertNull(state.spotlightStep)
        assertTrue(FeatureHint.entries.all(state::shouldShowHint))
    }

    @Test fun newUserFlowAdvancesThroughAllStages() {
        val stage1 = OnboardingState().startForNewUser()
        assertTrue(stage1.introPending)
        assertNull(stage1.spotlightStep)

        val step1 = stage1.finishIntro(startSpotlight = true)
        assertFalse(step1.introPending)
        assertEquals(SpotlightStep.ASK_MEAL, step1.spotlightStep)

        val step2 = step1.nextSpotlight()
        assertEquals(SpotlightStep.COOK_ALONG, step2.spotlightStep)

        val backToStep1 = step2.previousSpotlight()
        assertEquals(SpotlightStep.ASK_MEAL, backToStep1.spotlightStep)
        // Going previous on the first step stays on the first step.
        assertEquals(SpotlightStep.ASK_MEAL, backToStep1.previousSpotlight().spotlightStep)

        val step3 = step2.nextSpotlight()
        assertEquals(SpotlightStep.BOTTOM_NAV, step3.spotlightStep)

        val done = step3.nextSpotlight()
        assertNull(done.spotlightStep)
    }

    @Test fun skipIntroBypassesSpotlight() {
        val skipped = OnboardingState().startForNewUser().finishIntro(startSpotlight = false)
        assertFalse(skipped.introPending)
        assertNull(skipped.spotlightStep)
    }

    @Test fun skipSpotlightClearsActiveStep() {
        val skipped = OnboardingState(spotlightStep = SpotlightStep.COOK_ALONG).skipSpotlight()
        assertNull(skipped.spotlightStep)
    }

    @Test fun tappingRealSpotlightTargetAdvancesToResumeNextStep() {
        val atStep1 = OnboardingState(spotlightStep = SpotlightStep.ASK_MEAL)
        val afterTap1 = atStep1.onSpotlightTargetTapped(SpotlightStep.ASK_MEAL)
        assertEquals(SpotlightStep.COOK_ALONG, afterTap1.spotlightStep)

        // Tapping a different step does not disturb the current spotlight step.
        assertEquals(SpotlightStep.COOK_ALONG, afterTap1.onSpotlightTargetTapped(SpotlightStep.ASK_MEAL).spotlightStep)

        val afterTap2 = afterTap1.onSpotlightTargetTapped(SpotlightStep.COOK_ALONG)
        assertEquals(SpotlightStep.BOTTOM_NAV, afterTap2.spotlightStep)

        val afterTap3 = afterTap2.onSpotlightTargetTapped(SpotlightStep.BOTTOM_NAV)
        assertNull(afterTap3.spotlightStep)
    }

    @Test fun featureHintsDismissIndependentlyAndReplayResetsBothStage2AndStage3() {
        var state = OnboardingState()
        for (hint in FeatureHint.entries) {
            assertTrue(state.shouldShowHint(hint))
            state = state.dismissHint(hint)
            assertFalse(state.shouldShowHint(hint))
        }

        val replayed = state.replayTutorial()
        assertFalse(replayed.introPending)
        assertEquals(SpotlightStep.ASK_MEAL, replayed.spotlightStep)
        assertTrue(FeatureHint.entries.all(replayed::shouldShowHint))
    }

    @Test fun lookupByIndexAndKeyHandlesInvalidValuesSafely() {
        assertNull(SpotlightStep.fromIndex(-1))
        assertNull(SpotlightStep.fromIndex(99))
        assertEquals(SpotlightStep.ASK_MEAL, SpotlightStep.fromIndex(0))
        assertEquals(SpotlightStep.COOK_ALONG, SpotlightStep.fromIndex(1))
        assertEquals(SpotlightStep.BOTTOM_NAV, SpotlightStep.fromIndex(2))

        assertNull(SpotlightStep.fromName(null))
        assertNull(SpotlightStep.fromName(""))
        assertNull(SpotlightStep.fromName("UNKNOWN"))
        SpotlightStep.entries.forEach { step ->
            assertEquals(step, SpotlightStep.fromName(step.name))
        }

        assertNull(FeatureHint.fromKey("unknown"))
        FeatureHint.entries.forEach { hint ->
            assertEquals(hint, FeatureHint.fromKey(hint.key))
        }
    }

    @Test fun startForNewUserClearsPriorHintDismissals() {
        val withSeenHints = OnboardingState(seenHints = FeatureHint.entries.toSet())
        val fresh = withSeenHints.startForNewUser()
        assertTrue(fresh.introPending)
        assertNull(fresh.spotlightStep)
        assertTrue(FeatureHint.entries.all(fresh::shouldShowHint))
    }
}
