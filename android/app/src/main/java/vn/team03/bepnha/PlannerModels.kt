package vn.team03.bepnha

import java.time.LocalDate
import java.time.LocalTime

enum class Meal(val value: String, val title: String, val short: String) {
    BREAKFAST("breakfast", "Bữa sáng", "Sáng"), LUNCH("lunch", "Bữa trưa", "Trưa"), DINNER("dinner", "Bữa tối", "Tối");
    /** Lunch and dinner are a Vietnamese rice tray (mặn + canh + rau); breakfast is a single dish. */
    val tray: Boolean get() = this != BREAKFAST
    companion object { fun from(value: String) = entries.firstOrNull { it.value == value } }
}
enum class RecipeKind(val label: String) {
    MAIN("Món mặn"), SOUP("Món canh"), VEG("Món rau"), BREAKFAST("Món sáng");

    companion object {
        val trayKinds = listOf(MAIN, SOUP, VEG)
    }
}
enum class Screen(val title: String) {
    TODAY("Trang chủ"),
    PLAN("Thực đơn"),
    SHOPPING("Đi chợ"),
    PROFILE("Cá nhân"),
    COOK("Nấu cùng tôi"),
    COOK_PLAN("Lịch nấu 2 bếp"),
    ACCOUNT("Tài khoản & Đồng bộ"),
    FAMILY("Thông tin gia đình"),
    DIET("Chế độ ăn & Dị ứng"),
    FAVORITES("Món đã lưu"),
    VOICE("Trợ lý & Giọng nói"),
    REMINDERS("Thông báo & Nhắc nhở"),
    SECURITY("Đăng nhập và bảo mật"),
    DATA("Quản lý dữ liệu"),
    ABOUT("Thông tin & Dinh dưỡng");

    val isTopLevel: Boolean get() = this == TODAY || this == PLAN || this == SHOPPING || this == PROFILE
    val isDetail: Boolean get() = !isTopLevel
}
data class Ingredient(val name: String, val amount: Double, val unit: String, val group: String) {
    val key: String get() = "$name|$unit"
}
data class Recipe(
    val id: String, val name: String, val kind: RecipeKind, val emoji: String,
    val minutes: Int, val cost: Long, val note: String,
    val ingredients: List<Ingredient>, val steps: List<String>, val tip: String,
    /** Diet tags from [TAGS]; empty when the catalog does not say. */
    val tags: Set<String> = emptySet(),
    /** Allergens from [ALLERGENS], including derived ingredients such as fish sauce -> fish and shrimp -> shellfish. */
    val allergens: Set<String> = emptySet(),
    /** Estimated sodium per serving: "low", "mid", "high", or "" when unknown. */
    val sodium: String = "",
    /** Structured cooking methods (e.g., fry, stir_fry, boil, steam, braise, simmer, soup, salad, grill). */
    val cookingMethods: Set<String> = emptySet(),
    /** Base servings the ingredient amounts correspond to (catalog recipes are scaled for 4 people). */
    val servings: Int = 4,
    /** Estimated kcal per serving. */
    val calories: Int = 0,
) {
    companion object {
        val TAGS = setOf("low_salt", "low_sugar", "soft", "low_fat", "vegetarian")
        val ALLERGENS = setOf("shrimp", "shellfish", "fish", "egg", "peanut", "soy", "milk", "sesame", "wheat")
        val SODIUM = setOf("low", "mid", "high")
        val COOKING_METHODS = setOf("fry", "stir_fry", "braise", "boil", "steam", "simmer", "soup", "salad", "grill")
    }
}
data class FamilyProfile(
    val name: String = "Nhà mình", val people: Int = 4,
    val lunch: LocalTime = LocalTime.of(11, 30), val dinner: LocalTime = LocalTime.of(18, 30),
    val breakfast: LocalTime = LocalTime.of(6, 30),
) {
    fun time(meal: Meal) = when (meal) { Meal.BREAKFAST -> breakfast; Meal.LUNCH -> lunch; Meal.DINNER -> dinner }
    fun with(meal: Meal, time: LocalTime) = when (meal) {
        Meal.BREAKFAST -> copy(breakfast = time); Meal.LUNCH -> copy(lunch = time); Meal.DINNER -> copy(dinner = time)
    }
}
/** Daily morning reminder listing what is still missing for that day. */
data class ShoppingReminder(val enabled: Boolean = false, val time: LocalTime = LocalTime.of(7, 0))
/**
 * The family's lasting eating needs, applied to every suggestion and plan.
 * Allergens and [avoid] are always blocking; [tags] follow [tagSeverities] (defaults to PREFER for
 * low_sugar and REQUIRED for others); [customRequirements] may apply to the whole family or one meal.
 */
