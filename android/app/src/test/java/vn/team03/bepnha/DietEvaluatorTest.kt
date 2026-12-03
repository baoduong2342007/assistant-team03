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
