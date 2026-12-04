package vn.team03.bepnha

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.roundToInt

data class NutritionSource(
    val id: String,
    val name: String,
    val url: String = "",
    val priority: Int = 99,
)

/**
 * Nutrient values per 100 g edible portion.
 * Nullable fields represent genuinely unknown or brand-dependent values — never fabricated as 0.0.
 */
data class NutrientPer100g(
    val energyKcal: Double? = null,
    val proteinG: Double? = null,
    val fatG: Double? = null,
    val carbsG: Double? = null,
    val fiberG: Double? = null,
    val sodiumMg: Double? = null,
    val totalSugarG: Double? = null,
    val addedSugarG: Double? = null,
    val freeSugarG: Double? = null,
)

data class IngredientNutrition(
    val id: String,
    val name: String,
    val aliases: List<String> = emptyList(),
    val cookingState: String = "raw",
    val unitGrams: Map<String, Double> = emptyMap(),
    val allergens: Set<String> = emptySet(),
    val allergenVerified: Boolean = true,
    val per100g: NutrientPer100g = NutrientPer100g(),
    val sourceId: String = "",
    val sourceRef: String = "",
    val missingFields: List<String> = emptyList(),
    val note: String? = null,
)

data class SugarCriteria(
    val appLowAddedSugarGPerServing: Double = 2.0,
    val appLowFreeSugarGPerServing: Double = 5.0,
    val whoNote: String = "Khuyến nghị WHO (<10% năng lượng cả ngày từ đường tự do) áp dụng theo tổng cả ngày, không phải từng món riêng lẻ.",
)

data class NutritionDataset(
    val schemaVersion: Int,
    val datasetVersion: String,
    val updatedAt: String,
    val sugarCriteria: SugarCriteria,
    val sources: Map<String, NutritionSource>,
    val items: List<IngredientNutrition>,
)

enum class NutritionCoverage { COMPLETE, PARTIAL, UNKNOWN }

/** Per-serving nutrition summary calculated deterministically by the app. */
data class RecipeNutrition(
    val recipeId: String,
    val servings: Int,
    val energyKcal: Double,
    val proteinG: Double,
    val fatG: Double,
    val carbsG: Double,
    val fiberG: Double,
    val sodiumMg: Double,
    val totalSugarG: Double?,
    val addedSugarG: Double?,
    val freeSugarG: Double?,
    val sugarCoverage: NutritionCoverage,
    val missingSugarIngredients: List<String>,
    val missingIngredients: List<String>,
    val sourcesUsed: List<NutritionSource>,
) {
    /** Exceeds the app's internal per-serving reference threshold based on known ingredients. */
    fun exceedsLowSugarThreshold(criteria: SugarCriteria): Boolean =
        (addedSugarG != null && addedSugarG > criteria.appLowAddedSugarGPerServing) ||
            (freeSugarG != null && freeSugarG > criteria.appLowFreeSugarGPerServing)
}

/**
 * Abstraction for nutrition lookups so a future remote/cloud database (e.g. Firestore)
 * can be added without modifying evaluation or assistant logic.
 */
interface NutritionDataSource {
    val datasetVersion: String
    val sugarCriteria: SugarCriteria
    fun source(id: String): NutritionSource?
    fun findIngredient(query: String, cookingMethod: String? = null, brand: String? = null): IngredientNutrition?
    fun allItems(): List<IngredientNutrition>
}

/** Optional live fallback to USDA FoodData Central when configured via Gradle property. */
fun interface ExternalNutritionClient {
    fun search(query: String, cookingMethod: String?, brand: String?): IngredientNutrition?
}

