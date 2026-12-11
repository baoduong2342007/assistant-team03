package vn.team03.bepnha

import java.time.LocalDate
import kotlin.math.abs

/** Hard filters and soft preferences for planning several meals at once. */
data class PlanConstraints(
    /** Canonical ingredient names (see [MealPlanning.ingredientNames]) that must not appear. */
    val avoid: Set<String> = emptySet(),
    /** Canonical ingredient names to use where possible (e.g. what is in the fridge). */
    val prefer: Set<String> = emptySet(),
    val maxMinutes: Int? = null,
    /** VND per meal for the family's current number of people. */
    val maxCost: Long? = null,
)

data class PlannedMeal(val date: LocalDate, val meal: Meal, val recipeIds: List<String>)

data class ReconcileResult(
    val state: PlannerState,
    val replacedDishes: Int,
    val replacedMeals: Int,
    val remainingConflicts: Int,
)

/**
 * Deterministic multi-meal planner. The model only states constraints; the app chooses dishes,
 * so every result is a valid main/soup/veg tray from the reviewed catalog.
 */
class MealPlanner(private val engine: PlannerEngine) {
    class NoMealFits(message: String) : IllegalArgumentException(message)

    fun reconcileWeek(
        state: PlannerState,
        days: List<LocalDate>,
        diet: DietProfile = state.diet,
        skipMeals: Set<Pair<LocalDate, Meal>> = emptySet(),
    ): ReconcileResult {
        var current = state.copy(diet = diet)
        val people = current.profile.people
        var replacedDishes = 0
        var replacedMeals = 0
        var remainingConflicts = 0

        for (day in days.distinct().sorted()) for (meal in engine.meals) {
            if ((day to meal) in skipMeals) continue
            val key = PlannerEngine.key(day, meal)
            val oldIds = current.plans[key].orEmpty()
            if (!engine.validPlan(oldIds, meal)) continue
            val menu = engine.menu(current, day, meal)
            val assessment = engine.evaluator.assessMeal(menu, diet, people, engine, key)
            if (!assessment.blocked) continue

            val replacement = replaceBlockedSlots(current, day, meal, menu, assessment) ?: try {
                plan(current, listOf(day to meal), PlanConstraints()).single().recipeIds
            } catch (_: NoMealFits) {
                null
            }
            if (replacement == null || replacement == oldIds) {
                remainingConflicts++
            } else {
                current = engine.setPlan(current, day, meal, replacement)
                replacedDishes += oldIds.zip(replacement).count { (old, new) -> old != new }
                replacedMeals++
            }
        }
        return ReconcileResult(current, replacedDishes, replacedMeals, remainingConflicts)
    }

    private fun replaceBlockedSlots(
        state: PlannerState,
        day: LocalDate,
        meal: Meal,
        menu: List<Recipe>,
        assessment: MealAssessment,
    ): List<String>? {
        if (assessment.dishAssessments.none { it.blocked }) return null
        val key = PlannerEngine.key(day, meal)
        val diet = state.diet
        val penalties = mutableMapOf<String, Int>()
        val groups = menu.mapIndexed { index, dish ->
            if (!assessment.dishAssessments[index].blocked) listOf(dish)
            else engine.recipes.values.filter { candidate ->
                candidate.kind == dish.kind && engine.evaluator.assessRecipe(candidate, diet, key).let {
                    if (!it.blocked) penalties[candidate.id] = it.preferencePenalty
                    !it.blocked
                }
            }.sortedBy { it.id }
        }
        val nearby = state.plans.mapNotNull { (otherKey, ids) ->
            if (otherKey == key || !engine.validEntry(otherKey, ids)) return@mapNotNull null
            val otherDay = runCatching { LocalDate.parse(otherKey.substringBefore('|')) }.getOrNull() ?: return@mapNotNull null
            abs(otherDay.toEpochDay() - day.toEpochDay()) to ids
        }
        val repeated = penalties.keys.filterTo(mutableSetOf()) { id ->
            val kind = engine.recipes.getValue(id).kind
            val window = if (kind == RecipeKind.MAIN || kind == RecipeKind.BREAKFAST) 2L else 1L
            nearby.any { (distance, ids) -> distance <= window && id in ids }
        }
        val best = menusFrom(groups)
            .filter { fitsLimits(it, state.profile.people, diet.maxMinutes, diet.maxCost) }
            .minWithOrNull(compareBy<List<Recipe>>(
                { candidates -> candidates.sumOf { penalties[it.id] ?: 0 } },
                { candidates -> (if (candidates.first().id in repeated) 4 else 0) +
                    candidates.drop(1).count { it.id in repeated } },
            )) ?: return null
        return best.takeUnless { engine.evaluator.assessMeal(it, diet, state.profile.people, engine, key).blocked }
            ?.map { it.id }
    }

    private fun menusFrom(groups: List<List<Recipe>>): Sequence<List<Recipe>> = sequence {
        when (groups.size) {
            1 -> for (a in groups[0]) yield(listOf(a))
            2 -> for (a in groups[0]) for (b in groups[1]) yield(listOf(a, b))
            3 -> for (main in groups[0]) for (soup in groups[1]) for (veg in groups[2]) yield(listOf(main, soup, veg))
        }
    }

    private fun fitsLimits(menu: List<Recipe>, people: Int, maxMinutes: Int?, maxCost: Long?): Boolean =
        (maxMinutes == null || engine.minutes(menu) <= maxMinutes) && (maxCost == null || engine.cost(menu, people) <= maxCost)

