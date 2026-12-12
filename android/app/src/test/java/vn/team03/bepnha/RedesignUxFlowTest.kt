package vn.team03.bepnha

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class RedesignUxFlowTest {
    private val engine = AssistantTestCatalog.engine
    private val day = AssistantTestCatalog.day
    private val mainId = engine.recipes.values.first { it.kind == RecipeKind.MAIN }.id
    private val soupId = engine.recipes.values.first { it.kind == RecipeKind.SOUP }.id
    private val vegId = engine.recipes.values.first { it.kind == RecipeKind.VEG }.id

    @Test fun freshPayloadStartsCompletelyEmptyAndPreservesSimpleMode() {
        val fresh = plannerStateFrom(JSONObject("{}"), engine, day)
        assertTrue("Fresh install must start with empty weekly plan", fresh.plans.isEmpty())
        assertEquals(day, fresh.date)
        assertFalse(fresh.simpleMode)

        val saved = plannerStateFrom(plannerStateJson(fresh.copy(simpleMode = true)), engine, day)
        assertTrue(saved.simpleMode)
        assertTrue(saved.plans.isEmpty())
    }

    @Test fun flexibleOneToThreeDishMealsWorkAcrossTimelineIngredientsAndRemoval() {
        val empty = PlannerState(date = day, meal = Meal.DINNER)
        assertTrue(engine.menu(empty, day, Meal.DINNER).isEmpty())
        assertTrue(engine.timeline(empty, day, Meal.DINNER).isEmpty())

        // Add 1 dish (soup only)
        val oneDish = engine.addOrReplaceDish(empty, day, Meal.DINNER, soupId)
        assertEquals(listOf(soupId), oneDish.plans[PlannerEngine.key(day, Meal.DINNER)])
        assertEquals(1, engine.menu(oneDish, day, Meal.DINNER).size)
        assertTrue(engine.minutes(engine.menu(oneDish, day, Meal.DINNER)) > 15)
        val oneTasks = engine.timeline(oneDish, day, Meal.DINNER)
        assertEquals(listOf("prep", "soup", "serve"), oneTasks.map { it.key })

        // Add 2nd dish (main) -> canonical order MAIN then SOUP
        val twoDishes = engine.addOrReplaceDish(oneDish, day, Meal.DINNER, mainId)
        assertEquals(listOf(mainId, soupId), twoDishes.plans[PlannerEngine.key(day, Meal.DINNER)])
        val twoTasks = engine.timeline(twoDishes, day, Meal.DINNER)
        assertTrue(twoTasks.map { it.key }.containsAll(listOf("prep", "main", "soup", "serve")))

        // Add 3rd dish (veg) -> canonical MAIN, SOUP, VEG
        val threeDishes = engine.addOrReplaceDish(twoDishes, day, Meal.DINNER, vegId)
        assertEquals(listOf(mainId, soupId, vegId), threeDishes.plans[PlannerEngine.key(day, Meal.DINNER)])

        // Remove dishes down to empty
        val backToTwo = engine.removeDish(threeDishes, day, Meal.DINNER, vegId)
        assertEquals(listOf(mainId, soupId), backToTwo.plans[PlannerEngine.key(day, Meal.DINNER)])

        val cleared = engine.clearMeal(backToTwo, day, Meal.DINNER)
        assertTrue(engine.menu(cleared, day, Meal.DINNER).isEmpty())
        assertFalse(PlannerEngine.key(day, Meal.DINNER) in cleared.plans)
    }

    @Test fun aiCommandsCanPlanAndSwapIntoEmptyOrPartialMeals() {
        val commands = AssistantCommands(engine)
        val empty = PlannerState(date = day, meal = Meal.DINNER)
        val actions = commands.swapsTo(emptyList(), listOf(mainId, soupId, vegId), day, Meal.DINNER)
        assertEquals(3, actions.size)

        val proposal = commands.proposal(empty, actions, day, System.currentTimeMillis())
        assertEquals(3, proposal.actions.size)
        assertTrue(commands.swapLine(empty, actions[0]).contains("Thêm"))

        var next = empty
        proposal.actions.forEach { next = commands.apply(next, it, day, System.currentTimeMillis()) }
        assertEquals(listOf(mainId, soupId, vegId), next.plans[PlannerEngine.key(day, Meal.DINNER)])
    }

    @Test fun reconcileWeekHandlesPartialTwoDishMealWithoutCrashing() {
        val partial = engine.addOrReplaceDish(
            engine.addOrReplaceDish(PlannerState(date = day), day, Meal.DINNER, mainId),
            day, Meal.DINNER, soupId,
        )
        val result = MealPlanner(engine).reconcileWeek(partial, listOf(day), DietProfile(tags = setOf("low_salt")))
        assertNotNull(result.state)
    }

    @Test fun lateNightGreetingAvoidsEveningBreakfastMismatchAndPromptParserFiltersNoise() {
        assertEquals("Khuya rồi, Lan", PlannerEngine.homeGreeting(LocalTime.of(1, 38), "Lan"))
        assertEquals("Chào buổi sáng, Lan", PlannerEngine.homeGreeting(LocalTime.of(7, 0), "Lan"))
        assertEquals("Chào buổi chiều, Lan", PlannerEngine.homeGreeting(LocalTime.of(15, 30), "Lan"))
        assertEquals("Chào buổi tối, Lan", PlannerEngine.homeGreeting(LocalTime.of(19, 30), "Lan"))

        val local = HomePromptProvider.localPrompts(LocalTime.of(1, 38), "Lan", 4, Meal.BREAKFAST, hasNextPlan = false)
        assertTrue(local.size >= 4)
        assertTrue(local.first().startsWith("Khuya rồi"))
        assertTrue("Every local search prompt must fit cleanly (<= 28 chars)", local.all { it.length <= 28 })

        val parsed = HomePromptProvider.parseModelHints(
            "1. Tối nay ăn gì, Lan?\n- \"Gợi ý mâm cơm 4 người?\"\n• Tủ lạnh còn trứng, đậu hũ?\nCâu này quá dài vượt quá ba mươi ký tự để vừa thanh tìm kiếm\n{}\nngắn",
        )
        assertEquals(
            listOf("Tối nay ăn gì, Lan?", "Gợi ý mâm cơm 4 người?", "Tủ lạnh còn trứng, đậu hũ?"),
            parsed,
        )
    }

    @Test fun bottomBarScrollStateHidesOnDownScrollAndShowsOnUpScroll() {
        val scroll = BottomBarScrollState(hideThresholdPx = 20f, showThresholdPx = 10f)
        assertTrue(scroll.visible)

        // Small jitter should not hide
        scroll.connection.onPreScroll(Offset(0f, -10f), NestedScrollSource.UserInput)
        assertTrue(scroll.visible)

        // Scrolling down past threshold hides
        scroll.connection.onPreScroll(Offset(0f, -15f), NestedScrollSource.UserInput)
        assertFalse(scroll.visible)

        // Scrolling up past show threshold restores
        scroll.connection.onPreScroll(Offset(0f, 12f), NestedScrollSource.UserInput)
        assertTrue(scroll.visible)
    }

    @Test fun offlineAnswerCanAddDishToEmptyMealAndDoesNotTreatScheduleAsEdit() {
        val empty = PlannerState(date = day, meal = Meal.DINNER)
        val soupName = engine.recipes.getValue(soupId).name
        val addReply = engine.answer("Thêm món $soupName vào bữa tối nay", empty, day)
        assertTrue("Expected changes to add dish to empty meal", addReply.changes.isNotEmpty())
        assertTrue(addReply.text.startsWith("Thêm"))

        val scheduleReply = engine.answer("Xem lịch nấu ngày mai", empty, day)
        assertTrue("Schedule query on empty meal should not propose menu edit", scheduleReply.changes.isEmpty())
        assertTrue(scheduleReply.text.contains("chưa có món", ignoreCase = true))
    }

    @Test fun reviseMenuPreservesOtherMealsAndHandlesEmptyMealSafely() {
        val commands = AssistantCommands(engine)
        val empty = PlannerState(date = day, meal = Meal.DINNER)
        val secondMainId = engine.recipes.values.first { it.kind == RecipeKind.MAIN && it.id != mainId }.id
        val lunchAction = AssistantAction(AssistantActionType.swap_recipe, day, Meal.LUNCH, recipeId = mainId, index = 0)
        val dinnerAction = AssistantAction(AssistantActionType.swap_recipe, day, Meal.DINNER, recipeId = mainId, index = 0)
        val proposal = commands.proposal(empty, listOf(lunchAction, dinnerAction), day, System.currentTimeMillis())

        val revised = commands.reviseMenu(
            proposal,
            listOf(AssistantAction(AssistantActionType.swap_recipe, day, Meal.LUNCH, recipeId = secondMainId, index = 0)),
        )
        assertTrue(revised.any { it.meal == Meal.DINNER && it.recipeId == mainId })
        assertTrue(revised.any { it.meal == Meal.LUNCH && it.recipeId == secondMainId })
        assertFalse(revised.any { it.meal == Meal.LUNCH && it.recipeId == mainId })

        val emptyProposal = AssistantProposal(empty, emptyList(), emptyList(), false)
        assertEquals(listOf(dinnerAction), commands.reviseMenu(emptyProposal, listOf(dinnerAction)))

        // Revising the second meal in a multi-meal proposal keeps earlier meals and preserves follow-up action order
        val startCook = AssistantAction(AssistantActionType.start_cook_along, day, Meal.DINNER)
        val multiProposal = AssistantProposal(empty, listOf(lunchAction, dinnerAction, startCook), emptyList(), false)
        val dinnerSoup = AssistantAction(AssistantActionType.swap_recipe, day, Meal.DINNER, recipeId = soupId, index = 1)
        val revisedSecond = commands.reviseMenu(multiProposal, listOf(dinnerSoup))
        assertEquals(listOf(lunchAction, dinnerAction, dinnerSoup, startCook), revisedSecond)
    }

    @Test fun setPlanPreservesTickedExtraShoppingItemsAndCustomReqRejects21st() {
        val shop = PlannerEngine.shopKey(day)
        val extra = Ingredient(name = "Sữa tươi", amount = 1.0, unit = "hộp", group = "Đồ thêm")
        val initial = engine.addOrReplaceDish(
            PlannerState(date = day, meal = Meal.DINNER, extras = mapOf(shop to listOf(extra)), checked = mapOf(shop to setOf(extra.key))),
            day, Meal.DINNER, mainId,
        )
        val secondMainId = engine.recipes.values.first { it.kind == RecipeKind.MAIN && it.id != mainId }.id
        val swapped = engine.setPlan(initial, day, Meal.DINNER, listOf(secondMainId))
        assertTrue("Ticked extra item must stay checked after dish swap", extra.key in swapped.checked[shop].orEmpty())

        val commands = AssistantCommands(engine)
        val twenty = (1..20).map { CustomRequirement(rawText = "Yêu cầu $it") }
        val fullState = PlannerState(date = day, diet = DietProfile(customRequirements = twenty))
        val action21 = AssistantAction(AssistantActionType.set_custom_requirement, day, Meal.DINNER, label = "Yêu cầu 21", enabled = true)
        assertThrows(IllegalArgumentException::class.java) {
            commands.apply(fullState, action21, day, System.currentTimeMillis())
        }
    }

    @Test fun promptParserDropsIntroColonsAndHandlesBlankNextDishName() {
        val parsed = HomePromptProvider.parseModelHints(
            "Dưới đây là 6 gợi ý:\n* **Chào Lan**, tối nay ăn gì?\nGợi ý cho bạn:\n- Lên thực đơn tuần nhé?",
        )
        assertEquals(
            listOf("Chào Lan, tối nay ăn gì?", "Lên thực đơn tuần nhé?"),
            parsed,
        )

        val local = HomePromptProvider.localPrompts(
            LocalTime.of(16, 30), "Lan", 4, Meal.DINNER, hasNextPlan = true, nextDishName = "   ",
        )
        assertTrue(local.none { it.contains("Sắp nấu  ") })
        assertTrue(local.any { it.contains("Xem lại bữa tối") })
        assertTrue(local.all { it.length <= 28 })
    }
}