class NutritionRepository private constructor(
    val dataset: NutritionDataset,
    private val externalClient: ExternalNutritionClient?,
    private val allowExternal: () -> Boolean,
) : NutritionDataSource {
    constructor(dataset: NutritionDataset, externalClient: ExternalNutritionClient? = null) :
        this(dataset, externalClient, { true })

    override val datasetVersion: String get() = dataset.datasetVersion
    override val sugarCriteria: SugarCriteria get() = dataset.sugarCriteria

    private data class IndexedEntry(
        val item: IngredientNutrition,
        val isPrimaryName: Boolean,
        val origTokens: List<String>,
        val normTokens: List<String>,
        val normLength: Int,
    )

    private val entries: List<IndexedEntry> = dataset.items.flatMap { item ->
        buildList {
            add(true to item.name)
            item.aliases.forEach { add(false to it) }
        }.mapNotNull { (isPrimary, label) ->
            val orig = tokenize(label)
            val norm = orig.map { MealPlanning.normalize(it) }
            if (orig.isEmpty()) null else IndexedEntry(item, isPrimary, orig, norm, norm.joinToString(" ").length)
        }
    }

    private val byExactLower: Map<String, IngredientNutrition> = buildMap {
        dataset.items.forEach { item -> put(collapseLower(item.name), item) }
        dataset.items.forEach { item -> item.aliases.forEach { alias -> putIfAbsent(collapseLower(alias), item) } }
    }

    private val byNormalized: Map<String, List<IndexedEntry>> = buildMap<String, MutableList<IndexedEntry>> {
        this@NutritionRepository.entries.forEach { entry ->
            getOrPut(entry.normTokens.joinToString(" ")) { mutableListOf() }.add(entry)
        }
        dataset.items.forEach { item ->
            val idKey = MealPlanning.normalize(item.id.replace('_', ' '))
            val orig = tokenize(item.name)
            val norm = orig.map { MealPlanning.normalize(it) }
            if (idKey.isNotBlank() && orig.isNotEmpty()) {
                getOrPut(idKey) { mutableListOf() }.add(IndexedEntry(item, true, orig, norm, norm.joinToString(" ").length))
            }
        }
    }
    private val externalCache = LinkedHashMap<String, IngredientNutrition?>()

    override fun source(id: String): NutritionSource? = dataset.sources[id]
    override fun allItems(): List<IngredientNutrition> = dataset.items

    override fun findIngredient(query: String, cookingMethod: String?, brand: String?): IngredientNutrition? {
        val exactKey = collapseLower(query)
        if (exactKey.isBlank()) return null
        byExactLower[exactKey]?.let { return it }

        val qOrig = tokenize(query)
        val qNorm = qOrig.map { MealPlanning.normalize(it) }
        val norm = qNorm.joinToString(" ")
        if (norm.isBlank()) return null

        byNormalized[norm]?.firstOrNull { entry ->
            entry.origTokens.size == qOrig.size &&
                qOrig.indices.all { i -> tokensCompatible(qOrig[i], qNorm[i], entry.origTokens[i], entry.normTokens[i]) }
        }?.let { return it.item }

        // Word-boundary fallback: match contiguous whole words without matching substrings inside unrelated words.
        data class Candidate(
            val item: IngredientNutrition,
            val startsAtZero: Boolean,
            val coverage: Double,
            val isPrimaryName: Boolean,
            val lengthDiff: Int,
            val entryLength: Int,
        )
        val best = entries.mapNotNull { entry ->
            val cOrig = entry.origTokens
            val cNorm = entry.normTokens
            val matchStart = when {
                qNorm.size <= cNorm.size -> (0..(cNorm.size - qNorm.size)).firstOrNull { start ->
                    qNorm.indices.all { k -> tokensCompatible(qOrig[k], qNorm[k], cOrig[start + k], cNorm[start + k]) }
                }
                cNorm.size >= 2 -> (0..(qNorm.size - cNorm.size)).firstOrNull { start ->
                    cNorm.indices.all { k -> tokensCompatible(qOrig[start + k], qNorm[start + k], cOrig[k], cNorm[k]) }
                }
                else -> null
            } ?: return@mapNotNull null
            val matchedWords = minOf(qNorm.size, cNorm.size)
            val totalWords = maxOf(qNorm.size, cNorm.size)
            Candidate(
                item = entry.item,
                startsAtZero = matchStart == 0,
                coverage = matchedWords.toDouble() / totalWords,
                isPrimaryName = entry.isPrimaryName,
                lengthDiff = abs(entry.normLength - norm.length),
                entryLength = entry.normLength,
            )
        }.minWithOrNull(
            compareByDescending<Candidate> { it.startsAtZero }
                .thenByDescending { it.coverage }
                .thenByDescending { it.isPrimaryName }
                .thenBy { it.lengthDiff }
                .thenBy { it.entryLength }
                .thenBy { it.item.name },
        )
        if (best != null) return best.item

        val client = externalClient ?: return null
        val cacheKey = listOf(norm, cookingMethod.orEmpty(), brand.orEmpty()).joinToString("|")
        synchronized(externalCache) {
            if (cacheKey in externalCache) return externalCache[cacheKey]
        }
        if (!allowExternal()) return null
        val fetched = runCatching { client.search(query, cookingMethod, brand) }.getOrNull()
        if (allowExternal()) {
            synchronized(externalCache) {
                if (externalCache.size >= 64) externalCache.remove(externalCache.keys.first())
                externalCache[cacheKey] = fetched
            }
        }
        return fetched
    }

    private fun collapseLower(text: String): String =
        Normalizer.normalize(text.lowercase(PlannerEngine.locale), Normalizer.Form.NFC)
            .trim()
            .replace(Regex("\\s+"), " ")

    private fun tokenize(text: String): List<String> =
        TOKEN_REGEX.findAll(Normalizer.normalize(text.lowercase(PlannerEngine.locale), Normalizer.Form.NFC))
            .map { it.value }
            .filter { MealPlanning.normalize(it).isNotBlank() }
            .toList()

    private fun tokensCompatible(qOrig: String, qNorm: String, cOrig: String, cNorm: String): Boolean {
        if (qNorm != cNorm) return false
        if (qOrig == cOrig) return true
        // Only allow accent-insensitive match when at least one side has no Vietnamese diacritics.
        return qOrig == qNorm || cOrig == cNorm
    }

    /** Deterministically computes per-serving nutrition for [recipe]. */
    fun computeRecipe(recipe: Recipe): RecipeNutrition {
        val servings = recipe.servings.coerceAtLeast(1)
        var energy = 0.0; var protein = 0.0; var fat = 0.0; var carbs = 0.0; var fiber = 0.0; var sodium = 0.0
        var totalSugar = 0.0; var addedSugar = 0.0; var freeSugar = 0.0
        var knownSugarCount = 0
        val missingSugar = mutableListOf<String>()
        val missingAll = mutableListOf<String>()
        val sourceIds = linkedSetOf<String>()

        recipe.ingredients.forEach { ingredient ->
            val info = findIngredient(ingredient.name)
            if (info == null) {
                missingAll += ingredient.name
                missingSugar += ingredient.name
                return@forEach
            }
            val gramsPerUnit = info.unitGrams[ingredient.unit] ?: if (ingredient.unit == "g") 1.0 else null
            if (gramsPerUnit == null) {
                missingAll += "${ingredient.name} (${ingredient.unit})"
                missingSugar += ingredient.name
                return@forEach
            }
            val factor = (ingredient.amount * gramsPerUnit / 100.0) / servings
            val p = info.per100g
            p.energyKcal?.let { energy += it * factor }
            p.proteinG?.let { protein += it * factor }
            p.fatG?.let { fat += it * factor }
            p.carbsG?.let { carbs += it * factor }
            p.fiberG?.let { fiber += it * factor }
            p.sodiumMg?.let { sodium += it * factor }
            if (p.totalSugarG != null && p.addedSugarG != null && p.freeSugarG != null) {
                totalSugar += p.totalSugarG * factor
                addedSugar += p.addedSugarG * factor
                freeSugar += p.freeSugarG * factor
                knownSugarCount++
            } else {
                missingSugar += ingredient.name
            }
            if (info.sourceId.isNotBlank()) sourceIds += info.sourceId
        }

        val coverage = when {
            missingSugar.isEmpty() && missingAll.isEmpty() -> NutritionCoverage.COMPLETE
            knownSugarCount > 0 -> NutritionCoverage.PARTIAL
            else -> NutritionCoverage.UNKNOWN
        }
        val sources = sourceIds.mapNotNull { dataset.sources[it] }.sortedBy { it.priority }
        return RecipeNutrition(
            recipeId = recipe.id,
            servings = servings,
            energyKcal = round1(energy),
            proteinG = round1(protein),
            fatG = round1(fat),
            carbsG = round1(carbs),
            fiberG = round1(fiber),
            sodiumMg = round1(sodium),
            totalSugarG = if (knownSugarCount > 0) round1(totalSugar) else null,
            addedSugarG = if (knownSugarCount > 0) round1(addedSugar) else null,
            freeSugarG = if (knownSugarCount > 0) round1(freeSugar) else null,
            sugarCoverage = coverage,
            missingSugarIngredients = missingSugar.distinct(),
            missingIngredients = missingAll.distinct(),
            sourcesUsed = sources,
        )
    }

    /** Formats a structured JSON response for the Gemini `lookup_nutrition` read tool. */
    fun lookupJson(
        ingredient: String?,
        cookingMethod: String?,
        brand: String?,
        recipe: Recipe?,
        diet: DietProfile,
        evaluator: DietEvaluator,
    ): JSONObject {
        val result = JSONObject()
            .put("dataset_version", dataset.datasetVersion)
            .put("updated_at", dataset.updatedAt)
            .put("source_priority", JSONArray(dataset.sources.values.sortedBy { it.priority }.map { it.name }))
            .put("who_sugar_note", dataset.sugarCriteria.whoNote)
            .put("app_sugar_criteria", JSONObject()
                .put("max_added_sugar_g_per_serving", dataset.sugarCriteria.appLowAddedSugarGPerServing)
                .put("max_free_sugar_g_per_serving", dataset.sugarCriteria.appLowFreeSugarGPerServing))

        if (recipe != null) {
            val calc = computeRecipe(recipe)
            val assessment = evaluator.assessRecipe(recipe, diet)
            result.put("recipe", JSONObject()
                .put("id", recipe.id)
                .put("name", recipe.name)
                .put("servings", calc.servings)
                .put("cooking_methods", JSONArray(recipe.cookingMethods.sorted()))
                .put("per_serving", JSONObject()
                    .put("energy_kcal", calc.energyKcal)
                    .put("protein_g", calc.proteinG)
                    .put("fat_g", calc.fatG)
                    .put("carbs_g", calc.carbsG)
                    .put("fiber_g", calc.fiberG)
                    .put("sodium_mg", calc.sodiumMg)
                    .put("total_sugar_g", calc.totalSugarG ?: JSONObject.NULL)
                    .put("added_sugar_g", calc.addedSugarG ?: JSONObject.NULL)
                    .put("free_sugar_g", calc.freeSugarG ?: JSONObject.NULL))
                .put("units", JSONObject()
                    .put("energy", "kcal").put("macros", "g").put("sugar", "g").put("sodium", "mg"))
                .put("sugar_coverage", calc.sugarCoverage.name.lowercase())
                .put("missing_sugar_ingredients", JSONArray(calc.missingSugarIngredients))
                .put("missing_ingredients", JSONArray(calc.missingIngredients))
                .put("sources", JSONArray(calc.sourcesUsed.map { JSONObject().put("id", it.id).put("name", it.name) }))
                .put("app_assessment", JSONObject()
                    .put("blocked", assessment.blocked)
                    .put("issues", JSONArray(assessment.issues.map { issue ->
                        JSONObject().put("severity", issue.severity.name.lowercase())
                            .put("category", issue.category.name.lowercase())
                            .put("message", issue.message)
                            .put("detail", issue.detail ?: JSONObject.NULL)
                    }))))
        }

        if (!ingredient.isNullOrBlank()) {
            val item = findIngredient(ingredient, cookingMethod, brand)
            if (item == null) {
                result.put("ingredient_found", false)
                    .put("query", ingredient)
                    .put("missing_fields", JSONArray(listOf("energy_kcal", "protein_g", "fat_g", "carbs_g", "sodium_mg", "total_sugar_g", "added_sugar_g", "free_sugar_g")))
                    .put("note", "Chưa có dữ liệu dinh dưỡng cho nguyên liệu này trong kho hiện tại.")
            } else {
                val src = dataset.sources[item.sourceId]
                val p = item.per100g
                val brandNote = if (!brand.isNullOrBlank() && item.sourceId != "product_label") {
                    "Chưa có số liệu riêng cho nhãn hàng \"$brand\"; số liệu bên dưới là giá trị tham khảo chung."
                } else null
                val methodNote = if (!cookingMethod.isNullOrBlank() && MealPlanning.normalize(cookingMethod) != MealPlanning.normalize(item.cookingState)) {
                    "Số liệu chuẩn là trạng thái ${item.cookingState}; chế biến ($cookingMethod) có thể thay đổi chất béo/nước."
                } else null
                val notes = listOfNotNull(item.note, brandNote, methodNote)
                result.put("ingredient_found", true)
                    .put("ingredient", JSONObject()
                        .put("id", item.id)
                        .put("name", item.name)
                        .put("cooking_state", item.cookingState)
                        .put("allergens", JSONArray(item.allergens.sorted()))
                        .put("allergen_verified", item.allergenVerified)
                        .put("per_100g", JSONObject()
                            .put("energy_kcal", p.energyKcal ?: JSONObject.NULL)
                            .put("protein_g", p.proteinG ?: JSONObject.NULL)
                            .put("fat_g", p.fatG ?: JSONObject.NULL)
                            .put("carbs_g", p.carbsG ?: JSONObject.NULL)
                            .put("fiber_g", p.fiberG ?: JSONObject.NULL)
                            .put("sodium_mg", p.sodiumMg ?: JSONObject.NULL)
                            .put("total_sugar_g", p.totalSugarG ?: JSONObject.NULL)
                            .put("added_sugar_g", p.addedSugarG ?: JSONObject.NULL)
                            .put("free_sugar_g", p.freeSugarG ?: JSONObject.NULL))
                        .put("units", JSONObject().put("basis", "100g").put("energy", "kcal").put("macros", "g").put("sugar", "g").put("sodium", "mg"))
                        .put("source", JSONObject()
                            .put("id", item.sourceId)
                            .put("name", src?.name ?: item.sourceId)
                            .put("ref", item.sourceRef))
                        .put("missing_fields", JSONArray(item.missingFields))
                        .put("notes", JSONArray(notes)))
            }
        }
        return result
    }

    companion object {
        private val TOKEN_REGEX = Regex("[\\p{L}\\p{N}]+")
        private fun round1(value: Double): Double = (value * 10.0).roundToInt() / 10.0

        fun fromAssets(context: Context, allowExternal: () -> Boolean = { true }): NutritionRepository {
            val text = context.assets.open("nutrition.json").bufferedReader().use { it.readText() }
            val client = BuildConfig.USDA_FDC_API_KEY.takeIf { it.isNotBlank() }?.let { UsdaFdcClient(it, allowExternal) }
            return NutritionRepository(parse(text), client, allowExternal)
        }

        /** Pure JVM loader for unit tests using test classpath resources. */
        fun bundled(): NutritionRepository {
            val stream = NutritionRepository::class.java.getResourceAsStream("/nutrition.json")
                ?: return NutritionRepository(emptyDataset())
            return NutritionRepository(parse(stream.bufferedReader().use { it.readText() }))
        }

        fun emptyDataset() = NutritionDataset(1, "empty", "", SugarCriteria(), emptyMap(), emptyList())

        fun parse(json: String): NutritionDataset {
            val root = JSONObject(json)
            val criteriaObj = root.optJSONObject("sugar_criteria") ?: JSONObject()
            val criteria = SugarCriteria(
                appLowAddedSugarGPerServing = criteriaObj.optDouble("app_low_added_sugar_g_per_serving", 2.0),
                appLowFreeSugarGPerServing = criteriaObj.optDouble("app_low_free_sugar_g_per_serving", 5.0),
                whoNote = criteriaObj.optString("who_note", SugarCriteria().whoNote),
            )
            val sourcesObj = root.optJSONObject("sources") ?: JSONObject()
            val sources = sourcesObj.keys().asSequence().associateWith { key ->
                val s = sourcesObj.getJSONObject(key)
                NutritionSource(key, s.getString("name"), s.optString("url", ""), s.optInt("priority", 99))
            }
            val itemsArr = root.optJSONArray("items") ?: JSONArray()
            val items = (0 until itemsArr.length()).map { i ->
                val obj = itemsArr.getJSONObject(i)
                val unitsObj = obj.optJSONObject("unit_grams") ?: JSONObject()
                val unitGrams = unitsObj.keys().asSequence().associateWith { unitsObj.getDouble(it) }
                val per = obj.optJSONObject("per_100g") ?: JSONObject()
                fun optNum(key: String): Double? = if (!per.has(key) || per.isNull(key)) null else per.getDouble(key)
                IngredientNutrition(
                    id = obj.getString("id"),
                    name = obj.getString("name"),
                    aliases = obj.optJSONArray("aliases")?.let { a -> (0 until a.length()).map(a::getString) }.orEmpty(),
                    cookingState = obj.optString("cooking_state", "raw"),
                    unitGrams = unitGrams,
                    allergens = obj.optJSONArray("allergens")?.let { a -> (0 until a.length()).map(a::getString).toSet() }.orEmpty(),
                    allergenVerified = obj.optBoolean("allergen_verified", true),
                    per100g = NutrientPer100g(
                        energyKcal = optNum("energy_kcal"),
                        proteinG = optNum("protein_g"),
                        fatG = optNum("fat_g"),
                        carbsG = optNum("carbs_g"),
                        fiberG = optNum("fiber_g"),
                        sodiumMg = optNum("sodium_mg"),
                        totalSugarG = optNum("total_sugar_g"),
                        addedSugarG = optNum("added_sugar_g"),
                        freeSugarG = optNum("free_sugar_g"),
                    ),
                    sourceId = obj.optString("source_id", ""),
                    sourceRef = obj.optString("source_ref", ""),
                    missingFields = obj.optJSONArray("missing_fields")?.let { a -> (0 until a.length()).map(a::getString) }.orEmpty(),
                    note = if (obj.isNull("note")) null else obj.optString("note").takeIf { it.isNotBlank() },
                )
            }
            return NutritionDataset(
                schemaVersion = root.optInt("schema_version", 1),
                datasetVersion = root.optString("dataset_version", "1.0"),
                updatedAt = root.optString("updated_at", ""),
                sugarCriteria = criteria,
                sources = sources,
                items = items,
            )
        }
    }
}

