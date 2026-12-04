package vn.team03.bepnha

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Guards the shipped recipes.json: the planner, shopping list and diet filters all trust it. */
class RecipeCatalogTest {
    private val text = checkNotNull(javaClass.getResourceAsStream("/recipes.json")).bufferedReader().use { it.readText() }
    private val raw = JSONObject(text).getJSONArray("recipes").let { items -> (0 until items.length()).map(items::getJSONObject) }
    private val engine = RecipeRepository.parse(text)
    private val recipes = engine.recipes.values

    @Test fun idsAreUniqueAndOriginalIdsAreKept() {
        val ids = raw.map { it.getString("id") }
        assertEquals(ids.groupBy { it }.filterValues { it.size > 1 }.keys.toString(), ids.size, ids.toSet().size)
        // Saved plans, favorites and reminders reference these ids.
        val original = listOf("pork", "soup", "greens", "chicken", "fish", "tofu", "shrimp", "eggs",
            "squash", "sour", "cabbage", "broccoli", "boiled", "cucumber")
        assertTrue((original - ids.toSet()).toString(), ids.containsAll(original))
    }

    @Test fun kindsAreValidAndEveryKindHasChoices() {
        raw.forEach { assertTrue(it.getString("id"), it.getString("kind") in setOf("main", "soup", "veg", "breakfast")) }
        RecipeKind.trayKinds.forEach { kind -> assertTrue(kind.name, recipes.count { it.kind == kind } >= 14) }
    }

    @Test fun recipesAreComplete() {
        recipes.forEach { recipe ->
            assertTrue(recipe.id, recipe.name.isNotBlank() && recipe.emoji.isNotBlank() && recipe.note.isNotBlank() && recipe.tip.isNotBlank())
            assertTrue(recipe.id, recipe.minutes > 0 && recipe.cost > 0)
            assertTrue(recipe.id, recipe.calories in 30..1200)
            assertTrue(recipe.id, recipe.steps.isNotEmpty() && recipe.steps.all { it.isNotBlank() })
            assertTrue(recipe.id, recipe.ingredients.isNotEmpty() && recipe.ingredients.all { it.amount > 0 })
            assertEquals(recipe.id, recipe.ingredients.size, recipe.ingredients.map { it.name }.toSet().size)
        }
    }

    @Test fun sameIngredientNameUsesOneGroupAndUnit() {
        val groups = setOf("Thịt, cá & trứng", "Rau củ & trái cây", "Gia vị & đồ khô")
        val spoons = setOf("muỗng canh", "muỗng cà phê")
        recipes.flatMap { it.ingredients }.groupBy { it.name }.forEach { (name, uses) ->
            assertEquals(name, 1, uses.map { it.group }.toSet().size)
            assertTrue(name, uses.first().group in groups)
            val units = uses.map { it.unit }.toSet()
            // Seasonings already measure in both spoon sizes; everything else must merge on one key.
            assertTrue("$name: $units", units.size == 1 || (spoons.containsAll(units) && uses.first().group == "Gia vị & đồ khô"))
        }
    }

    @Test fun combinationsAreValidDistinctAndCoverTheCatalog() {
        assertTrue(engine.combinations.size >= 14)
        engine.combinations.forEach { assertTrue(it.toString(), engine.validPlan(it)) }
        assertEquals(engine.combinations.size, engine.combinations.toSet().size)
        assertEquals(6, engine.breakfasts.size)
        engine.breakfasts.forEach { assertTrue(engine.validPlan(listOf(it), Meal.BREAKFAST)) }
        assertEquals(emptySet<String>(), engine.recipes.keys - engine.combinations.flatten().toSet() - engine.breakfasts.toSet())
    }

    @Test fun assistantPlansAllThreeMealsAcrossTheWeek() {
        val today = java.time.LocalDate.of(2026, 11, 16)
        val state = engine.ensureWeek(PlannerState(date = today), today)
        val targets = (0L..6L).flatMap { offset -> engine.meals.map { today.plusDays(offset) to it } }
        val planned = MealPlanner(engine).plan(state, targets, PlanConstraints())
        assertEquals(21, planned.size)
        assertEquals(7, planned.count { it.meal == Meal.BREAKFAST })
        planned.forEach { assertTrue(engine.validPlan(it.recipeIds, it.meal)) }
        val snapshot = AssistantGateway.snapshot(engine, state, today, Screen.TODAY, null)
        assertTrue(snapshot.getJSONArray("meals").getJSONObject(0).getInt("calories_per_person") > 0)
        assertEquals(state.plans, AssistantGateway.stateFrom(engine, snapshot).plans)
    }

