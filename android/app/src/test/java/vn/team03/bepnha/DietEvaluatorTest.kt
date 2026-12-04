package vn.team03.bepnha

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class DietEvaluatorTest {
    private val catalogText = checkNotNull(javaClass.getResourceAsStream("/recipes.json")).bufferedReader().use { it.readText() }
    private val engine = RecipeRepository.parse(catalogText)
    private val evaluator = engine.evaluator
    private val today = LocalDate.of(2026, 12, 3)

    @Test fun fishAllergyBlocksFishSauceDishesWithSpecificMessage() {
        val fishDiet = DietProfile(allergens = setOf("fish"))
        val canhCai = engine.recipes.getValue("soup") // Canh cải thịt bằm (contains Nước mắm)
        val assessment = evaluator.assessRecipe(canhCai, fishDiet)
        assertTrue(assessment.blocked)
        assertTrue(
            assessment.hardConflicts.map { it.message }.toString(),
            assessment.hardConflicts.any { it.message.contains("nước mắm", ignoreCase = true) && it.message.contains("dị ứng cá", ignoreCase = true) },
        )
    }

    @Test fun shellfishAllergyBlocksShrimpDishes() {
        val shellfishDiet = DietProfile(allergens = setOf("shellfish"))
        val shrimpDish = engine.recipes.getValue("shrimp")
        val assessment = evaluator.assessRecipe(shrimpDish, shellfishDiet)
        assertTrue(assessment.blocked)
        assertTrue(assessment.hardConflicts.any { it.message.contains("tôm", ignoreCase = true) && it.message.contains("hải sản có vỏ", ignoreCase = true) })
    }

    @Test fun unverifiedSeasoningIsBlockedFailClosedForAllergies() {
        val mysteryDish = Recipe(
            id = "mystery", name = "Món sốt bí ẩn", kind = RecipeKind.MAIN, emoji = "🍲",
            minutes = 15, cost = 30_000, note = "test",
            ingredients = listOf(Ingredient("Sốt đặc biệt chưa rõ nhãn", 2.0, "muỗng canh", PlannerEngine.PANTRY)),
            steps = listOf("Nấu"), tip = "Mẹo",
        )
        val assessment = evaluator.assessRecipe(mysteryDish, DietProfile(allergens = setOf("fish")))
        assertTrue(assessment.blocked)
        assertTrue(assessment.hardConflicts.any { it.message.contains("Chưa xác minh gia vị") })
    }

    @Test fun lowSugarOnBreakfastBreadDoesNotDropToZeroAndReportsMissingData() {
        val lowSugar = DietProfile(tags = setOf("low_sugar"))
        val result = engine.suggestTraysDetailed(listOf("bánh mì"), Meal.BREAKFAST, diet = lowSugar)
        assertEquals(1, result.trays.size)
        assertEquals(listOf("bread"), result.trays.single().ids)
        assertTrue(
            result.trays.single().notices.map { it.message }.toString(),
            result.trays.single().notices.any { it.severity == IssueSeverity.UNVERIFIED && it.message.contains("số liệu đường", ignoreCase = true) },
        )
    }

    @Test fun highAddedSugarDishReceivesSpecificWarningOrBlock() {
        val pork = engine.recipes.getValue("pork") // 1 tbsp sugar (12g / 4 = 3g added sugar/serving > 2g)
        val preferAssessment = evaluator.assessRecipe(pork, DietProfile(tags = setOf("low_sugar")))
        assertFalse(preferAssessment.blocked)
        assertTrue(preferAssessment.warnings.any { it.message.contains("đường bổ sung") })

        val strictAssessment = evaluator.assessRecipe(
            pork,
            DietProfile(tags = setOf("low_sugar"), tagSeverities = mapOf("low_sugar" to RequirementSeverity.REQUIRED)),
        )
        assertTrue(strictAssessment.blocked)
    }

    @Test fun freeFormRequirementsFilterUnderstoodRulesAndMarkUnknownAsUnverified() {
        val noFry = CustomRequirement("1", "không chiên", RequirementSeverity.REQUIRED, RequirementScope.FAMILY)
        val unknown = CustomRequirement("2", "ăn kiêng thực dưỡng", RequirementSeverity.PREFER, RequirementScope.MEAL_ONLY, PlannerEngine.key(today, Meal.DINNER))
        val diet = DietProfile(customRequirements = listOf(noFry, unknown))

        val friedEggs = engine.recipes.getValue("eggs")
        val boiledVeg = engine.recipes.getValue("boiled")

        val eggsAssess = evaluator.assessRecipe(friedEggs, diet, PlannerEngine.key(today, Meal.LUNCH))
        assertTrue(eggsAssess.blocked)
        assertTrue(eggsAssess.hardConflicts.any { it.message.contains("chiên", ignoreCase = true) })
        // Meal-only unknown requirement must NOT apply to lunch.
        assertTrue(eggsAssess.unverified.isEmpty())

        val vegDinner = evaluator.assessRecipe(boiledVeg, diet, PlannerEngine.key(today, Meal.DINNER))
        assertFalse(vegDinner.blocked)
        assertTrue(vegDinner.unverified.any { it.message.contains("Chưa kiểm tra được") && it.message.contains("ăn kiêng thực dưỡng") })
    }

    @Test fun medicalDiagnosisIsNotAutoMappedToADietTag() {
        val parsed = CustomRequirementParser.parse("bà bị tiểu đường", engine.recipes.values)
        assertTrue("Medical terms must stay Unparsed, got $parsed", parsed is ParsedRequirement.Unparsed)
    }

    @Test fun weekAuditReportsExactConflictingMealsAndDishes() {
        val state = engine.ensureWeek(PlannerState(date = today), today)
        val conflicts = evaluator.auditWeek(state, (0L..6L).map(today::plusDays), engine, DietProfile(allergens = setOf("fish")))
        assertTrue(conflicts.isNotEmpty())
        assertTrue(conflicts.all { it.dishes.isNotEmpty() })
        assertTrue(conflicts.any { summary -> summary.dishes.any { d -> d.assessment.hardConflicts.any { it.message.contains("nước mắm", ignoreCase = true) } } })
    }

    @Test fun reconciliationReplacesOnlyAllergyConflictsAcrossAllSevenDays() {
        val days = (0L..6L).map(today::plusDays)
        val safeTray = listOf("boiled_chicken", "cabbage", "boiled")
        val dinners = listOf(
            listOf("fish", "cabbage", "boiled"),
            listOf("boiled_chicken", "soup", "boiled"),
            listOf("steamed_shrimp", "cabbage", "boiled"),
            listOf("boiled_chicken", "cabbage", "gourd_egg"),
            listOf("fish", "egg_soup", "boiled"),
            listOf("boiled_chicken", "luffa", "boiled"),
            listOf("eggs", "cabbage", "boiled"),
        )
        val plans = buildMap {
            days.forEachIndexed { index, day ->
                put(PlannerEngine.key(day, Meal.BREAKFAST), listOf(if (index == 0) "bread" else "xoi"))
                put(PlannerEngine.key(day, Meal.LUNCH), safeTray)
                put(PlannerEngine.key(day, Meal.DINNER), dinners[index])
            }
        }
        val dinnerKey = PlannerEngine.key(today, Meal.DINNER)
        val lunchKey = PlannerEngine.key(today, Meal.LUNCH)
        val fishKey = engine.recipes.getValue("fish").ingredients.first().key
        val cabbageKey = engine.recipes.getValue("cabbage").ingredients.first().key
        val state = PlannerState(date = today, plans = plans, done = plans.mapValues { setOf("prep") },
            checked = mapOf(dinnerKey to setOf(fishKey, cabbageKey), lunchKey to setOf(cabbageKey)))
        val diet = DietProfile(allergens = setOf("fish", "shrimp", "egg"))
        val result = MealPlanner(engine).reconcileWeek(state, days.reversed() + today, diet)

        assertEquals(diet, result.state.diet)
        assertEquals(9, result.replacedDishes)
        assertEquals(8, result.replacedMeals)
        assertEquals(0, result.remainingConflicts)
        assertEquals(plans.keys, result.state.plans.keys)
        plans.forEach { (key, ids) ->
            val updated = result.state.plans.getValue(key)
            ids.zip(updated).forEach { (old, new) ->
                val wasBlocked = evaluator.assessRecipe(engine.recipes.getValue(old), diet, key).blocked
                assertEquals(key, wasBlocked, old != new)
                assertEquals(engine.recipes.getValue(old).kind, engine.recipes.getValue(new).kind)
            }
            assertEquals(if (ids == updated) setOf("prep") else null, result.state.done[key])
        }
        assertEquals(setOf(cabbageKey), result.state.checked[dinnerKey])
        assertEquals(state.checked[lunchKey], result.state.checked[lunchKey])
        assertTrue(evaluator.auditWeek(result.state, days, engine).none { it.hasHardConflict })
        assertEquals(ReconcileResult(result.state, 0, 0, 0), MealPlanner(engine).reconcileWeek(result.state, days))
    }

    @Test fun reconciliationLeavesImpossibleMealsAndTheirProgressIntact() {
        val days = (0L..6L).map(today::plusDays)
        val initial = engine.ensureWeek(PlannerState(date = today), today)
        val diet = DietProfile(maxMinutes = 1)
        val state = initial.copy(diet = diet, done = initial.plans.mapValues { setOf("prep") })
        val result = MealPlanner(engine).reconcileWeek(state, days)

        assertEquals(ReconcileResult(state, 0, 0, days.size * engine.meals.size), result)
    }

    @Test fun reconciliationKeepsSafeSlotsWhenAnotherReplacementFitsMealLimits() {
        val main = engine.recipes.getValue("fish")
        val slow = engine.recipes.getValue("boiled_chicken").copy(minutes = 70)
        val fast = slow.copy(id = "fast_chicken", minutes = 15, cost = 10_000)
        val soup = engine.recipes.getValue("cabbage").copy(minutes = 8, cost = 10_000)
        val veg = engine.recipes.getValue("boiled").copy(minutes = 7, cost = 10_000)
        val key = PlannerEngine.key(today, Meal.DINNER)
        val tray = listOf(main.id, soup.id, veg.id)
        val fixture = PlannerEngine(listOf(main, slow, fast, soup, veg).associateBy { it.id }, listOf(tray))
        val diet = DietProfile(allergens = setOf("fish"), maxMinutes = 30, maxCost = 30_000)
        val state = PlannerState(date = today, plans = mapOf(key to tray), diet = diet)
        val result = MealPlanner(fixture).reconcileWeek(state, listOf(today))

        assertEquals(listOf(fast.id, soup.id, veg.id), result.state.plans[key])
        assertEquals(1, result.replacedDishes)
        assertEquals(1, result.replacedMeals)
        assertEquals(0, result.remainingConflicts)
    }

    @Test fun reconciliationReplansTheWholeTrayWhenSafeSlotsPreventMeetingLimits() {
        val main = engine.recipes.getValue("fish")
        val safeMain = engine.recipes.getValue("boiled_chicken").copy(minutes = 14, cost = 10_000)
        val expensiveSoup = engine.recipes.getValue("cabbage").copy(cost = 100_000)
        val cheapSoup = engine.recipes.getValue("chayote_soup").copy(minutes = 8, cost = 10_000)
        val veg = engine.recipes.getValue("boiled").copy(minutes = 7, cost = 10_000)
        val tray = listOf(main.id, expensiveSoup.id, veg.id)
        val fixture = PlannerEngine(listOf(main, safeMain, expensiveSoup, cheapSoup, veg).associateBy { it.id }, listOf(tray))
        val key = PlannerEngine.key(today, Meal.DINNER)
        val state = PlannerState(date = today, plans = mapOf(key to tray),
            diet = DietProfile(allergens = setOf("fish"), maxMinutes = 30, maxCost = 30_000))
        val result = MealPlanner(fixture).reconcileWeek(state, listOf(today))

        assertEquals(listOf(safeMain.id, cheapSoup.id, veg.id), result.state.plans[key])
        assertEquals(2, result.replacedDishes)
        assertEquals(1, result.replacedMeals)
        assertEquals(0, result.remainingConflicts)
    }

    @Test fun reconciliationRanksSoftPreferencesThenVarietyWithinEachKindWindow() {
        val conflictingTray = listOf("fish", "egg_soup", "gourd_egg")
        val mains = listOf(
            engine.recipes.getValue("boiled_chicken").copy(id = "main_a", tags = setOf("low_fat")),
            engine.recipes.getValue("boiled_chicken").copy(id = "main_b", tags = emptySet()),
        )
        val soups = listOf("soup_a", "soup_b").map { engine.recipes.getValue("cabbage").copy(id = it) }
        val veggies = listOf("veg_a", "veg_b").map { engine.recipes.getValue("boiled").copy(id = it) }
        val catalog = (conflictingTray.map(engine.recipes::getValue) + mains + soups + veggies).associateBy { it.id }
        val key = PlannerEngine.key(today, Meal.DINNER)
        val plans = mapOf(
            key to conflictingTray,
            PlannerEngine.key(today.minusDays(2), Meal.DINNER) to listOf("main_a", "soup_a", "veg_a"),
            PlannerEngine.key(today.plusDays(1), Meal.LUNCH) to listOf("fish", "soup_b", "veg_b"),
        )
        val planner = MealPlanner(PlannerEngine(catalog, listOf(conflictingTray)))
        val diet = DietProfile(allergens = setOf("fish"))
        val state = PlannerState(date = today, plans = plans, diet = diet)

        val variety = planner.reconcileWeek(state, listOf(today))
        assertEquals(listOf("main_b", "soup_a", "veg_a"), variety.state.plans[key])

        val preferred = diet.copy(tags = setOf("low_fat"), tagSeverities = mapOf("low_fat" to RequirementSeverity.PREFER))
        val result = planner.reconcileWeek(state, listOf(today), preferred)
        assertEquals(listOf("main_a", "soup_a", "veg_a"), result.state.plans[key])
        assertEquals(0, result.remainingConflicts)
    }

    @Test fun lowSugarReportsFreeSugarThresholdWhenOnlyFreeSugarExceeds() {
        val juice = IngredientNutrition(
            id = "nuoc_ep",
            name = "Nước ép táo",
            unitGrams = mapOf("ml" to 1.0, "g" to 1.0),
            per100g = NutrientPer100g(energyKcal = 46.0, carbsG = 11.0, totalSugarG = 10.0, addedSugarG = 0.0, freeSugarG = 10.0),
        )
        val repo = NutritionRepository(NutritionDataset(1, "test", "2026-12-03", SugarCriteria(), emptyMap(), listOf(juice)))
        val dish = Recipe(
            id = "apple_dish", name = "Sốt táo", kind = RecipeKind.MAIN, emoji = "🍎",
            minutes = 15, cost = 30_000, note = "test",
            ingredients = listOf(Ingredient("Nước ép táo", 320.0, "ml", "Rau củ & trái cây")),
            steps = listOf("Nấu"), tip = "Mẹo", servings = 4,
        )
        val localEvaluator = DietEvaluator(repo, listOf(dish))
        val assessment = localEvaluator.assessRecipe(dish, DietProfile(tags = setOf("low_sugar")))
        assertEquals(1, assessment.warnings.size)
        val msg = assessment.warnings.single().message
        assertTrue(msg, msg.contains("đường tự do") && msg.contains("5.0g"))
        assertFalse(msg, msg.contains("đường bổ sung"))
    }

    @Test fun nonLowSugarDishWithMissingCondimentSugarIsStillBlockedOrWarned() {
        val dish = Recipe(
            id = "no_low_sugar_condiment", name = "Món mặn thử nghiệm", kind = RecipeKind.MAIN, emoji = "🍲",
            minutes = 20, cost = 40_000, note = "test",
            ingredients = listOf(
                Ingredient("Đậu hũ", 200.0, "g", "Thịt, cá & trứng"),
                Ingredient("Nước mắm", 1.0, "muỗng canh", PlannerEngine.PANTRY),
            ),
            steps = listOf("Nấu"), tip = "Mẹo", tags = emptySet(),
        )
        val strict = evaluator.assessRecipe(
            dish,
            DietProfile(tags = setOf("low_sugar"), tagSeverities = mapOf("low_sugar" to RequirementSeverity.REQUIRED)),
        )
        assertTrue(strict.blocked)
        assertTrue(strict.hardConflicts.any { it.code == "tag:low_sugar" })

        val prefer = evaluator.assessRecipe(dish, DietProfile(tags = setOf("low_sugar")))
        assertTrue(prefer.warnings.any { it.code == "tag:low_sugar" })
        assertTrue(prefer.unverified.any { it.seasoningLabelOnly })
    }

    @Test fun negatedDietTagPhrasesDoNotBecomePositiveRequirements() {
        assertTrue(CustomRequirementParser.parse("không ăn chay", engine.recipes.values) is ParsedRequirement.Unparsed)
        assertTrue(CustomRequirementParser.parse("không cần mềm", engine.recipes.values) is ParsedRequirement.Unparsed)
        assertTrue(CustomRequirementParser.parse("không cần ít đường", engine.recipes.values) is ParsedRequirement.Unparsed)
        assertEquals(ParsedRequirement.RequireTag("vegetarian", "ăn chay"), CustomRequirementParser.parse("ăn chay", engine.recipes.values))
        assertEquals(ParsedRequirement.RequireTag("low_sugar", "ít đường"), CustomRequirementParser.parse("không đường", engine.recipes.values))
    }

    @Test fun seasoningOnlyLowSugarNoticeIsDistinguishedFromIncompleteMainIngredients() {
        val lowSugar = DietProfile(tags = setOf("low_sugar"))
        val soupAssess = evaluator.assessRecipe(engine.recipes.getValue("soup"), lowSugar)
        assertTrue(soupAssess.hasOnlySeasoningNotices)
        assertTrue(soupAssess.nonSeasoningUnverified.isEmpty())

        val breadAssess = evaluator.assessRecipe(engine.recipes.getValue("bread"), lowSugar)
        assertFalse(breadAssess.hasOnlySeasoningNotices)
        assertTrue(breadAssess.nonSeasoningUnverified.isNotEmpty())
    }
}