data class DietProfile(
    val tags: Set<String> = emptySet(),
    val allergens: Set<String> = emptySet(),
    val avoid: Set<String> = emptySet(),
    val maxMinutes: Int? = null,
    /** VND per meal for the family's current number of people. */
    val maxCost: Long? = null,
    val tagSeverities: Map<String, RequirementSeverity> = emptyMap(),
    val customRequirements: List<CustomRequirement> = emptyList(),
) {
    val isEmpty get() = tags.isEmpty() && allergens.isEmpty() && avoid.isEmpty() &&
        maxMinutes == null && maxCost == null && customRequirements.isEmpty()

    fun severityFor(tag: String): RequirementSeverity = tagSeverities[tag] ?: defaultSeverityFor(tag)

    fun allows(recipe: Recipe, evaluator: DietEvaluator = defaultEvaluator, mealKey: String? = null): Boolean =
        !evaluator.assessRecipe(recipe, this, mealKey).blocked

    /** Why [recipe] does not fit or needs review, in specific Vietnamese phrases; empty when it fits cleanly. */
    fun reasons(recipe: Recipe, evaluator: DietEvaluator = defaultEvaluator, mealKey: String? = null): List<String> =
        evaluator.assessRecipe(recipe, this, mealKey).summaryMessages()

    /** "ít muối, mềm dễ nhai; tránh tôm, hành lá; tối đa 30 phút" */
    fun describe(mealKey: String? = null): String = listOfNotNull(
        tags.mapNotNull { tag ->
            val label = TAG_LABELS[tag] ?: return@mapNotNull null
            if (severityFor(tag) == RequirementSeverity.PREFER) "ưu tiên $label" else label
        }.joinToString().ifBlank { null },
        (allergens.mapNotNull(ALLERGEN_LABELS::get) + avoid.map { it.lowercase(PlannerEngine.locale) }).joinToString().ifBlank { null }?.let { "tránh $it" },
        customRequirements.filter { it.appliesTo(mealKey) }.joinToString { req ->
            val prefix = if (req.severity == RequirementSeverity.PREFER) "ưu tiên " else ""
            "$prefix${req.rawText}"
        }.ifBlank { null },
        maxMinutes?.let { "nấu tối đa $it phút" },
        maxCost?.let { "tối đa ${PlannerEngine.money(it)} mỗi bữa" },
    ).joinToString("; ")

    companion object {
        private val defaultEvaluator by lazy { DietEvaluator() }
        val TAG_LABELS = linkedMapOf("low_salt" to "ít muối", "low_sugar" to "ít đường", "soft" to "mềm, dễ nhai",
            "low_fat" to "ít dầu mỡ", "vegetarian" to "ăn chay")
        val ALLERGEN_LABELS = linkedMapOf("shrimp" to "tôm", "shellfish" to "hải sản có vỏ", "fish" to "cá", "egg" to "trứng",
            "peanut" to "đậu phộng", "soy" to "đậu nành", "milk" to "sữa", "sesame" to "mè", "wheat" to "lúa mì")

        fun defaultSeverityFor(tag: String): RequirementSeverity =
            if (tag == "low_sugar") RequirementSeverity.PREFER else RequirementSeverity.REQUIRED
    }
}

/** How the assistant talks: what it calls the user, and whether/how fast it reads replies aloud. */
data class VoiceSettings(
    val addressAs: String = "bạn", val readAloud: Boolean = true, val rate: Float = 0.85f,
    /** Gemini Live prebuilt voice used in "Nấu cùng tôi". */
    val liveVoice: String = DEFAULT_LIVE_VOICE,
) {
    companion object {
        val RATES = listOf(0.7f to "Chậm", 0.85f to "Vừa", 1.0f to "Nhanh")
        const val DEFAULT_LIVE_VOICE = "Kore"
        val LIVE_VOICES = listOf("Kore" to "Kore (nữ)", "Aoede" to "Aoede (nữ)", "Puck" to "Puck (nam)", "Charon" to "Charon (nam)")
        fun clean(addressAs: String) = addressAs.trim().take(20).ifBlank { "bạn" }
        /** A known Live voice name, or the default. */
        fun liveVoice(name: String?) = LIVE_VOICES.firstOrNull { it.first == name }?.first ?: DEFAULT_LIVE_VOICE
    }
}
data class SecuritySettings(
    val cloudAiEnabled: Boolean = true,
    val piiRedactionEnabled: Boolean = true,
    val appLockEnabled: Boolean = false,
    val screenProtectionEnabled: Boolean = false,
)

