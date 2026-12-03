package vn.team03.bepnha

import java.util.UUID

enum class RequirementScope(val value: String, val label: String) {
    FAMILY("family", "Cả nhà"),
    MEAL_ONLY("meal", "Chỉ bữa này");

    companion object {
        fun from(value: String?) = entries.firstOrNull { it.value == value } ?: FAMILY
    }
}

enum class RequirementSeverity(val value: String, val label: String) {
    REQUIRED("required", "Bắt buộc"),
    PREFER("prefer", "Ưu tiên");

    companion object {
        fun from(value: String?) = entries.firstOrNull { it.value == value } ?: REQUIRED
    }
}

/**
 * A free-form eating/cooking requirement entered by the family or assistant.
 * Even if the app cannot automatically verify it, the requirement is kept and surfaced
 * with an UNVERIFIED status on results.
 */
data class CustomRequirement(
    val id: String = UUID.randomUUID().toString(),
    val rawText: String,
    val severity: RequirementSeverity = RequirementSeverity.REQUIRED,
    val scope: RequirementScope = RequirementScope.FAMILY,
    /** Set to "YYYY-MM-DD|meal" when [scope] is [RequirementScope.MEAL_ONLY]. */
    val mealKey: String? = null,
) {
    fun appliesTo(targetMealKey: String?): Boolean = when (scope) {
        RequirementScope.FAMILY -> true
        RequirementScope.MEAL_ONLY -> targetMealKey != null && mealKey == targetMealKey
    }
}

sealed interface ParsedRequirement {
    data class ExcludeCookingMethods(val methods: Set<String>, val label: String) : ParsedRequirement
    data class PreferCookingMethods(val methods: Set<String>, val label: String) : ParsedRequirement
    data class ExcludeAllergen(val allergen: String, val label: String) : ParsedRequirement
    data class ExcludeIngredients(val names: Set<String>, val label: String) : ParsedRequirement
    data class RequireTag(val tag: String, val label: String) : ParsedRequirement
    data class Unparsed(val rawText: String) : ParsedRequirement
}

/**
 * Deterministic parser for common Vietnamese cooking/dietary phrases.
 * Deliberately refuses to auto-map medical diagnoses (e.g. tiểu đường, huyết áp, gout, suy thận)
 * into a single tag — those stay [ParsedRequirement.Unparsed] so the app never gives false assurance.
 */
object CustomRequirementParser {
    val METHOD_LABELS = linkedMapOf(
        "fry" to "chiên/rán",
        "stir_fry" to "xào",
        "braise" to "kho/rim",
        "boil" to "luộc",
        "steam" to "hấp",
        "simmer" to "hầm/ninh",
        "soup" to "nấu canh",
        "salad" to "trộn/gỏi",
        "grill" to "nướng",
    )

    private val medicalTerms = listOf("tieu duong", "dai thao duong", "huyet ap", "gout", "gut", "suy than", "mo mau", "da day", "gan nhiem mo")
    private val medicalRegexes = medicalTerms.map { Regex("\\b${Regex.escape(it)}\\b") }
    private val negPrefix = Regex("""\b(?:khong|tranh|kieng|han che|bo|dung)\b""")
    private val tagNegPrefix = Regex("""\b(?:khong|chua|tranh|kieng|dung|bo)\b""")
    private val clauseSplit = Regex("""[,.;]|\b(?:nhung|ma|va)\b""")
    private val fryRegex = Regex("""\b(?:chien|ran|ap chao)\b""")
    private val stirFryRegex = Regex("""\b(?:xao)\b""")
    private val braiseRegex = Regex("""\b(?:kho|rim)\b""")
    private val grillRegex = Regex("""\b(?:nuong)\b""")
    private val boilRegex = Regex("""\b(?:luoc)\b""")
    private val steamRegex = Regex("""\b(?:hap)\b""")
    private val soupRegex = Regex("""\b(?:canh)\b""")
    private val preferSignalRegex = Regex("""\b(?:uu tien|thich|chi)\b""")
    private val lowSugarRegex = Regex("""\b(?:it duong|giam duong|khong duong|han che duong)\b""")
    private val lowSaltRegex = Regex("""\b(?:it muoi|an nhat|giam muoi|giam man|it man)\b""")
    private val softRegex = Regex("""\b(?:mem|de nhai)\b""")
    private val lowFatRegex = Regex("""\b(?:it dau mo|it dau|it beo|giam dau mo)\b""")
    private val vegetarianRegex = Regex("""\b(?:an chay|mon chay)\b""")
    private val leadNegStripRegex = Regex("""^(?:khong an|khong dung|khong bo|tranh|kieng|di ung|bo|khong)\s+""")

    private class CachedCatalog(
        val recipeIds: List<String>,
        val rules: MealPlanning,
        val ingredientNames: List<String>,
    )

    @Volatile private var cachedCatalog: CachedCatalog? = null
    private val cacheLock = Any()

    private fun catalogFor(recipes: Collection<Recipe>, providedRules: MealPlanning?): Pair<MealPlanning, List<String>> {
        val ids = recipes.map { it.id }
        val existing = cachedCatalog
        if (providedRules == null && existing != null && existing.recipeIds == ids) {
            return existing.rules to existing.ingredientNames
        }
        val rules = providedRules ?: MealPlanning(recipes.associateBy { it.id })
        val names = if (existing != null && existing.recipeIds == ids) existing.ingredientNames
        else recipes.flatMap { it.ingredients }.map { it.name }.distinct()
        synchronized(cacheLock) {
            cachedCatalog = CachedCatalog(ids, rules, names)
        }
        return rules to names
    }

