package vn.team03.bepnha

/**
 * The 4 sequential spotlight steps on the Home screen.
 */
enum class SpotlightStep(val index: Int) {
    SEARCH(0),
    ASK_MEAL(1),
    COOK_ALONG(2),
    BOTTOM_NAV(3);

    fun next(): SpotlightStep? = entries.firstOrNull { it.index == index + 1 }
    fun previous(): SpotlightStep? = entries.firstOrNull { it.index == index - 1 }

    companion object {
        fun fromIndex(index: Int): SpotlightStep? = entries.firstOrNull { it.index == index }
        fun fromName(name: String?): SpotlightStep? = entries.firstOrNull { it.name == name }
    }
}

/**
 * The 5 single-time contextual tooltips anchored to real controls inside sub-screens.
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
 * Pure immutable state machine for the Hybrid Onboarding flow (Home Spotlight, contextual feature
 * tooltips, and Profile replay).
 *
 * Stored locally on-device in [PlannerStorage.WELCOME_PREFS] (never cloud-synced) so clearing a
 * meal plan never replays onboarding, and existing upgraded users skip the Home Spotlight automatically.
 */
data class OnboardingState(
    val spotlightStep: SpotlightStep? = null,
    val seenHints: Set<FeatureHint> = emptySet(),
) {
    fun shouldShowHint(hint: FeatureHint): Boolean = hint !in seenHints

    /** Triggered once right after a new user completes Welcome (either Sign-in/Setup or Guest). */
    fun startForNewUser(): OnboardingState = OnboardingState(
        spotlightStep = SpotlightStep.SEARCH,
        seenHints = emptySet(),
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
     * Called when the user taps the real highlighted control during the Home Spotlight.
     * Advances immediately to the next step so returning to Home resumes seamlessly
     * (and finishes Spotlight when tapping a bottom navigation tab on the final step).
     */
    fun onSpotlightTargetTapped(step: SpotlightStep): OnboardingState =
        if (spotlightStep == step) copy(spotlightStep = step.next()) else this

    fun dismissHint(hint: FeatureHint): OnboardingState =
        if (hint in seenHints) this else copy(seenHints = seenHints + hint)

    /** "Hướng dẫn sử dụng" in Profile: replays the 4-step Home Spotlight and re-enables all 5 hints. */
    fun replayTutorial(): OnboardingState = copy(
        spotlightStep = SpotlightStep.SEARCH,
        seenHints = emptySet(),
    )
}
