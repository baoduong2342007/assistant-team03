package vn.team03.bepnha

import java.time.LocalDate

enum class IssueSeverity { BLOCK, WARN, UNVERIFIED }
enum class IssueCategory { ALLERGEN, AVOID_INGREDIENT, COOKING_METHOD, NUTRITION, DIET_TAG, LIMIT, CUSTOM_RULE }

data class DietIssue(
    val severity: IssueSeverity,
    val category: IssueCategory,
    val code: String,
    /** Specific Vietnamese message shown directly on dish cards, swap sheet, and chat. */
    val message: String,
    val detail: String? = null,
    val seasoningLabelOnly: Boolean = false,
)

data class RecipeAssessment(
    val recipeId: String,
    val issues: List<DietIssue>,
) {
    val hardConflicts: List<DietIssue> get() = issues.filter { it.severity == IssueSeverity.BLOCK }
    val warnings: List<DietIssue> get() = issues.filter { it.severity == IssueSeverity.WARN }
    val unverified: List<DietIssue> get() = issues.filter { it.severity == IssueSeverity.UNVERIFIED }
    val nonSeasoningUnverified: List<DietIssue> get() = unverified.filterNot { it.seasoningLabelOnly }
    val hasOnlySeasoningNotices: Boolean get() =
        issues.isNotEmpty() && issues.all { it.severity == IssueSeverity.UNVERIFIED && it.seasoningLabelOnly }
    val blocked: Boolean get() = hardConflicts.isNotEmpty()
    val hasAnyNotice: Boolean get() = issues.isNotEmpty()
    /** Lower is better: used to rank preferred dishes ahead of soft mismatches / unverified dishes. */
    val preferencePenalty: Int get() = warnings.size * 10 + nonSeasoningUnverified.size * 3 + (unverified.size - nonSeasoningUnverified.size)

    fun summaryMessages(): List<String> = issues.map { it.message }
}

data class MealAssessment(
    val dishAssessments: List<RecipeAssessment>,
    val mealIssues: List<DietIssue>,
) {
    val blocked: Boolean get() = dishAssessments.any { it.blocked } || mealIssues.any { it.severity == IssueSeverity.BLOCK }
    val hasWarningsOrUnverified: Boolean get() =
        dishAssessments.any { it.warnings.isNotEmpty() || it.unverified.isNotEmpty() } || mealIssues.isNotEmpty()
    val totalPenalty: Int get() = dishAssessments.sumOf { it.preferencePenalty } +
        mealIssues.count { it.severity == IssueSeverity.WARN } * 10 +
        mealIssues.count { it.severity == IssueSeverity.UNVERIFIED } * 3
}

data class DishConflictItem(
    val index: Int,
    val recipe: Recipe,
    val assessment: RecipeAssessment,
)

data class MealConflictSummary(
    val date: LocalDate,
    val meal: Meal,
    val dishes: List<DishConflictItem>,
    val mealIssues: List<DietIssue>,
) {
    val hasHardConflict: Boolean get() = dishes.any { it.assessment.blocked } || mealIssues.any { it.severity == IssueSeverity.BLOCK }
    val hasWarnings: Boolean get() = dishes.any { it.assessment.warnings.isNotEmpty() } || mealIssues.any { it.severity == IssueSeverity.WARN }
    val isOnlySeasoningNotices: Boolean get() =
        !hasHardConflict && !hasWarnings && mealIssues.isEmpty() && dishes.isNotEmpty() && dishes.all { it.assessment.hasOnlySeasoningNotices }
}

/**
 * Single source of truth for evaluating recipes and meals against a [DietProfile].
 * Shared by Fridge, Chat, Weekly MealPlanner, SwapSheet, Today/Week screens, and pre-save checks.
 */
