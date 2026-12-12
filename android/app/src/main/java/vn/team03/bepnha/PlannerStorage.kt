package vn.team03.bepnha

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime

class RecipeRepository(context: Context, allowExternal: () -> Boolean = { true }) {
    val nutrition: NutritionRepository = NutritionRepository.fromAssets(context, allowExternal)
    val engine: PlannerEngine = parse(context.assets.open("recipes.json").bufferedReader().use { it.readText() }, nutrition)

    companion object {
        /** Pure parser so JVM tests read the shipped catalog exactly as the app does. */
        fun parse(json: String, nutrition: NutritionRepository = NutritionRepository.bundled()): PlannerEngine {
            val root = JSONObject(json)
            val recipes = root.getJSONArray("recipes").objects().associate { item ->
                val id = item.getString("id")
                id to Recipe(id, item.getString("name"), when (item.getString("kind")) {
                    "main" -> RecipeKind.MAIN
                    "soup" -> RecipeKind.SOUP
                    "veg" -> RecipeKind.VEG
                    "breakfast" -> RecipeKind.BREAKFAST
                    else -> error("Unknown recipe kind for $id")
                }, item.getString("emoji"), item.getInt("minutes"), item.getLong("cost"), item.getString("note"),
                    item.getJSONArray("ingredients").objects().map { ingredient ->
                        Ingredient(ingredient.getString("name"), ingredient.getDouble("amount"),
                            ingredient.getString("unit"), ingredient.getString("group"))
                    }, item.getJSONArray("steps").strings(), item.getString("tip"),
                    item.optJSONArray("tags")?.strings()?.toSet().orEmpty(),
                    item.optJSONArray("allergens")?.strings()?.toSet().orEmpty(),
                    item.optString("sodium", ""),
                    item.optJSONArray("cooking_methods")?.strings()?.filter { it in Recipe.COOKING_METHODS }?.toSet().orEmpty(),
                    item.optInt("servings", 4).coerceAtLeast(1),
                    calories = item.optInt("calories", 0))
            }
            val choices = root.getJSONArray("combinations")
            return PlannerEngine(recipes, (0 until choices.length()).map { choices.getJSONArray(it).strings() },
                root.optJSONArray("breakfasts")?.strings().orEmpty(), nutrition)
        }
    }
}