enum class AuthMode(val value: String) {
    GUEST("guest"),
    GOOGLE("google"),
    /** Email and password through Firebase Auth. */
    EMAIL("email");

    companion object {
        fun from(value: String?) = entries.firstOrNull { it.value == value } ?: GUEST
    }
}

data class AccountProfile(
    val mode: AuthMode = AuthMode.GUEST,
    val uid: String = "",
    val email: String = "",
    val displayName: String = "",
    /** False only for an email account whose address has not been confirmed yet; Google addresses are verified. */
    val emailVerified: Boolean = true,
) {
    val isSignedIn: Boolean get() = mode != AuthMode.GUEST && email.isNotBlank()
    val needsEmailVerification: Boolean get() = mode == AuthMode.EMAIL && isSignedIn && !emailVerified
    val suggestedFamilyName: String get() = displayName.trim().take(35)
}

data class CookingTimer(val id: Long, val end: Long, val label: String, val date: LocalDate, val meal: Meal)
data class PlannerState(
    val profile: FamilyProfile = FamilyProfile(),
    val date: LocalDate, val meal: Meal = Meal.DINNER,
    val plans: Map<String, List<String>> = emptyMap(),
    val checked: Map<String, Set<String>> = emptyMap(),
    val done: Map<String, Set<String>> = emptyMap(),
    val favorites: Set<String> = emptySet(),
    val reminders: Set<String> = emptySet(),
    val timers: List<CookingTimer> = emptyList(),
    /** Meals bought together on the shopping screen; empty follows the selected meal. */
    val shopMeals: Set<Meal> = emptySet(),
    val shopping: ShoppingReminder = ShoppingReminder(),
    val voice: VoiceSettings = VoiceSettings(),
    val diet: DietProfile = DietProfile(),
    /** Items the family added by hand to a day's shopping list, keyed by [PlannerEngine.shopKey]. */
    val extras: Map<String, List<Ingredient>> = emptyMap(),
    val security: SecuritySettings = SecuritySettings(),
    val account: AccountProfile = AccountProfile(),
    /** Elder-friendly simplified UI: larger text/targets, calmer fade motion, hides discovery feed on Home. */
    val simpleMode: Boolean = false,
) {
    val key: String get() = PlannerEngine.key(date, meal)
    val shoppingMeals: Set<Meal> get() = shopMeals.ifEmpty { setOf(meal) }
}
data class CookingTask(
    val key: String, val title: String, val detail: String, val at: Long,
    val minutes: Int = 0, val recipeId: String? = null,
)
data class NativeAlarm(
    val id: String, val at: Long, val title: String, val body: String,
    val date: LocalDate, val meal: Meal, val timer: Boolean = false,
    val kind: AlarmKind = if (timer) AlarmKind.TIMER else AlarmKind.MEAL,
)
/** Mirrors the kinds accepted by ReminderSpec.java. */
enum class AlarmKind(val value: String) { MEAL("meal"), TIMER("timer"), SHOPPING("shopping") }
sealed interface PlannerSheet {
    data class RecipeDetail(val id: String) : PlannerSheet
    data class Swap(val index: Int) : PlannerSheet
    data class AddDish(val date: LocalDate, val meal: Meal) : PlannerSheet
    data class PickMealForRecipe(val recipeId: String) : PlannerSheet
    data object Reminder : PlannerSheet
    data object ConflictReview : PlannerSheet
}

/** One suggested meal built around what is already in the fridge. */
data class TraySuggestion(
    val ids: List<String>,
    val matched: List<String>,
    val missing: List<String>,
    val notices: List<DietIssue> = emptyList(),
)

/** Result of a Fridge search, including why matching dishes were filtered out by the diet profile. */
data class FridgeSuggestionResult(
    val trays: List<TraySuggestion>,
    val hiddenCount: Int = 0,
    val hiddenReasons: List<String> = emptyList(),
)
data class MenuChange(val date: LocalDate, val meal: Meal, val recipeId: String)
data class AssistantAnswer(
    val text: String,
    val recipes: List<String> = emptyList(),
    val trays: List<TraySuggestion> = emptyList(),
    val date: LocalDate? = null,
    val meal: Meal? = null,
    val changes: List<MenuChange> = emptyList(),
    val timerMinutes: Int? = null,
    val timerLabel: String = "",
)
