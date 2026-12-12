package vn.team03.bepnha

/**
 * The 3 sequential spotlight steps on the Home screen (Stage 2 of Hybrid Onboarding).
 */
enum class SpotlightStep(val index: Int) {
    ASK_MEAL(0),
    COOK_ALONG(1),
    BOTTOM_NAV(2);

    fun next(): SpotlightStep? = entries.firstOrNull { it.index == index + 1 }
    fun previous(): SpotlightStep? = entries.firstOrNull { it.index == index - 1 }

    companion object {
        fun fromIndex(index: Int): SpotlightStep? = entries.firstOrNull { it.index == index }
        fun fromName(name: String?): SpotlightStep? = entries.firstOrNull { it.name == name }
    }
}

/**
 * The 5 single-time contextual tooltips anchored to real controls inside sub-screens (Stage 3).
 */
enum class FeatureHint(val key: String) {
    ASSISTANT_TOOLS("assistant_tools"),
    COOK_VOICE("cook_voice"),
    PLAN_MODES("plan_modes"),
    SHOPPING_TOOLS("shopping_tools"),
    PROFILE_DIET("profile_diet");

    companion object {
        fun fromKey(key: String): FeatureHint? = entries.firstOrNull { it.key == key }
    }
}

/**
 * Pure immutable state machine for the 4-stage Hybrid Onboarding flow.
 *
 * Stored locally on-device in [PlannerStorage.WELCOME_PREFS] (never cloud-synced) so clearing a
 * meal plan never replays onboarding, and existing upgraded users skip Stages 1 & 2 automatically.
 */
data class OnboardingState(
    val introPending: Boolean = false,
    val spotlightStep: SpotlightStep? = null,
    val seenHints: Set<FeatureHint> = emptySet(),
) {
    fun shouldShowHint(hint: FeatureHint): Boolean = hint !in seenHints

    /** Triggered once right after a new user completes Welcome (either Sign-in/Setup or Guest). */
    fun startForNewUser(): OnboardingState = OnboardingState(
        introPending = true,
        spotlightStep = null,
        seenHints = emptySet(),
    )

    /** Leaves Stage 1; either enters Stage 2 at Step 1 or skips directly to normal app use. */
    fun finishIntro(startSpotlight: Boolean): OnboardingState = copy(
        introPending = false,
        spotlightStep = if (startSpotlight) SpotlightStep.ASK_MEAL else null,
    )

    fun nextSpotlight(): OnboardingState = copy(
        spotlightStep = spotlightStep?.next(),
    )

    fun previousSpotlight(): OnboardingState = copy(
        spotlightStep = spotlightStep?.previous() ?: spotlightStep,
    )

    fun skipSpotlight(): OnboardingState = copy(
        spotlightStep = null,
    )

    /**
     * Called when the user taps the real highlighted control during Stage 2.
     * Advances immediately to the next step so returning to Home resumes seamlessly
     * (and finishes Stage 2 when tapping a bottom navigation tab on the final step).
     */
    fun onSpotlightTargetTapped(step: SpotlightStep): OnboardingState =
        if (spotlightStep == step) copy(spotlightStep = step.next()) else this

    fun dismissHint(hint: FeatureHint): OnboardingState =
        if (hint in seenHints) this else copy(seenHints = seenHints + hint)

    /** Stage 4 ("Hướng dẫn sử dụng" in Profile): replays Stage 2 and re-enables all 5 Stage 3 hints. */
    fun replayTutorial(): OnboardingState = copy(
        introPending = false,
        spotlightStep = SpotlightStep.ASK_MEAL,
        seenHints = emptySet(),
    )
}