/** Native persistence; the Android app never reads a web page or browser localStorage. */
class PlannerStorage(
    context: Context,
    private val engine: PlannerEngine,
    private val cipher: StorageCipher = LocalCipher.default(),
) {
    private val preferences = context.getSharedPreferences("bep_nha_planner_v2", Context.MODE_PRIVATE)
    private val welcome = context.getSharedPreferences(WELCOME_PREFS, Context.MODE_PRIVATE)
    @Volatile var unreadableEncryptedState: Boolean = false
        private set

    /**
     * The first-run welcome is shown until the family finishes it. Families who used the app before the welcome existed
     * skip it: that is decided once, on the first launch with this version, because the app saves state as soon as it opens.
     */
    fun welcomeSeen(): Boolean = synchronized(preferences) {
        if (!welcome.contains("seen")) {
            welcome.edit().putBoolean("seen", preferences.contains(STATE) || preferences.contains(STATE_ENC)).commit()
        }
        welcome.getBoolean("seen", false)
    }
    fun markWelcomeSeen(): Boolean = synchronized(preferences) {
        welcome.edit().putBoolean("seen", true).commit()
    }
    /** Atomically marks welcome as seen and persists the initial onboarding state in a single commit. */
    fun markWelcomeSeenAndSaveOnboarding(onboarding: OnboardingState): Boolean = synchronized(preferences) {
        welcome.edit()
            .putBoolean("seen", true)
            .putBoolean(ONBOARDING_INTRO_PENDING, onboarding.introPending)
            .putString(ONBOARDING_SPOTLIGHT_STEP_NAME, onboarding.spotlightStep?.name ?: "")
            .remove(ONBOARDING_SPOTLIGHT_STEP)
            .putStringSet(ONBOARDING_SEEN_HINTS, onboarding.seenHints.mapTo(mutableSetOf()) { it.key })
            .commit()
    }
    fun resetWelcome() = synchronized(preferences) {
        check(
            welcome.edit()
                .putBoolean("seen", false)
                .remove(ONBOARDING_INTRO_PENDING)
                .remove(ONBOARDING_SPOTLIGHT_STEP)
                .remove(ONBOARDING_SPOTLIGHT_STEP_NAME)
                .remove(ONBOARDING_SEEN_HINTS)
                .commit(),
        ) { "Could not reset welcome state" }
    }

    /**
     * Loads local onboarding progress. Existing upgraded users (whose `welcomeSeen()` is already true
     * without onboarding keys) default to skipping Stages 1 & 2 while still seeing Stage 3 hints once.
     */
    fun loadOnboarding(): OnboardingState = synchronized(preferences) {
        val introPending = welcome.getBoolean(ONBOARDING_INTRO_PENDING, false)
        val spotlightStep = if (welcome.contains(ONBOARDING_SPOTLIGHT_STEP_NAME)) {
            SpotlightStep.fromName(welcome.getString(ONBOARDING_SPOTLIGHT_STEP_NAME, null))
        } else {
            SpotlightStep.fromIndex(welcome.getInt(ONBOARDING_SPOTLIGHT_STEP, -1))
        }
        val seenKeys = welcome.getStringSet(ONBOARDING_SEEN_HINTS, emptySet()).orEmpty()
        val seenHints = seenKeys.mapNotNull(FeatureHint::fromKey).toSet()
        OnboardingState(
            introPending = introPending,
            spotlightStep = spotlightStep,
            seenHints = seenHints,
        )
    }

    fun saveOnboarding(onboarding: OnboardingState): Boolean = synchronized(preferences) {
        welcome.edit()
            .putBoolean(ONBOARDING_INTRO_PENDING, onboarding.introPending)
            .putString(ONBOARDING_SPOTLIGHT_STEP_NAME, onboarding.spotlightStep?.name ?: "")
            .remove(ONBOARDING_SPOTLIGHT_STEP)
            .putStringSet(ONBOARDING_SEEN_HINTS, onboarding.seenHints.mapTo(mutableSetOf()) { it.key })
            .commit()
    }

    fun load(today: LocalDate): PlannerState = synchronized(preferences) {
        unreadableEncryptedState = false
        val hasEncryptedState = preferences.contains(STATE_ENC)
        runCatching {
            val legacy = if (hasEncryptedState) null else preferences.getString(STATE, null)
            val json = if (hasEncryptedState) {
                checkNotNull(preferences.getString(STATE_ENC, null)?.let(cipher::decrypt))
            } else legacy ?: "{}"
            plannerStateFrom(JSONObject(json), engine, today).also {
                // Keep the legacy value available if encryption fails during the upgrade.
                if (legacy != null) runCatching { write(legacy) }
            }
        }.getOrElse {
            unreadableEncryptedState = hasEncryptedState
            val security = SecuritySettings(cloudAiEnabled = !unreadableEncryptedState)
            engine.normalizeDate(PlannerState(date = today, security = security), today)
        }
    }

    fun save(state: PlannerState) {
        val root = plannerStateJson(state)
        // Called on the ViewModel's serial IO worker, so confirmed state survives process termination.
        synchronized(preferences) { write(root.toString()) }
    }

    private fun write(json: String) {
        check(preferences.edit().putString(STATE_ENC, cipher.encrypt(json)).remove(STATE).commit()) {
            "Could not save planner state"
        }
        unreadableEncryptedState = false
    }

    fun clearAll() = synchronized(preferences) {
        check(preferences.edit().clear().commit()) { "Could not clear planner state" }
        unreadableEncryptedState = false
    }

    companion object {
        /** Separate from the planner state so clearing a plan never replays the welcome. */
        const val WELCOME_PREFS = "bep_nha_welcome"
        private const val ONBOARDING_INTRO_PENDING = "onboarding_intro_pending"
        private const val ONBOARDING_SPOTLIGHT_STEP = "onboarding_spotlight_step"
        private const val ONBOARDING_SPOTLIGHT_STEP_NAME = "onboarding_spotlight_step_name"
        private const val ONBOARDING_SEEN_HINTS = "onboarding_seen_hints"
        private const val STATE = "state"
        private const val STATE_ENC = "state_enc"
        fun alarmJson(alarms: List<NativeAlarm>): String = JSONArray().apply {
            alarms.forEach { alarm -> put(JSONObject().put("id", alarm.id).put("at", alarm.at)
                .put("title", alarm.title).put("body", alarm.body).put("date", alarm.date.toString())
                .put("meal", alarm.meal.value).put("timer", alarm.timer).put("kind", alarm.kind.value)) }
        }.toString()
    }
}