    @Test fun tagsAllergensAndSodiumUseKnownValues() {
        raw.forEach { item -> listOf("tags", "allergens").forEach { key -> assertNotNull("${item.getString("id")} $key", item.optJSONArray(key)) } }
        recipes.forEach { recipe ->
            assertTrue("${recipe.id}: ${recipe.tags}", Recipe.TAGS.containsAll(recipe.tags))
            assertTrue("${recipe.id}: ${recipe.allergens}", Recipe.ALLERGENS.containsAll(recipe.allergens))
            assertTrue("${recipe.id}: ${recipe.sodium}", recipe.sodium in Recipe.SODIUM || (recipe.kind == RecipeKind.BREAKFAST && recipe.sodium.isEmpty()))
            if ("low_salt" in recipe.tags) assertEquals(recipe.id, "low", recipe.sodium)
        }
    }

    @Test fun dietLabelsMatchIngredients() {
        val allergenOf = mapOf(
            "Tôm" to setOf("shrimp", "shellfish"),
            "Cá basa" to setOf("fish"),
            "Cá thu" to setOf("fish"),
            "Cá lóc" to setOf("fish"),
            "Cá diêu hồng" to setOf("fish"),
            "Nước mắm" to setOf("fish"),
            "Trứng gà" to setOf("egg"),
            "Đậu hũ" to setOf("soy"),
            "Nước tương" to setOf("soy"),
            "Bánh mì" to setOf("wheat"),
            "Mì trứng" to setOf("wheat", "egg"),
        )
        fun animal(name: String) = name == "Nước mắm" || listOf("Thịt", "Cá ", "Trứng", "Tôm", "Sườn").any(name::startsWith)
        recipes.forEach { recipe ->
            val names = recipe.ingredients.map { it.name }
            val expected = names.flatMap { allergenOf[it].orEmpty() }.toSet()
            assertTrue("${recipe.id} misses ${expected - recipe.allergens}", recipe.allergens.containsAll(expected))
            names.filter { it.startsWith("Cá ") }.forEach { assertTrue("$it needs an allergen entry", it in allergenOf) }
            if ("vegetarian" in recipe.tags) assertTrue("${recipe.id}: ${names.filter(::animal)}", names.none(::animal))
            assertTrue("${recipe.id} missing cooking_methods", recipe.cookingMethods.isNotEmpty() && Recipe.COOKING_METHODS.containsAll(recipe.cookingMethods))
            assertTrue("${recipe.id} invalid servings", recipe.servings > 0)
        }
    }

    @Test fun nutritionDatasetCoversEveryRecipeIngredientAndUnit() {
        val nutrition = engine.nutrition
        assertTrue(nutrition.dataset.items.size >= 63)
        recipes.forEach { recipe ->
            recipe.ingredients.forEach { ing ->
                val info = nutrition.findIngredient(ing.name)
                assertNotNull("${recipe.id}: missing nutrition entry for ${ing.name}", info)
                assertTrue("${recipe.id}: missing unit ${ing.unit} for ${ing.name}", info!!.unitGrams.containsKey(ing.unit))
            }
        }
        // Fish allergy (including fish sauce) still leaves valid trays & breakfasts for a full week.
        val fishAllergy = DietProfile(allergens = setOf("fish"))
        val today = java.time.LocalDate.of(2026, 11, 16)
        val state = engine.ensureWeek(PlannerState(date = today, diet = fishAllergy), today)
        val targets = (0L..6L).flatMap { offset -> engine.meals.map { today.plusDays(offset) to it } }
        val planned = MealPlanner(engine).plan(state, targets, PlanConstraints())
        assertEquals(21, planned.size)
        planned.flatMap { it.recipeIds }.map(engine.recipes::getValue).forEach { dish ->
            assertFalse("${dish.name} should not contain fish or fish sauce", engine.evaluator.assessRecipe(dish, fishAllergy).blocked)
            assertTrue("${dish.name} contains Nước mắm", dish.ingredients.none { it.name == "Nước mắm" })
        }
    }

    @Test fun noRecipeNameIsAPrefixOfAnother() {
        // Exact-name requests ("đổi sang <tên món>") match by prefix, so one name must not start another.
        val names = recipes.map { MealPlanning.normalize(it.name) }
        names.forEach { a -> names.filter { it != a }.forEach { b -> assertFalse("$a / $b", "$b ".startsWith("$a ")) } }
        assertEquals(names.size, names.toSet().size)
    }
}