    private fun findUnnegated(regex: Regex, norm: String): MatchResult? =
        regex.findAll(norm).firstOrNull { match ->
            val before = norm.substring(0, match.range.first)
            val clauseStart = clauseSplit.findAll(before).lastOrNull()?.range?.last?.plus(1) ?: 0
            !tagNegPrefix.containsMatchIn(before.substring(clauseStart))
        }

    fun parse(
        rawText: String,
        recipes: Collection<Recipe> = emptyList(),
        rules: MealPlanning? = null,
    ): ParsedRequirement {
        val clean = rawText.trim()
        val norm = MealPlanning.normalize(clean)
        if (norm.isBlank()) return ParsedRequirement.Unparsed(clean)

        // Never auto-map medical diagnoses into a simple recipe tag.
        if (medicalRegexes.any { it.containsMatchIn(norm) }) {
            return ParsedRequirement.Unparsed(clean)
        }

        // 1. Cooking method exclusions: "không chiên", "tránh đồ chiên rán", "không chiên xào"...
        if (negPrefix.containsMatchIn(norm)) {
            val excludedMethods = linkedSetOf<String>()
            if (fryRegex.containsMatchIn(norm)) excludedMethods += "fry"
            if (stirFryRegex.containsMatchIn(norm)) excludedMethods += "stir_fry"
            if (braiseRegex.containsMatchIn(norm)) excludedMethods += "braise"
            if (grillRegex.containsMatchIn(norm)) excludedMethods += "grill"
            if (excludedMethods.isNotEmpty()) {
                val label = excludedMethods.mapNotNull(METHOD_LABELS::get).joinToString(", ")
                return ParsedRequirement.ExcludeCookingMethods(excludedMethods, label)
            }
        }

        // 2. Cooking method preferences: "ưu tiên luộc hấp", "thích món hấp", "chỉ ăn đồ luộc"...
        val preferMethods = linkedSetOf<String>()
        if (boilRegex.containsMatchIn(norm)) preferMethods += "boil"
        if (steamRegex.containsMatchIn(norm)) preferMethods += "steam"
        if (soupRegex.containsMatchIn(norm) && preferSignalRegex.containsMatchIn(norm)) preferMethods += "soup"
        if (preferMethods.isNotEmpty() && !negPrefix.containsMatchIn(norm)) {
            val label = preferMethods.mapNotNull(METHOD_LABELS::get).joinToString(", ")
            return ParsedRequirement.PreferCookingMethods(preferMethods, "món $label")
        }

        // 3. Built-in diet tags phrased naturally (ignore negated phrases such as "không ăn chay").
        when {
            findUnnegated(lowSugarRegex, norm) != null ->
                return ParsedRequirement.RequireTag("low_sugar", "ít đường")
            findUnnegated(lowSaltRegex, norm) != null ->
                return ParsedRequirement.RequireTag("low_salt", "ít muối")
            findUnnegated(softRegex, norm) != null ->
                return ParsedRequirement.RequireTag("soft", "mềm, dễ nhai")
            findUnnegated(lowFatRegex, norm) != null ->
                return ParsedRequirement.RequireTag("low_fat", "ít dầu mỡ")
            findUnnegated(vegetarianRegex, norm) != null ->
                return ParsedRequirement.RequireTag("vegetarian", "ăn chay")
        }

        // 4. Allergen or known ingredient exclusions ("không ăn hành", "tránh đậu phộng", "dị ứng cá"...).
        val stripped = norm.replace(leadNegStripRegex, "").trim()
        if (stripped.isNotBlank()) {
            DietProfile.ALLERGEN_LABELS.entries.firstOrNull { (code, label) ->
                stripped == code || stripped == MealPlanning.normalize(label)
            }?.let { (code, label) ->
                return ParsedRequirement.ExcludeAllergen(code, label)
            }
            if (recipes.isNotEmpty()) {
                val (cachedRules, ingredientNames) = catalogFor(recipes, rules)
                val matched = cachedRules.ingredientNames(listOf(stripped)).ifEmpty {
                    ingredientNames
                        .filter { MealPlanning.normalize(it) == stripped || MealPlanning.normalize(it).startsWith("$stripped ") }
                        .toSet()
                }
                if (matched.isNotEmpty()) {
                    return ParsedRequirement.ExcludeIngredients(matched, matched.sorted().joinToString { it.lowercase(PlannerEngine.locale) })
                }
            }
        }

        return ParsedRequirement.Unparsed(clean)
    }

    /** Short Vietnamese preview explaining whether the app can automatically verify [rawText]. */
    fun previewStatus(
        rawText: String,
        recipes: Collection<Recipe> = emptyList(),
        rules: MealPlanning? = null,
    ): Pair<Boolean, String> =
        when (val parsed = parse(rawText, recipes, rules)) {
            is ParsedRequirement.ExcludeCookingMethods -> true to "App hiểu quy tắc: tránh món ${parsed.label}."
            is ParsedRequirement.PreferCookingMethods -> true to "App hiểu quy tắc: chọn ${parsed.label}."
            is ParsedRequirement.ExcludeAllergen -> true to "App hiểu quy tắc: tránh nhóm dị ứng ${parsed.label}."
            is ParsedRequirement.ExcludeIngredients -> true to "App hiểu quy tắc: tránh ${parsed.label}."
            is ParsedRequirement.RequireTag -> true to "App hiểu quy tắc: theo tiêu chí ${parsed.label}."
            is ParsedRequirement.Unparsed -> false to "App chưa tự kiểm tra được yêu cầu này; vẫn sẽ lưu và hiển thị trạng thái “Chưa kiểm tra được”."
        }
}
