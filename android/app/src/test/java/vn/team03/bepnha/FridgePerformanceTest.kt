package vn.team03.bepnha

import org.junit.Assert.assertTrue
import org.junit.Test

class FridgePerformanceTest {
    private val catalogText = checkNotNull(javaClass.getResourceAsStream("/recipes.json")).bufferedReader().use { it.readText() }
    private val engine = RecipeRepository.parse(catalogText)

    @Test fun fourIngredientFridgeSuggestionIsFastOnJvm() {
        val items = listOf("Thịt heo", "Cà chua", "Trứng", "Rau muống")
        val diet = DietProfile(tags = setOf("low_sugar"), allergens = setOf("shrimp"))
        // Warm up JIT.
        repeat(10) { engine.suggestTraysDetailed(items, Meal.DINNER, diet = diet) }

        val samplesMs = DoubleArray(40) {
            val start = System.nanoTime()
            val result = engine.suggestTraysDetailed(items, Meal.DINNER, diet = diet)
            val elapsed = (System.nanoTime() - start) / 1_000_000.0
            assertTrue(result.trays.isNotEmpty())
            elapsed
        }.sortedArray()

        val median = samplesMs[samplesMs.size / 2]
        val p95 = samplesMs[(samplesMs.size * 0.95).toInt().coerceAtMost(samplesMs.lastIndex)]
        println("FridgePerformanceTest (4 items, 66 recipes): median=${"%.2f".format(median)}ms, p95=${"%.2f".format(p95)}ms")
        // Previously ~23ms median / ~28ms p95; optimized bitmask + O(1) lookup + pruning should stay well under 15ms even on slow CI.
        assertTrue("Expected median < 15ms, got ${median}ms", median < 15.0)
    }
}
