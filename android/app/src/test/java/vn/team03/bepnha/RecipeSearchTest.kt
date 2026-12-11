package vn.team03.bepnha

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class RecipeSearchTest {
    private val engine = AssistantTestCatalog.engine
    private val catalog = engine.recipes.values

    private fun names(query: String, prefix: Boolean = true) =
        engine.search.search(query, catalog, prefixLastWord = prefix).map { it.recipe.name }

    @Test fun markedFishQueryOnlyFindsFishDishes() {
        val found = names("cá")
        assertTrue(found.isNotEmpty())
        assertTrue(found.toString(), found.all { name -> name.lowercase().split(' ').contains("cá") })
        assertFalse("Canh cải thịt bằm" in found)
        assertFalse(found.any { "cà chua" in it.lowercase() && "cá" !in it.lowercase().split(' ') })
    }

    @Test fun nameMatchesOutrankIngredientMatches() {
        val found = names("gà")
        assertTrue(found.first(), found.first().lowercase().split(' ').contains("gà"))
        // "Thịt kho trứng" only has "trứng gà" among its ingredients, so it ranks below dishes named after chicken.
        val chickenDishes = found.takeWhile { it.lowercase().split(' ').contains("gà") }
        assertTrue(found.indexOf("Thịt kho trứng") >= chickenDishes.size)
    }

    @Test fun wordsMatchWholeNotAsSubstrings() {
        assertFalse("Bông cải xào cà rốt" in names("bò", prefix = false))
        assertFalse("Bò hầm cà rốt khoai tây" in names("cá kho"))
    }

    @Test fun unmarkedQueryMatchesAnyMarkedForm() {
        val found = names("ca", prefix = false)
        assertTrue(found.any { "cá" in it.lowercase().split(' ') })
        assertTrue(found.any { "cà" in it.lowercase().split(' ') })
    }

    @Test fun lastWordMatchesAsPrefixWhileTyping() {
        val found = names("can")
        assertTrue(found.isNotEmpty())
        assertTrue(found.first().lowercase().startsWith("canh"))
        assertTrue(names("can", prefix = false).isEmpty())
    }

    @Test fun phraseInNameRanksFirst() {
        assertEquals("Canh chua cá", names("canh chua cá").first())
    }

    @Test fun markedQueryFallsBackToIgnoringMarks() {
        // "cà rot" with a wrong mark on "rot" still finds carrot dishes rather than nothing.
        assertTrue(names("cà rót", prefix = false).any { "cà rốt" in it.lowercase() })
    }

    @Test fun blankQueryKeepsEveryCandidateInOrder() {
        assertEquals(catalog.map { it.name }, names("  "))
    }

    // ---- Synonyms ----------------------------------------------------------------------------

    @Test fun regionalPorkNameFindsPorkDishes() {
        val found = names("thịt lợn")
        assertTrue(found.toString(), "Thịt kho trứng" in found)
        assertTrue(found.toString(), "Canh cải thịt bằm" in found)
        assertTrue(names("thit lon").containsAll(found))
    }

    @Test fun pineappleSynonymFindsDishWithThom() {
        assertTrue("Canh chua cá" in names("khóm"))
    }

    @Test fun threeWordSynonymMatchesAndComDoesNotMatchPorridgeViaRice() {
        val fullEngine = RecipeRepository.parse(
            checkNotNull(javaClass.getResourceAsStream("/recipes.json")).bufferedReader().use { it.readText() },
        )
        val broccoli = fullEngine.search.search("súp lơ xanh", fullEngine.recipes.values, prefixLastWord = false).map { it.recipe.name }
        assertTrue(broccoli.toString(), broccoli.any { "bông cải" in it.lowercase() })
        val com = fullEngine.search.search("cơm", fullEngine.recipes.values, prefixLastWord = false).map { it.recipe.name }
        assertTrue(com.toString(), com.any { "cơm" in it.lowercase() })
        assertFalse(com.toString(), com.any { it.lowercase().startsWith("cháo") || it.lowercase().startsWith("xôi") })
        // Leftover rice in the fridge matches plain rice dishes ("gạo"), never sticky-rice ("gạo nếp" / xôi).
        val fridgeCom = fullEngine.suggestTrays(listOf("cơm nguội"), Meal.BREAKFAST)
        assertTrue(fridgeCom.isNotEmpty())
        assertFalse(fridgeCom.toString(), fridgeCom.any { "xoi" in it.ids })
    }

    @Test fun relevanceAndPersonalBonusStaySeparateForDietSafeSorting() {
        val dishes = engine.search.search("canh", catalog, prefixLastWord = false)
        assertTrue(dishes.size >= 2)
        val blockedCandidate = dishes.last().recipe
        val boosted = engine.search.search(
            "canh",
            catalog,
            prefixLastWord = false,
            personal = SearchPersonalization(favorites = setOf(blockedCandidate.id), cookCounts = mapOf(blockedCandidate.id to 5)),
        )
        val target = boosted.single { it.recipe.id == blockedCandidate.id }
        assertTrue(target.personalBonus > 0)
        assertEquals(target.score - target.personalBonus, target.relevance)
        // Sorting by relevance -> blocked -> personalBonus keeps safe dishes ahead of a boosted blocked dish.
        val sorted = boosted.sortedWith(
            compareByDescending<RecipeMatch> { it.relevance }
                .thenBy { it.recipe.id == blockedCandidate.id }
                .thenByDescending { it.personalBonus },
        )
        val sameRelevance = sorted.filter { it.relevance == target.relevance }
        assertEquals(blockedCandidate.id, sameRelevance.last().recipe.id)
    }

    @Test fun directMatchesOutrankSynonymMatches() {
        val scored = engine.search.search("heo", catalog)
        val viaSynonym = scored.single { it.recipe.name == "Thịt kho trứng" }
        val direct = scored.filter { match -> match.recipe.ingredients.any { "heo" in it.name.lowercase() } || "heo" in match.recipe.name.lowercase() }
        assertTrue(direct.isNotEmpty())
        assertTrue(direct.all { it.score > viaSynonym.score })
    }

    @Test fun synonymsKeepVietnameseMarks() {
        // "cá" is a synonym key; "cà" (eggplant, tomato) must not reach fish through it.
        val found = engine.search.search("cà", catalog, prefixLastWord = false).map { it.recipe }
        assertTrue(found.isNotEmpty())
        assertTrue(found.joinToString { it.name }, found.all { recipe ->
            (listOf(recipe.name) + recipe.ingredients.map { it.name }).any { it.lowercase().split(' ').contains("cà") }
        })
        assertFalse("Cá basa kho tiêu" in found.map { it.name })
    }

    // ---- Personalization ---------------------------------------------------------------------

    private fun personalNames(query: String, personal: SearchPersonalization) =
        engine.search.search(query, catalog, personal = personal).map { it.recipe.name }

    @Test fun savedDishLeadsAmongEqualMatches() {
        val plain = names("canh", prefix = false)
        val last = plain.last()
        val favorite = catalog.single { it.name == last }.id
        assertEquals(last, personalNames("canh", SearchPersonalization(favorites = setOf(favorite))).first())
    }

    @Test fun personalBoostNeverBeatsANameMatch() {
        val pork = catalog.single { it.name == "Thịt kho trứng" }
        val boost = SearchPersonalization(favorites = setOf(pork.id), cookCounts = mapOf(pork.id to 5), meal = Meal.DINNER)
        val found = personalNames("gà", boost)
        val chickenDishes = found.takeWhile { it.lowercase().split(' ').contains("gà") }
        assertTrue(chickenDishes.isNotEmpty())
        assertTrue(found.indexOf("Thịt kho trứng") >= chickenDishes.size)
    }

    @Test fun blankQueryPutsSavedThenInSeasonDishesFirst() {
        val favorite = catalog.last { it.kind == RecipeKind.MAIN }
        val found = engine.search.search("", catalog, personal = SearchPersonalization(favorites = setOf(favorite.id), meal = Meal.BREAKFAST))
        assertEquals(favorite.id, found.first().recipe.id)
        val breakfasts = catalog.count { it.kind == RecipeKind.BREAKFAST }
        assertTrue(found.drop(1).take(breakfasts).all { it.recipe.kind == RecipeKind.BREAKFAST })
    }

    @Test fun oftenCookedOutranksCookedOnce() {
        val plain = names("canh", prefix = false)
        val once = catalog.single { it.name == plain[plain.size - 1] }.id
        val often = catalog.single { it.name == plain[plain.size - 2] }.id
        val found = personalNames("canh", SearchPersonalization(cookCounts = mapOf(once to 1, often to 3)))
        assertTrue(found.indexOf(plain[plain.size - 2]) < found.indexOf(plain[plain.size - 1]))
        assertTrue(found.indexOf(plain[plain.size - 1]) < found.indexOf(plain[plain.size - 3]))
    }

    // ---- Cook history ------------------------------------------------------------------------

    @Test fun cookCountsUseTickedCookingStepsFromTheLastMonth() {
        val today = LocalDate.of(2026, 12, 10)
        val tray = listOf("pork", "soup", "morning_glory")
        val state = PlannerState(
            date = today,
            plans = mapOf(
                PlannerEngine.key(today, Meal.DINNER) to tray,
                PlannerEngine.key(today.minusDays(1), Meal.LUNCH) to tray,
                PlannerEngine.key(today.minusDays(2), Meal.BREAKFAST) to listOf("porridge"),
                PlannerEngine.key(today.minusDays(40), Meal.DINNER) to tray,
            ),
            done = mapOf(
                PlannerEngine.key(today, Meal.DINNER) to setOf("prep", "main", "veg"),
                PlannerEngine.key(today.minusDays(1), Meal.LUNCH) to setOf("main"),
                PlannerEngine.key(today.minusDays(2), Meal.BREAKFAST) to setOf("main"),
                PlannerEngine.key(today.minusDays(40), Meal.DINNER) to setOf("main", "soup", "veg"),
            ),
        )
        assertEquals(mapOf("pork" to 2, "morning_glory" to 1, "porridge" to 1), engine.cookCounts(state, today))
    }
}
