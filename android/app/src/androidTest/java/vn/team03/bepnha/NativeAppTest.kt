package vn.team03.bepnha

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.graphics.Bitmap
import java.io.File
import java.time.LocalTime
import androidx.activity.BackEventCompat
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeAppTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    /** Shopping and cooking are sub-tabs of "Hôm nay": open that page first when another tab is showing. */
    private fun openTodayTab(tag: String) {
        if (compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty()) compose.onNodeWithTag("tab-today").performClick()
        compose.onNodeWithTag(tag).performClick()
    }
    private val reset = object : ExternalResource() {
        override fun before() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            context.getSharedPreferences("bep_nha_planner_v2", 0).edit().clear().commit()
            context.getSharedPreferences(PlannerStorage.WELCOME_PREFS, 0).edit().putBoolean("seen", true).commit()
            ReminderStore.synchronize(context, "[]")
        }
    }
    @get:Rule val chain: TestRule = RuleChain.outerRule(reset).around(compose)

    @Test fun screenUsesActualComposeViews() {
        compose.onNodeWithTag("native-root").assertExists()
        compose.onNodeWithTag("home-greeting").assertIsDisplayed()
        compose.activityRule.scenario.onActivity { activity ->
            val views = mutableListOf<View>()
            fun collect(view: View) {
                views += view
                if (view is ViewGroup) for (i in 0 until view.childCount) collect(view.getChildAt(i))
            }
            collect(activity.window.decorView)
            assertTrue(views.any { it.javaClass.name == "androidx.compose.ui.platform.AndroidComposeView" })
            assertFalse(views.any { it.javaClass.name.contains("WebView") })
        }
        capture("native-home.png")
    }

    @Test fun todaySearchFindsAccentFreeNamesAndOpensTheRecipe() {
        compose.onNodeWithTag("today-search").performTextInput("dau hu sot ca chua")
        compose.onNodeWithTag("today-list").performScrollToNode(hasTestTag("open-tofu"))
        compose.onNodeWithTag("open-tofu").performClick()
        compose.onNodeWithText("Cách nấu từng bước").performScrollTo().assertIsDisplayed()
    }

    @Test fun todayCategoryAndEmptySearchCanReturnToHome() {
        onToday("today-category-SOUP").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithTag("today-search").performTextInput("zzzzkhongcomon")
        compose.onNodeWithText("0 công thức").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Về trang chủ").performClick()
        onToday("fridge-promo").assertIsDisplayed()
        onToday("discover-pork").performClick()
        compose.onNodeWithText("Cách nấu từng bước").performScrollTo().assertIsDisplayed()
    }

    @Test fun changingTheMainDishUpdatesThePlanTimeline() {
        compose.onNodeWithTag("tab-plan").performClick()
        compose.onNodeWithTag("plan-timeline").performScrollToNode(hasTestTag("timeline-menu-dinner"))
        compose.onNodeWithTag("timeline-menu-dinner").performClick()
        compose.onNodeWithText("Đổi thịt kho trứng").performClick()
        compose.onNodeWithTag("swap-list").performScrollToNode(hasTestTag("choose-tofu"))
        compose.onNodeWithTag("choose-tofu").performClick()
        compose.onNodeWithTag("plan-timeline").performScrollToNode(hasTestTag("timeline-dinner"))
        compose.onNode(hasTestTag("timeline-dish-tofu") and hasAnyAncestor(hasTestTag("timeline-dinner"))).assertIsDisplayed()
        compose.onNode(hasTestTag("timeline-dish-pork") and hasAnyAncestor(hasTestTag("timeline-dinner"))).assertDoesNotExist()
        capture("native-demo-swapped.png")
    }

    @Test fun everyBundledRecipeHasAnIllustration() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val missing = RecipeRepository(context).engine.recipes.keys.filterNot(::hasRecipePhoto)
        assertTrue("Missing recipe photos: $missing", missing.isEmpty())
    }

    @Test fun cookTabResetsToTodaySwitchesMealsAndSupportsLateCooking() {
        val vm = ViewModelProvider(compose.activity)[PlannerViewModel::class.java]
        val lateEveningMillis = PlannerEngine.today().atTime(19, 18).atZone(PlannerEngine.zone).toInstant().toEpochMilli()
        compose.runOnIdle {
            vm.clockMillis = { lateEveningMillis }
            vm.visibleTick()
            vm.selectDate(PlannerEngine.today().plusDays(3))
            vm.selectMeal(Meal.LUNCH)
        }
        openTodayTab("tab-cook")
        compose.runOnIdle {
            assertEquals(PlannerEngine.today(), vm.state.date)
            assertEquals(Meal.DINNER, vm.state.meal)
        }
        compose.onNodeWithTag("cook-date-label").assertTextContains("Hôm nay", substring = true)
        compose.onNodeWithTag("cook-meal-dinner").assertIsSelected()
        compose.onNodeWithTag("cook-meal-breakfast").performClick()
        compose.runOnIdle {
            assertEquals(PlannerEngine.today(), vm.state.date)
            assertEquals(Meal.BREAKFAST, vm.state.meal)
        }
        compose.onNodeWithTag("cook-meal-lunch").performClick()
        compose.runOnIdle { assertEquals(Meal.LUNCH, vm.state.meal) }
        compose.onNodeWithTag("cook-meal-dinner").performClick()
        compose.runOnIdle { assertEquals(Meal.DINNER, vm.state.meal) }
        compose.onNodeWithTag("cook-serve-time").assertTextContains("18:30", substring = true)

        compose.onNodeWithTag("cook-late-banner").assertIsDisplayed()
        compose.onNodeWithTag("cook-start-now").performClick()
        compose.onNodeWithTag("cook-override-banner").assertIsDisplayed()
        compose.onNodeWithTag("cook-reset-time").performClick()
        compose.onNodeWithTag("cook-override-banner").assertDoesNotExist()
        compose.onNodeWithTag("cook-serve-time").assertTextContains("18:30", substring = true)

        // Switching meals while viewing a future date on Cook keeps that date until "Về hôm nay" is tapped.
        val futureDate = PlannerEngine.today().plusDays(2)
        compose.runOnIdle { vm.selectDate(futureDate) }
        compose.onNodeWithTag("cook-reset-today").assertIsDisplayed()
        compose.onNodeWithTag("cook-meal-lunch").performClick()
        compose.runOnIdle {
            assertEquals(futureDate, vm.state.date)
            assertEquals(Meal.LUNCH, vm.state.meal)
        }
        compose.onNodeWithTag("cook-reset-today").performClick()
        compose.runOnIdle {
            assertEquals(PlannerEngine.today(), vm.state.date)
            assertEquals(Meal.DINNER, vm.state.meal)
        }
        capture("native-demo-cook-meals.png")
    }

    @Test fun opensTextRecipeAndShoppingAsNativeScreens() {
        onToday("discover-pork").performClick()
        compose.onNodeWithText("Cách nấu từng bước").performScrollTo().assertIsDisplayed()
        capture("native-recipe.png")
        compose.onNodeWithContentDescription("Đóng").performClick()
        openTodayTab("tab-shopping")
        compose.onNodeWithTag("shopping-list").assertExists()
        compose.onNodeWithText("Tiến độ đi chợ").assertIsDisplayed()
        capture("native-shopping.png")
    }

    @Test fun sixPersonProfileUpdatesShoppingAndOpensCookingTimeline() {
        val vm = ViewModelProvider(compose.activity)[PlannerViewModel::class.java]
        compose.runOnIdle { vm.clockTime = { LocalTime.of(19, 18) } }
        compose.onNodeWithTag("more-menu").performClick()
        compose.onNodeWithContentDescription("Thông tin gia đình").performClick()
        compose.onNodeWithText("+").performClick().performClick()
        compose.onNodeWithText("Lưu thông tin gia đình").performScrollTo().performClick()
        compose.onNodeWithTag("family-people").assertTextEquals("6 người")
        openTodayTab("tab-shopping")
        compose.onNodeWithTag("shopping-list").performScrollToNode(hasTestTag("ingredient-Thịt ba chỉ"))
        compose.onNodeWithTag("ingredient-Thịt ba chỉ").assertTextContains("600 g")
        openTodayTab("tab-cook")
        compose.onNodeWithText("Dọn cơm lúc 18:30").assertIsDisplayed()
        capture("native-cook.png")
    }

    @Test fun switchingTabsRestoresTheHomeScrollPosition() {
        val vm = ViewModelProvider(compose.activity)[PlannerViewModel::class.java]
        val bottomId = compose.runOnIdle { vm.engine.recipes.values.take(6).last().id }
        onToday("discover-$bottomId").assertIsDisplayed()
        openTodayTab("tab-shopping")
        compose.onNodeWithTag("shopping-list").assertExists()
        compose.onNodeWithTag("hub-tab-today").performClick()
        compose.onNodeWithTag("discover-$bottomId").assertIsDisplayed()
    }

    @Test fun todayHoldsShoppingAndCookingAsSubTabs() {
        // The bottom bar keeps only "Hôm nay" and "Thực đơn" around the assistant button.
        compose.onNodeWithTag("tab-today").assertIsSelected()
        compose.onNodeWithTag("tab-plan").assertExists()
        compose.onNodeWithTag("hub-tab-today").assertIsSelected()
        compose.onNodeWithTag("tab-shopping").performClick()
        compose.onNodeWithTag("shopping-list").assertExists()
        compose.onNodeWithTag("tab-shopping").assertIsSelected()
        compose.onNodeWithTag("tab-today").assertIsSelected()
        compose.onNodeWithTag("tab-cook").performClick()
        compose.onNodeWithTag("cook-list").assertExists()
        // Back from a sub-tab returns to "Khám phá" instead of leaving the app.
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        onToday("fridge-promo").assertIsDisplayed()
        compose.onNodeWithTag("hub-tab-today").assertIsSelected()
        compose.runOnIdle { assertEquals(Screen.TODAY, ViewModelProvider(compose.activity)[PlannerViewModel::class.java].screen) }
    }

    @Test fun rapidTabChangesRetargetAndRestoreHomeScroll() {
        val vm = ViewModelProvider(compose.activity)[PlannerViewModel::class.java]
        val timerId = compose.runOnIdle {
            vm.startTimer(5, "Nấu cơm")
            vm.state.timers.single().id
        }
        onToday("fridge-promo").assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        try {
            for (tab in listOf("shopping", "cook", "plan", "today")) {
                compose.onNodeWithTag("tab-$tab").performClick()
                compose.mainClock.advanceTimeBy(48)
            }
            compose.mainClock.advanceTimeBy(500)
            compose.onNodeWithTag("tab-today").assertIsSelected()
            compose.onNodeWithTag("shopping-list").assertDoesNotExist()
            compose.onNodeWithTag("fridge-promo").assertIsDisplayed()
            compose.runOnIdle { assertEquals(timerId, vm.state.timers.single().id) }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun predictiveBackCancellationKeepsChatAndCommitRestoresRecipe() {
        val vm = ViewModelProvider(compose.activity)[PlannerViewModel::class.java]
        compose.runOnIdle {
            vm.openRecipe("pork")
            vm.openAssistant()
            vm.assistantQuestion = "Giữ bản nháp"
        }
        val chat = compose.onNodeWithTag("assistant-screen").assertIsDisplayed()
        val startingLeft = chat.getUnclippedBoundsInRoot().left

        fun startBack() {
            compose.runOnIdle {
                val dispatcher = compose.activity.onBackPressedDispatcher
                dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 200f, 0f, BackEventCompat.EDGE_LEFT))
                dispatcher.dispatchOnBackProgressed(BackEventCompat(150f, 200f, 0.6f, BackEventCompat.EDGE_LEFT))
            }
            chat.assertIsDisplayed()
            assertTrue(chat.getUnclippedBoundsInRoot().left > startingLeft)
        }

        startBack()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.dispatchOnBackCancelled() }
        compose.onNodeWithTag("assistant-input").assertTextContains("Giữ bản nháp")
        assertEquals(startingLeft, chat.getUnclippedBoundsInRoot().left)
        compose.runOnIdle { assertNull(vm.sheet) }

        startBack()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Công thức").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(PlannerSheet.RecipeDetail("pork"), vm.sheet)
            assertEquals("Giữ bản nháp", vm.assistantQuestion)
        }
    }

    @Test fun notificationSupersedesClosingSwapSheet() {
        val vm = ViewModelProvider(compose.activity)[PlannerViewModel::class.java]
        compose.runOnIdle { vm.openSwap(0) }
        compose.onNodeWithTag("swap-list").assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithContentDescription("Đóng").performClick()
            compose.mainClock.advanceTimeBy(48)
            compose.runOnIdle {
                vm.openNotification(Intent()
                    .putExtra("date", PlannerEngine.today().toString())
                    .putExtra("meal", Meal.BREAKFAST.value))
            }
            compose.mainClock.autoAdvance = true
            compose.waitUntil(5_000) {
                compose.onAllNodesWithTag("cook-list").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("swap-list").assertDoesNotExist()
            compose.runOnIdle {
                assertEquals(Meal.BREAKFAST, vm.state.meal)
                assertNull(vm.sheet)
                vm.openReminders()
            }
            compose.onNodeWithTag("meal-time").assertIsDisplayed()
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun ingredientRowIsOneAccessibleCheckboxAndKeepsItsState() {
        val vm = ViewModelProvider(compose.activity)[PlannerViewModel::class.java]
        compose.runOnIdle { vm.clockTime = { LocalTime.of(19, 18) } }
        openTodayTab("tab-shopping")
        compose.onNodeWithTag("shopping-list").performScrollToNode(hasTestTag("ingredient-Thịt ba chỉ"))
        compose.onNodeWithTag("ingredient-Thịt ba chỉ").assertIsOff().performClick().assertIsOn()
        openTodayTab("tab-cook")
        openTodayTab("tab-shopping")
        compose.onNodeWithTag("ingredient-Thịt ba chỉ").performScrollTo().assertIsOn().performClick().assertIsOff()
    }

    @Test fun rapidAskPanelSwitchesKeepFridgeScrollAndExposeOnlyTheSelectedPanel() {
        val vm = ViewModelProvider(compose.activity)[PlannerViewModel::class.java]
        compose.onNodeWithTag("more-menu").performClick()
        compose.onNodeWithTag("tab-ask").performClick()
        compose.onNodeWithTag("fridge-Trứng").performClick()
        compose.waitUntil(5_000) { compose.runOnIdle { vm.fridgeTrays.isNotEmpty() } }
        compose.onNodeWithTag("fridge-list").performScrollToNode(hasTestTag("tray-0"))
        compose.onNodeWithTag("tray-0").assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        try {
            for (panel in listOf("ask-timer", "ask-fridge", "ask-timer", "ask-fridge")) {
                compose.onNodeWithTag(panel).performClick()
                compose.mainClock.advanceTimeBy(48)
            }
            compose.mainClock.advanceTimeBy(250)
            compose.onNodeWithTag("ask-fridge").assertIsSelected()
            compose.onNodeWithTag("timer-list").assertDoesNotExist()
            compose.onNodeWithTag("tray-0").assertIsDisplayed()
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun fridgeSuggestsAMealAndChatChangesTomorrowsDinner() {
        val vm = ViewModelProvider(compose.activity)[PlannerViewModel::class.java]
        compose.onNodeWithTag("more-menu").performClick()
        compose.onNodeWithTag("tab-ask").performClick()
        compose.onNodeWithTag("fridge-Trứng").performClick()
        compose.waitUntil(5_000) { compose.runOnIdle { vm.fridgeTrays.isNotEmpty() } }
        compose.onNodeWithTag("fridge-list").performScrollToNode(hasTestTag("tray-0"))
        compose.onNodeWithTag("tray-0").assertIsDisplayed()
        capture("native-fridge.png")
        compose.onNodeWithTag("ask-chat").performClick()
        compose.onNodeWithTag("assistant-input").performTextInput("Bua toi ngay mai toi muon an dau hu sot ca chua")
        compose.onNodeWithTag("assistant-send").performClick()
        compose.waitUntil(15_000) {
            compose.onAllNodes(hasTestTag("assistant-confirm")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("assistant-confirm").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Quay lại").performClick()
        compose.onNodeWithTag("tab-plan").performClick()
        compose.onNodeWithTag("date-${PlannerEngine.today().plusDays(1)}").performClick()
        compose.onNodeWithTag("plan-timeline").performScrollToNode(hasTestTag("timeline-dinner"))
        compose.onNode(hasTestTag("timeline-dish-tofu") and hasAnyAncestor(hasTestTag("timeline-dinner"))).assertIsDisplayed()
    }

    @Test fun shoppingCanCoverLunchAndDinnerTogether() {
        openTodayTab("tab-shopping")
        val list = compose.onNodeWithTag("shopping-list")
        list.performScrollToNode(hasTestTag("ingredient-Gạo"))
        compose.onNodeWithTag("ingredient-Gạo").assertTextContains("360 g", substring = true)
        list.performScrollToNode(hasTestTag("shop-lunch"))
        compose.onNodeWithTag("shop-lunch").performClick()
        list.performScrollToNode(hasTestTag("ingredient-Gạo"))
        compose.onNodeWithTag("ingredient-Gạo").assertTextContains("720 g", substring = true)
    }

    @Test fun allRecipesAndCategoryBrowseShowTopBarBackAndReturnToToday() {
        compose.onNodeWithTag("today-filters").performClick()
        compose.onNodeWithText("Tất cả công thức").performClick()
        compose.onNodeWithContentDescription("Quay lại").assertIsDisplayed()
        compose.onNodeWithTag("home-greeting").assertDoesNotExist()
        compose.onNodeWithContentDescription("Quay lại").performClick()
        compose.onNodeWithTag("home-greeting").assertIsDisplayed()

        onToday("today-category-SOUP").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Quay lại").assertIsDisplayed()
        compose.onNodeWithTag("today-category-all").performClick()
        compose.onNodeWithContentDescription("Quay lại").assertIsDisplayed()
        compose.onNodeWithText("Tất cả công thức").assertIsDisplayed()

        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag("home-greeting").assertIsDisplayed()
    }

    @Test fun askScreenHasBackButtonAndMultiStepStackPopsInOrder() {
        val vm = ViewModelProvider(compose.activity)[PlannerViewModel::class.java]
        openTodayTab("tab-shopping")
        compose.onNodeWithTag("more-menu").performClick()
        compose.onNodeWithContentDescription("Thông tin gia đình").performClick()
        compose.onNodeWithTag("family-list").performScrollToNode(hasText("Xem món đã lưu"))
        compose.onNodeWithText("Xem món đã lưu").performClick()
        compose.runOnIdle { assertEquals(Screen.FAVORITES, vm.screen) }

        compose.onNodeWithContentDescription("Quay lại").performClick()
        compose.runOnIdle { assertEquals(Screen.FAMILY, vm.screen) }
        compose.onNodeWithContentDescription("Quay lại").performClick()
        compose.runOnIdle { assertEquals(Screen.SHOPPING, vm.screen) }
        compose.onNodeWithTag("shopping-list").assertIsDisplayed()

        openTodayTab("tab-cook")
        compose.onNodeWithTag("more-menu").performClick()
        compose.onNodeWithTag("tab-ask").performClick()
        compose.runOnIdle { assertEquals(Screen.ASK, vm.screen) }
        compose.onNodeWithContentDescription("Quay lại").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(Screen.COOK, vm.screen) }
        compose.onNodeWithTag("cook-list").assertIsDisplayed()
    }

    @Test fun addShoppingItemSheetHasCloseButtonAndWeekOverviewOpensDayPlan() {
        openTodayTab("tab-shopping")
        compose.onNodeWithTag("shopping-add").performClick()
        compose.onNodeWithTag("shopping-add-sheet").assertIsDisplayed()
        compose.onNodeWithContentDescription("Đóng").assertIsDisplayed().performClick()
        compose.onNodeWithTag("shopping-add-sheet").assertDoesNotExist()

        compose.onNodeWithTag("tab-plan").performClick()
        compose.onNodeWithTag("plan-week").performClick()
        compose.onNodeWithTag("plan-week").assertIsSelected()
        compose.onNodeWithTag("week-list").assertIsDisplayed()
        compose.onAllNodesWithText("Xem và đổi món")[0].performClick()
        compose.onNodeWithTag("plan-day").assertIsSelected()
        compose.onNodeWithTag("plan-timeline").assertIsDisplayed()
    }

    /** The Today list is lazy: cards below the week strip and fridge card are composed only once scrolled to. */
    private fun onToday(tag: String): SemanticsNodeInteraction {
        compose.onNodeWithTag("today-list").performScrollToNode(hasTestTag(tag))
        return compose.onNodeWithTag(tag)
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val directory = File(instrumentation.targetContext.getExternalFilesDir(null), "native-previews").apply { mkdirs() }
        val image = instrumentation.uiAutomation.takeScreenshot()
        checkNotNull(image) { "Android could not capture the rendered screen" }
        File(directory, name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }
}