    fun plan(state: PlannerState, targets: List<Pair<LocalDate, Meal>>, constraints: PlanConstraints): List<PlannedMeal> {
        require(targets.isNotEmpty()) { "Chưa có bữa nào để lên thực đơn." }
        val people = state.profile.people
        // The family's diet profile always applies; a request may only tighten its limits.
        val diet = state.diet
        val maxMinutes = listOfNotNull(constraints.maxMinutes, diet.maxMinutes).minOrNull()
        val maxCost = listOfNotNull(constraints.maxCost, diet.maxCost).minOrNull()
        val byKind = RecipeKind.trayKinds.map { kind -> engine.recipes.values.filter { it.kind == kind }.sortedBy { it.id } }
        fun allowedFor(mealKey: String?): List<List<Recipe>> = byKind.map { group ->
            group.filter { recipe -> !engine.evaluator.assessRecipe(recipe, diet, mealKey).blocked && recipe.ingredients.none { it.name in constraints.avoid } }
        }
        val familyAllowed = allowedFor(null)
        if (targets.any { it.second.tray }) RecipeKind.trayKinds.forEachIndexed { index, kind ->
            if (familyAllowed[index].isEmpty()) throw NoMealFits(buildString {
                append("Không còn ${kind.label.lowercase()} nào phù hợp")
                if (!diet.isEmpty) append(" hồ sơ ăn uống (${diet.describe()})")
                if (constraints.avoid.isNotEmpty()) append(" khi tránh ${constraints.avoid.joinToString { it.lowercase(PlannerEngine.locale) }}")
                append(".")
            })
        }
        fun buildTrays(groups: List<List<Recipe>>): List<List<Recipe>> =
            menusFrom(groups).filter { fitsLimits(it, people, maxMinutes, maxCost) }.toList()
        val needsTrays = targets.any { it.second.tray }
        val familyTrays = if (needsTrays) buildTrays(familyAllowed) else emptyList()
        if (needsTrays && familyTrays.isEmpty()) throw NoMealFits(buildString {
            append("Không có mâm nào thỏa")
            maxMinutes?.let { append(" thời gian nấu tối đa $it phút") }
            maxCost?.let { append(" ngân sách ${PlannerEngine.money(it)} mỗi bữa") }
            if (!diet.isEmpty) append(" cùng hồ sơ ăn uống (${diet.describe()})")
            append(".")
        })
        fun buildBreakfasts(mealKey: String?): List<List<Recipe>> = engine.breakfasts.map(engine.recipes::getValue)
            .filter { !engine.evaluator.assessRecipe(it, diet, mealKey).blocked && it.ingredients.none { ingredient -> ingredient.name in constraints.avoid } }
            .map(::listOf)
            .filter { fitsLimits(it, people, maxMinutes, maxCost) }
        val familyBreakfasts = buildBreakfasts(null)
        if (targets.any { !it.second.tray } && familyBreakfasts.isEmpty()) {
            throw NoMealFits("Không có món sáng nào đáp ứng các điều kiện của gia đình.")
        }
        // Already-planned meals outside the targets still count for variety.
        val chosen = state.plans.filterKeys { key -> targets.none { PlannerEngine.key(it.first, it.second) == key } }
            .mapNotNull { (key, ids) -> runCatching { LocalDate.parse(key.substringBefore('|')) to ids }.getOrNull() }
            .toMutableList()
        val ordered = targets.distinct().sortedWith(compareBy({ it.first }, { it.second.ordinal }))
        val hasMealScoped = diet.customRequirements.any { it.scope == RequirementScope.MEAL_ONLY }
        return ordered.mapIndexed { position, (date, meal) ->
            val mealKey = PlannerEngine.key(date, meal)
            fun usedNear(id: String, days: Long) = chosen.any { (day, ids) -> id in ids && abs(day.toEpochDay() - date.toEpochDay()) <= days }
            val candidates = if (meal.tray) {
                if (hasMealScoped) buildTrays(allowedFor(mealKey)).also {
                    if (it.isEmpty()) throw NoMealFits("Không có mâm nào thỏa yêu cầu của ${meal.title.lowercase(PlannerEngine.locale)} ngày $date.")
                } else familyTrays
            } else {
                if (hasMealScoped) buildBreakfasts(mealKey).also {
                    if (it.isEmpty()) throw NoMealFits("Không có món sáng nào thỏa yêu cầu ngày $date.")
                } else familyBreakfasts
            }
            val penalties = mutableMapOf<String, Int>()
            val best = candidates.minWith(compareBy<List<Recipe>>(
                // Respect soft preferences (e.g. ưu tiên ít đường) before variety ties.
                { menu -> menu.sumOf { recipe -> penalties.getOrPut(recipe.id) {
                    engine.evaluator.assessRecipe(recipe, diet, mealKey).preferencePenalty
                } } },
                // Same main within three days, or same soup/veg on the same or next day, feels repetitive.
                { menu -> (if (usedNear(menu[0].id, 2)) 4 else 0) + menu.drop(1).count { usedNear(it.id, 1) } },
                { menu -> -menu.flatMap { it.ingredients }.map { it.name }.distinct().count { it in constraints.prefer } },
                // Rotate ties by position so a week does not repeat one cheapest tray.
                { menu -> Math.floorMod(menu.joinToString("|") { it.id }.hashCode() + position * 7919, 1009) },
            ))
            val ids = best.map { it.id }
            chosen += date to ids
            PlannedMeal(date, meal, ids)
        }
    }
}