/**
 * Defensive parse of a stored (or synced) planner payload. Shared by local storage and cloud sync so both validate
 * exactly the same way; keeps empty meals empty rather than inventing a weekly plan.
 */
internal fun plannerStateFrom(root: JSONObject, engine: PlannerEngine, today: LocalDate): PlannerState {
        val profile = root.optJSONObject("profile") ?: JSONObject()
        fun safeTime(key: String, default: String) = runCatching { LocalTime.parse(profile.optString(key, default)) }
            .getOrDefault(LocalTime.parse(default))
        val family = FamilyProfile(profile.optString("name", "Nhà mình").take(35).ifBlank { "Nhà mình" },
            profile.optInt("people", 4).coerceIn(1, 12), safeTime("lunch", "11:30"), safeTime("dinner", "18:30"),
            safeTime("breakfast", "06:30"))
        val plans = root.optJSONObject("plans").stringLists().filter { (key, ids) -> engine.validEntry(key, ids) }
        val selected = runCatching { LocalDate.parse(root.optString("date")) }.getOrDefault(today)
        fun timer(item: JSONObject, fallbackId: Long) = runCatching {
            CookingTimer(item.optLong("id", fallbackId), item.getLong("end"), item.getString("label").take(200),
                LocalDate.parse(item.getString("date")), Meal.from(item.getString("meal")) ?: Meal.DINNER)
        }.getOrNull()
        // Version 0.3 stored a single "timer" object; later versions store a "timers" array.
        val timers = (root.optJSONArray("timers")?.objects()?.mapIndexedNotNull { index, item -> timer(item, index.toLong()) }
            ?: listOfNotNull(root.optJSONObject("timer")?.let { timer(it, 0L) }))
            .distinctBy { it.id }.take(PlannerEngine.MAX_TIMERS)
        val shopMeals = root.optJSONArray("shopMeals")?.strings()?.mapNotNull(Meal::from)?.toSet().orEmpty()
        val shopping = root.optJSONObject("shopping")?.let { item -> ShoppingReminder(item.optBoolean("enabled", false),
            runCatching { LocalTime.parse(item.optString("time", "07:00")) }.getOrDefault(LocalTime.of(7, 0)))
        } ?: ShoppingReminder()
        val voice = root.optJSONObject("voice")?.let { item -> VoiceSettings(VoiceSettings.clean(item.optString("address_as", "bạn")),
            item.optBoolean("read_aloud", true), item.optDouble("rate", 0.85).toFloat().takeIf { it in 0.5f..1.5f } ?: 0.85f,
            VoiceSettings.liveVoice(item.optString("live_voice", VoiceSettings.DEFAULT_LIVE_VOICE)))
        } ?: VoiceSettings()
        val diet = root.optJSONObject("diet")?.let { runCatching { dietFrom(it, engine, today) }.getOrNull() } ?: DietProfile()
        val security = root.optJSONObject("security")?.let { item ->
            val defaults = SecuritySettings()
            SecuritySettings(
                cloudAiEnabled = item.optBoolean("cloud_ai_enabled", defaults.cloudAiEnabled),
                piiRedactionEnabled = item.optBoolean("pii_redaction_enabled", defaults.piiRedactionEnabled),
                appLockEnabled = item.optBoolean("app_lock_enabled", defaults.appLockEnabled),
                screenProtectionEnabled = item.optBoolean("screen_protection_enabled", defaults.screenProtectionEnabled),
            )
        } ?: SecuritySettings()
        val account = accountFrom(root.optJSONObject("account"))
        // Hand-added shopping items; past days are dropped so the store does not grow forever.
        val extras = root.optJSONObject("extras")?.let { json ->
            json.keys().asSequence().mapNotNull { key ->
                val day = runCatching { LocalDate.parse(key.substringBefore('|')) }.getOrNull() ?: return@mapNotNull null
                if (day < today) return@mapNotNull null
                key to json.optJSONArray(key)?.objects().orEmpty().mapNotNull { item ->
                    runCatching { Ingredient(item.getString("name").take(60), item.getDouble("amount"),
                        item.getString("unit").take(20), item.getString("group").take(40)) }.getOrNull()
                }
            }.filter { it.second.isNotEmpty() }.toMap()
        }.orEmpty()
        val simpleMode = root.optBoolean("simple_mode", false)
        return engine.normalizeDate(PlannerState(family, selected, Meal.from(root.optString("meal")) ?: Meal.DINNER, plans,
            root.optJSONObject("checked").stringLists().mapValues { it.value.toSet() },
            root.optJSONObject("done").stringLists().mapValues { it.value.toSet() },
            root.optJSONArray("favorites")?.strings()?.filter { it in engine.recipes }?.toSet().orEmpty(),
            root.optJSONArray("reminders")?.strings()?.toSet().orEmpty(), timers, shopMeals, shopping, voice, diet, extras, security, account, simpleMode), today)
}

