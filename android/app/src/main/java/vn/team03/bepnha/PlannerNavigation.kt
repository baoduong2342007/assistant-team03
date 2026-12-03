package vn.team03.bepnha

/**
 * Pure navigation state holding the active [Screen] and the back stack of previously visited screens.
 *
 * Top-level dock tabs ([Screen.isTopLevel]) use [selectTab] so switching tabs resets any detail stack
 * and keeps [Screen.TODAY] as the single root before exiting the app.
 */
data class NavigationState(
    val current: Screen = Screen.TODAY,
    val history: List<Screen> = emptyList(),
    val returning: Boolean = false,
) {
    fun selectTab(next: Screen): NavigationState = when {
        next == current && history.isEmpty() -> if (returning) copy(returning = false) else this
        next == Screen.TODAY -> NavigationState(Screen.TODAY, emptyList(), returning = current != Screen.TODAY)
        else -> NavigationState(next, listOf(Screen.TODAY), returning = false)
    }

    fun navigate(next: Screen): NavigationState {
        if (next == current) return if (returning) copy(returning = false) else this
        if (next == Screen.TODAY) return NavigationState(Screen.TODAY, emptyList(), returning = true)
        val existingIndex = history.indexOf(next)
        return if (existingIndex >= 0) {
            NavigationState(next, history.take(existingIndex), returning = true)
        } else {
            NavigationState(next, history + current, returning = false)
        }
    }

    fun openFromNotification(target: Screen): NavigationState =
        if (target == Screen.TODAY) NavigationState(Screen.TODAY, emptyList(), returning = false)
        else NavigationState(target, listOf(Screen.TODAY), returning = false)

    fun backTarget(): Screen? = history.lastOrNull() ?: Screen.TODAY.takeIf { current != Screen.TODAY }

    fun pop(): NavigationState? {
        val target = backTarget() ?: return null
        val nextHistory = if (history.isNotEmpty()) history.dropLast(1) else emptyList()
        return NavigationState(target, nextHistory, returning = true)
    }
}