internal const val MAX_RESPONSE_BYTES = 256 * 1024

internal fun readBoundedUtf8(stream: InputStream, maxBytes: Int = MAX_RESPONSE_BYTES): String {
    require(maxBytes >= 0)
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    val output = ByteArrayOutputStream(minOf(maxBytes, buffer.size))
    var remaining = maxBytes
    while (remaining > 0) {
        val count = stream.read(buffer, 0, minOf(buffer.size, remaining))
        if (count == -1) break
        output.write(buffer, 0, count)
        remaining -= count
    }
    if (remaining == 0 && stream.read() != -1) throw IOException("Nutrition response exceeds $maxBytes bytes")
    return output.toString(Charsets.UTF_8.name())
}

internal fun buildSearchUrl(query: String, cookingMethod: String? = null, brand: String? = null): URL {
    val searchTerm = listOfNotNull(brand?.takeIf { it.isNotBlank() }, query.trim(), cookingMethod?.takeIf { it.isNotBlank() }).joinToString(" ")
    val encoded = URLEncoder.encode(searchTerm, Charsets.UTF_8.name())
    return URL("https://api.nal.usda.gov/fdc/v1/foods/search?query=$encoded&pageSize=1")
}

/** Lightweight stdlib HTTP client for USDA FoodData Central (used only when an API key is configured). */
class UsdaFdcClient(
    private val apiKey: String,
    private val allowExternal: () -> Boolean = { true },
) : ExternalNutritionClient {
    override fun search(query: String, cookingMethod: String?, brand: String?): IngredientNutrition? {
        if (!allowExternal()) return null
        val url = buildSearchUrl(query, cookingMethod, brand)
        require(url.protocol == "https")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = false
            connectTimeout = 4_000
            readTimeout = 4_000
            setRequestProperty("X-Api-Key", apiKey)
        }
        return try {
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.use { readBoundedUtf8(it) }
            val foods = JSONObject(body).optJSONArray("foods") ?: return null
            if (foods.length() == 0) return null
            val first = foods.getJSONObject(0)
            val nutrients = first.optJSONArray("foodNutrients") ?: JSONArray()
            val byNumber = mutableMapOf<String, Double>()
            for (i in 0 until nutrients.length()) {
                val n = nutrients.getJSONObject(i)
                val num = n.optString("nutrientNumber")
                if (num.isNotBlank() && !n.isNull("value")) byNumber[num] = n.getDouble("value")
            }
            val totalSugar = byNumber["269"]
            val addedSugar = byNumber["539"]
            val missing = buildList {
                if (totalSugar == null) add("total_sugar_g")
                if (addedSugar == null) add("added_sugar_g")
                add("free_sugar_g")
            }
            IngredientNutrition(
                id = "usda_${first.optLong("fdcId")}",
                name = first.optString("description", query),
                cookingState = cookingMethod ?: "unspecified",
                unitGrams = mapOf("g" to 1.0),
                allergens = emptySet(),
                allergenVerified = false,
                per100g = NutrientPer100g(
                    energyKcal = byNumber["208"],
                    proteinG = byNumber["203"],
                    fatG = byNumber["204"],
                    carbsG = byNumber["205"],
                    fiberG = byNumber["291"],
                    sodiumMg = byNumber["307"],
                    totalSugarG = totalSugar,
                    addedSugarG = addedSugar,
                    freeSugarG = null,
                ),
                sourceId = "usda_fdc",
                sourceRef = "USDA-FDC:${first.optLong("fdcId")}",
                missingFields = missing,
                note = "Tra cứu trực tiếp từ USDA FoodData Central; chưa xác minh dị ứng và đường tự do.",
            )
        } finally {
            conn.disconnect()
        }
    }
}
