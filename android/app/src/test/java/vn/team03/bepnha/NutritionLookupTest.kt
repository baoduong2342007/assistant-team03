package vn.team03.bepnha

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class NutritionLookupTest {
    private val catalogText = checkNotNull(javaClass.getResourceAsStream("/recipes.json")).bufferedReader().use { it.readText() }
    private val engine = RecipeRepository.parse(catalogText)
    private val reads = AgentReadTools(engine, MealPlanning(engine.recipes))
    private val today = LocalDate.of(2026, 12, 3)

    @Test fun lookupNutritionReturnsVersionedSourcedValuesAndDistinguishesSugarTypes() {
        val state = engine.ensureWeek(PlannerState(date = today, diet = DietProfile(allergens = setOf("fish"))), today)
        val sugarRes = reads.run("lookup_nutrition", JSONObject().put("ingredient", "Đường"), state, today)
        assertEquals("2026.12.1", sugarRes.getString("dataset_version"))
        assertTrue(sugarRes.getBoolean("ingredient_found"))
        val per = sugarRes.getJSONObject("ingredient").getJSONObject("per_100g")
        assertEquals(99.8, per.getDouble("total_sugar_g"), 0.1)
        assertEquals(99.8, per.getDouble("added_sugar_g"), 0.1)
        assertEquals(99.8, per.getDouble("free_sugar_g"), 0.1)
        assertTrue(sugarRes.getString("who_sugar_note").contains("WHO"))

        // Fish sauce has verified fish allergen but explicitly null/missing sugar fields (never fabricated as 0).
        val nmRes = reads.run("lookup_nutrition", JSONObject().put("ingredient", "Nước mắm").put("brand", "Nam Ngư"), state, today)
        val nm = nmRes.getJSONObject("ingredient")
        assertTrue(nm.getJSONArray("allergens").toString().contains("fish"))
        assertTrue(nm.getJSONObject("per_100g").isNull("total_sugar_g"))
        assertTrue(nm.getJSONArray("missing_fields").toString().contains("added_sugar_g"))
    }

    @Test fun lookupNutritionComputesPerServingAndAppAssessmentForARecipe() {
        val state = engine.ensureWeek(PlannerState(date = today, diet = DietProfile(allergens = setOf("fish"), tags = setOf("low_sugar"))), today)
        val res = reads.run("lookup_nutrition", JSONObject().put("recipe_id", "pork"), state, today)
        val recipe = res.getJSONObject("recipe")
        assertEquals(4, recipe.getInt("servings"))
        val perServing = recipe.getJSONObject("per_serving")
        assertTrue(perServing.getDouble("added_sugar_g") >= 2.9) // 12g sugar / 4 servings = 3.0g
        assertTrue(perServing.getDouble("total_sugar_g") > perServing.getDouble("added_sugar_g")) // includes coconut water natural sugar
        val assessment = recipe.getJSONObject("app_assessment")
        assertTrue(assessment.getBoolean("blocked")) // blocked due to fish sauce vs fish allergy
        assertTrue(assessment.getJSONArray("issues").toString().contains("nước mắm"))
    }

    @Test fun assistantPromptDoesNotAutoMapDiabetesToLowSugar() {
        val prompt = checkNotNull(javaClass.getResourceAsStream("/assistant-system.txt")).bufferedReader().use { it.readText() }
        assertFalse("Prompt must not map tiểu đường to low_sugar", prompt.contains("Tiểu đường nghĩa là low_sugar"))
        assertTrue("Prompt should document lookup_nutrition", prompt.contains("lookup_nutrition"))
        assertTrue("Prompt should warn against auto-mapping diseases", prompt.contains("KHÔNG tự quy đổi tên bệnh lý"))
    }

    @Test fun findIngredientUsesWordBoundariesAndAvoidsFalseSubstringMatches() {
        val nutrition = engine.nutrition

        val fish = nutrition.findIngredient("cá")
        assertNotNull(fish)
        assertNotEquals("Bông cải trắng", fish!!.name)
        assertNotEquals("Nước mắm", fish.name)
        assertTrue("Expected fish allergen on ${fish.name}", "fish" in fish.allergens)

        assertNull("ớt is not in bundled dataset", nutrition.findIngredient("ớt"))
        assertNull("bơ is not in bundled dataset", nutrition.findIngredient("bơ"))
        assertNull("cá hồi is not in bundled dataset", nutrition.findIngredient("cá hồi"))
        assertNotEquals("dừa must not match dứa (Thơm)", "Thơm", nutrition.findIngredient("dừa")?.name)

        assertEquals("Thịt gà", nutrition.findIngredient("gà")?.name)
        assertEquals("Nước mắm", nutrition.findIngredient("nước mắm Nam Ngư")?.name)
    }
}