class DietEvaluator(
    private val nutrition: NutritionRepository = NutritionRepository.bundled(),
    private val catalog: Collection<Recipe> = emptyList(),
) {
    private val nutritionCache = mutableMapOf<String, RecipeNutrition>()
    private val rules: MealPlanning by lazy { MealPlanning(catalog.associateBy { it.id }) }
    private val parsedCache = LinkedHashMap<String, ParsedRequirement>(64, 0.75f, true)

    private fun parsedRequirement(rawText: String): ParsedRequirement = synchronized(parsedCache) {
        parsedCache[rawText] ?: CustomRequirementParser.parse(rawText, catalog, rules).also {
            if (parsedCache.size >= 256) parsedCache.remove(parsedCache.keys.first())
            parsedCache[rawText] = it
        }
    }

    fun recipeNutrition(recipe: Recipe): RecipeNutrition = synchronized(nutritionCache) {
        nutritionCache.getOrPut(recipe.id) { nutrition.computeRecipe(recipe) }
    }

    fun assessRecipe(recipe: Recipe, diet: DietProfile, mealKey: String? = null): RecipeAssessment {
        val activeCustom = diet.customRequirements.filter { it.appliesTo(mealKey) }
        if (diet.tags.isEmpty() && diet.allergens.isEmpty() && diet.avoid.isEmpty() && activeCustom.isEmpty()) {
            return RecipeAssessment(recipe.id, emptyList())
        }
        val issues = mutableListOf<DietIssue>()
        val seenCodes = mutableSetOf<String>()
        fun addUnique(issue: DietIssue) {
            if (seenCodes.add("${issue.severity}:${issue.code}")) issues += issue
        }

        // 1. Allergens: ALWAYS BLOCK (fail-closed when offending ingredient OR unverified seasoning is present).
        diet.allergens.forEach { allergen ->
            checkAllergen(recipe, allergen, IssueSeverity.BLOCK).forEach(::addUnique)
        }

        // 2. Avoided canonical ingredients: ALWAYS BLOCK.
        recipe.ingredients.map { it.name }.distinct().filter { it in diet.avoid }.forEach { name ->
            addUnique(
                DietIssue(
                    severity = IssueSeverity.BLOCK,
                    category = IssueCategory.AVOID_INGREDIENT,
                    code = "avoid:$name",
                    message = "Có ${name.lowercase(PlannerEngine.locale)} — trong danh sách tránh",
                ),
            )
        }

        // 3. Built-in diet tags (severity can be REQUIRED or PREFER; low_sugar uses real nutrition data).
        diet.tags.forEach { tag ->
            val severity = diet.severityFor(tag)
            checkTag(recipe, tag, severity).forEach(::addUnique)
        }

        // 4. Custom free-form requirements (family-wide or scoped to this meal).
        activeCustom.forEach { req ->
            val parsed = parsedRequirement(req.rawText)
            val failSeverity = if (req.severity == RequirementSeverity.REQUIRED) IssueSeverity.BLOCK else IssueSeverity.WARN
            when (parsed) {
                is ParsedRequirement.ExcludeCookingMethods -> {
                    if (recipe.cookingMethods.isEmpty()) {
                        addUnique(
                            DietIssue(
                                severity = IssueSeverity.UNVERIFIED,
                                category = IssueCategory.COOKING_METHOD,
                                code = "custom_unverified_method:${req.id}",
                                message = "Chưa có dữ liệu cách nấu để kiểm tra “${req.rawText}”",
                            ),
                        )
                    } else {
                        val hit = recipe.cookingMethods intersect parsed.methods
                        if (hit.isNotEmpty()) {
                            val hitLabels = hit.mapNotNull(CustomRequirementParser.METHOD_LABELS::get).joinToString(", ")
                            addUnique(
                                DietIssue(
                                    severity = failSeverity,
                                    category = IssueCategory.COOKING_METHOD,
                                    code = "custom_method:${req.id}",
                                    message = "Chế biến $hitLabels — xung đột với yêu cầu “${req.rawText}”",
                                ),
                            )
                        }
                    }
                }
                is ParsedRequirement.PreferCookingMethods -> {
                    if (recipe.cookingMethods.isEmpty()) {
                        addUnique(
                            DietIssue(
                                severity = IssueSeverity.UNVERIFIED,
                                category = IssueCategory.COOKING_METHOD,
                                code = "custom_unverified_pref_method:${req.id}",
                                message = "Chưa có dữ liệu cách nấu để kiểm tra “${req.rawText}”",
                            ),
                        )
                    } else if ((recipe.cookingMethods intersect parsed.methods).isEmpty()) {
                        addUnique(
                            DietIssue(
                                severity = failSeverity,
                                category = IssueCategory.COOKING_METHOD,
                                code = "custom_pref_method:${req.id}",
                                message = "Chưa phải ${parsed.label} — chưa khớp “${req.rawText}”",
                            ),
                        )
                    }
                }
                is ParsedRequirement.ExcludeAllergen -> {
                    checkAllergen(recipe, parsed.allergen, failSeverity).forEach(::addUnique)
                }
                is ParsedRequirement.ExcludeIngredients -> {
                    recipe.ingredients.map { it.name }.distinct().filter { it in parsed.names }.forEach { name ->
                        addUnique(
                            DietIssue(
                                severity = failSeverity,
                                category = IssueCategory.AVOID_INGREDIENT,
                                code = "custom_avoid:${req.id}:$name",
                                message = "Có ${name.lowercase(PlannerEngine.locale)} — xung đột với “${req.rawText}”",
                            ),
                        )
                    }
                }
                is ParsedRequirement.RequireTag -> {
                    checkTag(recipe, parsed.tag, req.severity).forEach(::addUnique)
                }
                is ParsedRequirement.Unparsed -> {
                    addUnique(
                        DietIssue(
                            severity = IssueSeverity.UNVERIFIED,
                            category = IssueCategory.CUSTOM_RULE,
                            code = "custom_unparsed:${req.id}",
                            message = "Chưa kiểm tra được: “${req.rawText}”",
                            detail = "Ứng dụng chưa có dữ liệu tự động cho yêu cầu này; hãy kiểm tra công thức trước khi nấu.",
                        ),
                    )
                }
            }
        }

        return RecipeAssessment(recipe.id, issues)
    }

    fun assessMeal(
        menu: List<Recipe>,
        diet: DietProfile,
        people: Int,
        engine: PlannerEngine,
        mealKey: String? = null,
    ): MealAssessment {
        val dishAssessments = menu.map { assessRecipe(it, diet, mealKey) }
        val mealIssues = mutableListOf<DietIssue>()
        diet.maxMinutes?.let { limit ->
            val mins = engine.minutes(menu)
            if (mins > limit) {
                mealIssues += DietIssue(
                    severity = IssueSeverity.BLOCK,
                    category = IssueCategory.LIMIT,
                    code = "max_minutes",
                    message = "Nấu khoảng $mins phút — vượt giới hạn $limit phút",
                )
            }
        }
        diet.maxCost?.let { limit ->
            val cost = engine.cost(menu, people)
            if (cost > limit) {
                mealIssues += DietIssue(
                    severity = IssueSeverity.BLOCK,
                    category = IssueCategory.LIMIT,
                    code = "max_cost",
                    message = "Ước tính ${PlannerEngine.money(cost)} — vượt giới hạn ${PlannerEngine.money(limit)}",
                )
            }
        }
        return MealAssessment(dishAssessments, mealIssues)
    }

    /** Audits every scheduled meal across [days] so users see exactly which dishes conflict after changing their profile. */
    fun auditWeek(
        state: PlannerState,
        days: List<LocalDate>,
        engine: PlannerEngine,
        diet: DietProfile = state.diet,
    ): List<MealConflictSummary> = buildList {
        days.forEach { day ->
            engine.meals.forEach { meal ->
                val key = PlannerEngine.key(day, meal)
                if (!engine.validPlan(state.plans[key].orEmpty(), meal)) return@forEach
                val menu = engine.menu(state, day, meal)
                val assessed = assessMeal(menu, diet, state.profile.people, engine, key)
                val dishConflicts = menu.mapIndexedNotNull { index, recipe ->
                    val item = assessed.dishAssessments[index]
                    if (item.hasAnyNotice) DishConflictItem(index, recipe, item) else null
                }
                if (dishConflicts.isNotEmpty() || assessed.mealIssues.isNotEmpty()) {
                    add(MealConflictSummary(day, meal, dishConflicts, assessed.mealIssues))
                }
            }
        }
    }

    private fun checkAllergen(recipe: Recipe, allergen: String, severity: IssueSeverity): List<DietIssue> {
        val label = DietProfile.ALLERGEN_LABELS[allergen] ?: allergen
        val issues = mutableListOf<DietIssue>()
        val offending = mutableListOf<String>()
        val unverifiedSeasonings = mutableListOf<String>()

        recipe.ingredients.forEach { ing ->
            val info = nutrition.findIngredient(ing.name)
            val ingAllergens = buildSet {
                info?.allergens?.let(::addAll)
                addAll(impliedAllergens(ing.name))
            }
            if (allergen in ingAllergens) {
                offending += ing.name
            } else if (ing.group == PlannerEngine.PANTRY && (info == null || !info.allergenVerified)) {
                unverifiedSeasonings += ing.name
            }
        }

        if (offending.isNotEmpty()) {
            val names = offending.distinct().joinToString { it.lowercase(PlannerEngine.locale) }
            issues += DietIssue(
                severity = severity,
                category = IssueCategory.ALLERGEN,
                code = "allergen:$allergen",
                message = "Có $names — xung đột với dị ứng $label",
            )
        } else if (allergen in recipe.allergens) {
            issues += DietIssue(
                severity = severity,
                category = IssueCategory.ALLERGEN,
                code = "allergen:$allergen",
                message = "Có $label — xung đột với dị ứng $label",
            )
        }

        // Fail-closed: if a seasoning/sauce has not been verified for allergens, block it for safety.
        if (issues.isEmpty() && unverifiedSeasonings.isNotEmpty()) {
            val names = unverifiedSeasonings.distinct().joinToString { it.lowercase(PlannerEngine.locale) }
            issues += DietIssue(
                severity = severity,
                category = IssueCategory.ALLERGEN,
                code = "allergen_unverified:$allergen",
                message = "Chưa xác minh gia vị ($names) cho dị ứng $label",
                detail = "Kiểm tra nhãn sản phẩm trước khi dùng để tránh dị ứng hoặc lẫn chéo.",
            )
        }
        return issues
    }

    private fun checkTag(recipe: Recipe, tag: String, severity: RequirementSeverity): List<DietIssue> {
        val failSeverity = if (severity == RequirementSeverity.REQUIRED) IssueSeverity.BLOCK else IssueSeverity.WARN
        if (tag == "low_sugar") {
            val calc = recipeNutrition(recipe)
            val criteria = nutrition.sugarCriteria
            val addedExceeded = calc.addedSugarG != null && calc.addedSugarG > criteria.appLowAddedSugarGPerServing
            val freeExceeded = calc.freeSugarG != null && calc.freeSugarG > criteria.appLowFreeSugarGPerServing
            val issues = mutableListOf<DietIssue>()
            when {
                addedExceeded || freeExceeded -> {
                    val exceedMessage = if (addedExceeded) {
                        "Ước tính ${calc.addedSugarG}g đường bổ sung/khẩu phần — vượt mức ít đường (≤ ${criteria.appLowAddedSugarGPerServing}g)"
                    } else {
                        "Ước tính ${calc.freeSugarG}g đường tự do/khẩu phần — vượt mức ít đường (≤ ${criteria.appLowFreeSugarGPerServing}g)"
                    }
                    issues += DietIssue(
                        severity = failSeverity,
                        category = IssueCategory.NUTRITION,
                        code = "tag:low_sugar:exceed",
                        message = exceedMessage,
                        detail = "Tiêu chí tham khảo của Bếp Nhà; không thay thế khuyến nghị bác sĩ.",
                    )
                }
                "low_sugar" !in recipe.tags -> {
                    issues += DietIssue(
                        severity = failSeverity,
                        category = IssueCategory.DIET_TAG,
                        code = "tag:low_sugar",
                        message = if (severity == RequirementSeverity.REQUIRED) "Chưa phải món ít đường" else "Chưa khớp ưu tiên ít đường",
                    )
                }
            }
            if (!addedExceeded && !freeExceeded && calc.sugarCoverage != NutritionCoverage.COMPLETE) {
                val onlySeasoningMissing = calc.missingSugarIngredients.isNotEmpty() &&
                    calc.missingSugarIngredients.all { it in SEASONING_SUGAR_NAMES }
                issues += DietIssue(
                    severity = IssueSeverity.UNVERIFIED,
                    category = IssueCategory.NUTRITION,
                    code = "tag:low_sugar:missing",
                    message = "Chưa có đủ số liệu đường theo khẩu phần",
                    detail = if (calc.missingSugarIngredients.isNotEmpty()) {
                        "Phụ thuộc nhãn hàng/công thức: ${calc.missingSugarIngredients.joinToString { it.lowercase(PlannerEngine.locale) }}."
                    } else null,
                    seasoningLabelOnly = onlySeasoningMissing,
                )
            }
            return issues
        }
        if (tag !in recipe.tags) {
            val label = DietProfile.TAG_LABELS[tag] ?: tag
            val prefix = if (severity == RequirementSeverity.REQUIRED) "Chưa phải món" else "Chưa khớp ưu tiên"
            return listOf(
                DietIssue(
                    severity = failSeverity,
                    category = IssueCategory.DIET_TAG,
                    code = "tag:$tag",
                    message = "$prefix $label",
                ),
            )
        }
        return emptyList()
    }

    companion object {
        private val SEASONING_SUGAR_NAMES = setOf("Nước mắm", "Nước tương")

        /** Defense-in-depth ingredient allergen map (mirrors nutrition.json & FDA major allergens). */
        fun impliedAllergens(ingredientName: String): Set<String> = when {
            ingredientName == "Nước mắm" -> setOf("fish")
            ingredientName.startsWith("Cá ") -> setOf("fish")
            ingredientName == "Tôm" || ingredientName.startsWith("Tôm ") -> setOf("shrimp", "shellfish")
            ingredientName == "Trứng gà" -> setOf("egg")
            ingredientName == "Mì trứng" -> setOf("wheat", "egg")
            ingredientName == "Bánh mì" -> setOf("wheat")
            ingredientName == "Đậu hũ" || ingredientName == "Nước tương" -> setOf("soy")
            else -> emptySet()
        }
    }
}
