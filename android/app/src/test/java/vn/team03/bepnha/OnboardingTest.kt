package vn.team03.bepnha

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingTest {
    @Test fun defaultStateMatchesUpgradedExistingUser() {
        val state = OnboardingState()
        assertNull(state.spotlightStep)
        assertTrue(FeatureHint.entries.all(state::shouldShowHint))
    }

    @Test fun newUserFlowStartsDirectlyAtSpotlightAndAdvancesThroughAllSteps() {
        val step1 = OnboardingState().startForNewUser()
        assertEquals(SpotlightStep.SEARCH, step1.spotlightStep)

        val step2 = step1.nextSpotlight()
        assertEquals(SpotlightStep.ASK_MEAL, step2.spotlightStep)

        val backToStep1 = step2.previousSpotlight()
        assertEquals(SpotlightStep.SEARCH, backToStep1.spotlightStep)
        assertEquals(SpotlightStep.SEARCH, backToStep1.previousSpotlight().spotlightStep)

        val step3 = step2.nextSpotlight()
        assertEquals(SpotlightStep.COOK_ALONG, step3.spotlightStep)

        val step4 = step3.nextSpotlight()
        assertEquals(SpotlightStep.BOTTOM_NAV, step4.spotlightStep)

        val done = step4.nextSpotlight()
        assertNull(done.spotlightStep)
    }

    @Test fun skipSpotlightClearsActiveStep() {
        val skipped = OnboardingState(spotlightStep = SpotlightStep.COOK_ALONG).skipSpotlight()
        assertNull(skipped.spotlightStep)
    }

    @Test fun tappingRealSpotlightTargetAdvancesToResumeNextStep() {
        val atStep1 = OnboardingState(spotlightStep = SpotlightStep.SEARCH)
        val afterTap1 = atStep1.onSpotlightTargetTapped(SpotlightStep.SEARCH)
        assertEquals(SpotlightStep.ASK_MEAL, afterTap1.spotlightStep)

        // Tapping a different step does not disturb the current spotlight step.
        assertEquals(SpotlightStep.ASK_MEAL, afterTap1.onSpotlightTargetTapped(SpotlightStep.SEARCH).spotlightStep)

        val afterTap2 = afterTap1.onSpotlightTargetTapped(SpotlightStep.ASK_MEAL)
        assertEquals(SpotlightStep.COOK_ALONG, afterTap2.spotlightStep)

        val afterTap3 = afterTap2.onSpotlightTargetTapped(SpotlightStep.COOK_ALONG)
        assertEquals(SpotlightStep.BOTTOM_NAV, afterTap3.spotlightStep)

        val afterTap4 = afterTap3.onSpotlightTargetTapped(SpotlightStep.BOTTOM_NAV)
        assertNull(afterTap4.spotlightStep)
    }

    @Test fun featureHintsDismissIndependentlyAndReplayResetsBothSpotlightAndHints() {
        var state = OnboardingState()
        for (hint in FeatureHint.entries) {
            assertTrue(state.shouldShowHint(hint))
            state = state.dismissHint(hint)
            assertFalse(state.shouldShowHint(hint))
        }

        val replayed = state.replayTutorial()
        assertEquals(SpotlightStep.SEARCH, replayed.spotlightStep)
        assertTrue(FeatureHint.entries.all(replayed::shouldShowHint))
    }

    @Test fun lookupByIndexAndKeyHandlesInvalidValuesSafely() {
        assertNull(SpotlightStep.fromIndex(-1))
        assertNull(SpotlightStep.fromIndex(99))
        assertEquals(SpotlightStep.SEARCH, SpotlightStep.fromIndex(0))
        assertEquals(SpotlightStep.ASK_MEAL, SpotlightStep.fromIndex(1))
        assertEquals(SpotlightStep.COOK_ALONG, SpotlightStep.fromIndex(2))
        assertEquals(SpotlightStep.BOTTOM_NAV, SpotlightStep.fromIndex(3))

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
        assertEquals(SpotlightStep.SEARCH, fresh.spotlightStep)
        assertTrue(FeatureHint.entries.all(fresh::shouldShowHint))
    }
}
