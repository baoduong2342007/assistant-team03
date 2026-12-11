package vn.team03.bepnha

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlannerNavigationTest {
    @Test fun detailChainPopsInReverseOrderBackToOrigin() {
        val state = NavigationState()
            .selectTab(Screen.SHOPPING)
            .navigate(Screen.FAMILY)
            .navigate(Screen.FAVORITES)

        assertEquals(Screen.FAVORITES, state.current)
        assertEquals(listOf(Screen.TODAY, Screen.SHOPPING, Screen.FAMILY), state.history)
        assertFalse(state.returning)

        val backToFamily = state.pop()!!
        assertEquals(Screen.FAMILY, backToFamily.current)
        assertEquals(listOf(Screen.TODAY, Screen.SHOPPING), backToFamily.history)
        assertTrue(backToFamily.returning)

        val backToShopping = backToFamily.pop()!!
        assertEquals(Screen.SHOPPING, backToShopping.current)
        assertEquals(listOf(Screen.TODAY), backToShopping.history)
        assertTrue(backToShopping.returning)

        val backToToday = backToShopping.pop()!!
        assertEquals(Screen.TODAY, backToToday.current)
        assertTrue(backToToday.history.isEmpty())
        assertTrue(backToToday.returning)

        assertNull(backToToday.pop())
    }

    @Test fun navigatingToScreenAlreadyInStackUnwindsWithoutCycles() {
        val state = NavigationState()
            .navigate(Screen.FAMILY)
            .navigate(Screen.FAVORITES)
            .navigate(Screen.FAMILY)

        assertEquals(Screen.FAMILY, state.current)
        assertEquals(listOf(Screen.TODAY), state.history)
        assertTrue(state.returning)
    }

    @Test fun selectTabResetsDetailStackCleanly() {
        val state = NavigationState()
            .selectTab(Screen.PROFILE)
            .navigate(Screen.DIET)
            .selectTab(Screen.PLAN)

        assertEquals(Screen.PLAN, state.current)
        assertEquals(listOf(Screen.TODAY), state.history)
        assertFalse(state.returning)

        val home = state.selectTab(Screen.TODAY)
        assertEquals(Screen.TODAY, home.current)
        assertTrue(home.history.isEmpty())
        assertTrue(home.returning)
    }

    @Test fun openFromNotificationSetsCleanRootStack() {
        val cook = NavigationState()
            .navigate(Screen.FAMILY)
            .openFromNotification(Screen.COOK)

        assertEquals(Screen.COOK, cook.current)
        assertEquals(Screen.TODAY, cook.backTarget())

        val today = cook.openFromNotification(Screen.TODAY)
        assertEquals(Screen.TODAY, today.current)
        assertNull(today.backTarget())
    }

    @Test fun navigateToSameScreenIsIdempotent() {
        val start = NavigationState().selectTab(Screen.SHOPPING)
        val same = start.navigate(Screen.SHOPPING)
        assertEquals(Screen.SHOPPING, same.current)
        assertEquals(listOf(Screen.TODAY), same.history)
    }
}
