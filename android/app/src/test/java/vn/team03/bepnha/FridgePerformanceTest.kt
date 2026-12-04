package vn.team03.bepnha

import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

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

    @Test fun weekAuditWithCustomRequirementsIsFastOnJvm() {
        val today = LocalDate.of(2026, 12, 3)
        val state = engine.ensureWeek(PlannerState(date = today), today)
        val days = (0L..6L).map(today::plusDays)
        val diet = DietProfile(
            tags = setOf("low_sugar"),
            customRequirements = listOf(
                CustomRequirement("1", "không chiên", RequirementSeverity.REQUIRED, RequirementScope.FAMILY),
                CustomRequirement("2", "không ăn hành", RequirementSeverity.REQUIRED, RequirementScope.FAMILY),
                CustomRequirement("3", "không ăn chay", RequirementSeverity.PREFER, RequirementScope.FAMILY),
            ),
        )
        repeat(10) { engine.evaluator.auditWeek(state, days, engine, diet) }

        val samplesMs = DoubleArray(30) {
            val start = System.nanoTime()
            val conflicts = engine.evaluator.auditWeek(state, days, engine, diet)
            val elapsed = (System.nanoTime() - start) / 1_000_000.0
            assertTrue(conflicts.isNotEmpty())
            elapsed
        }.sortedArray()

        val median = samplesMs[samplesMs.size / 2]
        assertTrue("Expected median < 10ms, got ${median}ms", median < 10.0)
    }
}