/** The stored planner payload; keys double as the cloud sync section names (see [SyncSections]). */
internal fun plannerStateJson(state: PlannerState): JSONObject {
        val profile = state.profile
        return JSONObject().put("profile", JSONObject().put("name", profile.name).put("people", profile.people)
            .put("lunch", profile.lunch.toString()).put("dinner", profile.dinner.toString())
            .put("breakfast", profile.breakfast.toString()))
            .put("date", state.date.toString()).put("meal", state.meal.value)
            .put("plans", jsonLists(state.plans)).put("checked", jsonLists(state.checked)).put("done", jsonLists(state.done))
            .put("favorites", JSONArray(state.favorites.toList())).put("reminders", JSONArray(state.reminders.toList()))
            .put("shopMeals", JSONArray(state.shopMeals.map { it.value }))
            .put("timers", JSONArray().apply {
                state.timers.forEach { timer -> put(JSONObject().put("id", timer.id).put("end", timer.end).put("label", timer.label)
                    .put("date", timer.date.toString()).put("meal", timer.meal.value)) }
            })
            .put("shopping", JSONObject().put("enabled", state.shopping.enabled).put("time", state.shopping.time.toString()))
            .put("voice", JSONObject().put("address_as", state.voice.addressAs).put("read_aloud", state.voice.readAloud)
                .put("rate", state.voice.rate.toDouble()).put("live_voice", state.voice.liveVoice))
            .put("diet", dietJson(state.diet))
            .put("security", JSONObject().put("cloud_ai_enabled", state.security.cloudAiEnabled)
                .put("pii_redaction_enabled", state.security.piiRedactionEnabled)
                .put("app_lock_enabled", state.security.appLockEnabled)
                .put("screen_protection_enabled", state.security.screenProtectionEnabled))
            .put("account", accountJson(state.account))
            .put("simple_mode", state.simpleMode)
            .put("extras", JSONObject().apply {
                state.extras.forEach { (key, items) -> put(key, JSONArray().apply {
                    items.forEach { put(JSONObject().put("name", it.name).put("amount", it.amount).put("unit", it.unit).put("group", it.group)) }
                }) }
            })
}

/** Shared by storage and unit tests. Never added to AssistantGateway snapshots. */
internal fun accountJson(account: AccountProfile): JSONObject = JSONObject()
    .put("mode", account.mode.value)
    .put("uid", account.uid)
    .put("email", account.email)
    .put("display_name", account.displayName)
    .put("email_verified", account.emailVerified)

/** Defensive parse; older state payloads without "account" default to GUEST. */
internal fun accountFrom(json: JSONObject?): AccountProfile {
    if (json == null) return AccountProfile()
    val mode = AuthMode.from(json.optString("mode"))
    val email = json.optString("email", "").trim().take(254)
    if (mode == AuthMode.GUEST || email.isBlank()) return AccountProfile(mode = AuthMode.GUEST)
    return AccountProfile(
        mode = mode,
        uid = json.optString("uid", "").trim().take(128),
        email = email,
        displayName = json.optString("display_name", "").trim().take(80),
        // Payloads written before email accounts existed are Google accounts, which are verified.
        emailVerified = mode != AuthMode.EMAIL || json.optBoolean("email_verified", false),
    )
}

/** Shared by storage and the assistant snapshot. */
internal fun dietJson(diet: DietProfile): JSONObject = JSONObject()
    .put("tags", JSONArray(diet.tags.sorted())).put("allergens", JSONArray(diet.allergens.sorted()))
    .put("avoid", JSONArray(diet.avoid.sorted()))
    .put("max_minutes", diet.maxMinutes ?: JSONObject.NULL).put("max_cost", diet.maxCost ?: JSONObject.NULL)
    .apply {
        if (diet.tagSeverities.isNotEmpty()) {
            val map = JSONObject()
            diet.tagSeverities.toSortedMap().forEach { (k, v) -> map.put(k, v.value) }
            put("tag_severities", map)
        }
        if (diet.customRequirements.isNotEmpty()) {
            put("custom_requirements", JSONArray().apply {
                diet.customRequirements.forEach { req ->
                    put(JSONObject()
                        .put("id", req.id)
                        .put("raw_text", req.rawText)
                        .put("severity", req.severity.value)
                        .put("scope", req.scope.value)
                        .put("meal_key", req.mealKey ?: JSONObject.NULL))
                }
            })
        }
    }

/** Defensive parse: unknown tags, allergens and ingredients are dropped, limits clamped; backward compatible with older schemas. */
internal fun dietFrom(json: JSONObject, engine: PlannerEngine, today: LocalDate? = null): DietProfile {
    val known = engine.recipes.values.flatMap { it.ingredients }.map { it.name }.toSet()
    val severities = json.optJSONObject("tag_severities")?.let { obj ->
        obj.keys().asSequence().filter { it in Recipe.TAGS }.associateWith { key ->
            RequirementSeverity.from(obj.optString(key))
        }
    }.orEmpty()
    val custom = json.optJSONArray("custom_requirements")?.objects()?.mapNotNull { item ->
        val raw = item.optString("raw_text").trim().take(80)
        if (raw.isEmpty()) return@mapNotNull null
        val scope = RequirementScope.from(item.optString("scope"))
        val mealKey = if (item.isNull("meal_key")) null else item.optString("meal_key").takeIf { it.isNotBlank() }
        if (scope == RequirementScope.MEAL_ONLY && today != null && mealKey != null) {
            val day = runCatching { LocalDate.parse(mealKey.substringBefore('|')) }.getOrNull()
            if (day != null && day < today) return@mapNotNull null
        }
        CustomRequirement(
            id = item.optString("id").takeIf { it.isNotBlank() } ?: raw.hashCode().toString(),
            rawText = raw,
            severity = RequirementSeverity.from(item.optString("severity")),
            scope = scope,
            mealKey = if (scope == RequirementScope.MEAL_ONLY) mealKey else null,
        )
    }.orEmpty().distinctBy { "${it.scope}:${it.mealKey}:${MealPlanning.normalize(it.rawText)}" }.take(20)
    return DietProfile(
        tags = json.optJSONArray("tags")?.strings()?.filter { it in Recipe.TAGS }?.toSet().orEmpty(),
        allergens = json.optJSONArray("allergens")?.strings()?.filter { it in Recipe.ALLERGENS }?.toSet().orEmpty(),
        avoid = json.optJSONArray("avoid")?.strings()?.filter { it in known }?.toSet().orEmpty(),
        maxMinutes = if (json.isNull("max_minutes")) null else json.optInt("max_minutes").takeIf { it in 10..240 },
        maxCost = if (json.isNull("max_cost")) null else json.optLong("max_cost").takeIf { it in 1_000..10_000_000 },
        tagSeverities = severities,
        customRequirements = custom,
    )
}

private fun JSONArray.objects() =(0 until length()).map { getJSONObject(it) }
private fun JSONArray.strings() = (0 until length()).map { getString(it) }
private fun JSONObject?.stringLists(): Map<String, List<String>> = this?.let { objectValue ->
    objectValue.keys().asSequence().mapNotNull { key ->
        objectValue.optJSONArray(key)?.let { key to it.strings() }
    }.toMap()
}.orEmpty()
private fun jsonLists(map: Map<String, Collection<String>>) = JSONObject().apply {
    map.forEach { (key, values) -> put(key, JSONArray(values.toList())) }
}
