package vn.team03.bepnha

import org.json.JSONObject
import java.text.Normalizer
import java.time.LocalDate
import java.util.Locale

data class MenuScope(val day: LocalDate? = null, val meal: Meal? = null, val clarification: String? = null)
data class MealOption(val recipeIds: List<String>, val pantryKeys: Set<String>, val missing: List<String>)
data class PantryConstraints(val pantry: Set<String>, val excluded: Set<String>, val only: Boolean, val unknownExclusion: Boolean = false)

/** Deterministic rules shared by cloud tool handling and the local assistant. No network or UI. */
class MealPlanning(private val recipes: Map<String, Recipe>) {
    companion object {
        const val MEAL_QUESTION = "Bạn muốn áp dụng cho bữa nào?"
        const val DISH_QUESTION = "Bạn muốn đổi món mặn, món canh hay món rau?"
        private const val STAPLES = "Gia vị & đồ khô"
        private val WEEK_PLAN_VERB = Regex("""\b(?:len|lap|tao|xep)\s+thuc\s+don\b""")
        private val WEEK_SPAN = Regex("""\b(?:ca\s+tuan|tuan\s+nay|7\s+ngay|(?:mot|1)\s+tuan)\b""")
        private val PLAN_NEGATION_PLAIN = Regex("""\b(?:dung|khoi|khong\s+(?:len|lap|tao|xep|doi|thay|can)|thoi\s+(?:khong|khoi))\b""")
        private val PLAN_NEGATION_ACCENTED = Regex("""(?<!\p{L})(?:đừng|khỏi|không\s+(?:lên|lập|tạo|xếp|đổi|thay|cần)|thôi\s+(?:không|khỏi))(?!\p{L})""")
        private val HOWTO_QUESTION = Regex("""\b(?:the\s+nao|nhu\s+the\s+nao|ra\s+sao|co\s+nen|duoc\s+khong)\b""")
        // Constraints that weekPlanFallback cannot parse into planMeals args; leave those turns to the model.
        private val EXTRA_PLAN_CONSTRAINTS = Regex(
            """\b(?:(?:duoi|toi\s+da|khong\s+qua|tam|khoang)\s*\d+\s*(?:phut|p|k|nghin|ngan|dong|vnd)|""" +
                """ngan\s+sach|tiet\s+kiem|gia\s+re|re|cho\s+\d+\s+nguoi|an\s+(?:nhe|chay|kieng|nhat)|""" +
                """it\s+(?:muoi|duong|dau|mo)|khong\s+(?:chien|xao|dau\s+mo)|mem\s+de\s+nhai|thanh\s+dam|nau\s+nhanh|nhanh\s+gon)\b""",
        )
        // Words that introduce the dish the user wants, on accent-free text ("thành phở bò", "muốn ăn món X").
        private val TARGET_TRIGGER = Regex("""\b(thanh|sang|bang|muon an|muon nau|nau)\s+(?:(?:mot|1)\s+)?(?:mon\s+)?""")
        private val NEGATION_PREFIX = Regex("""\b(?:khong|chua|dung|tranh|ngan|het|bo)\s*$""")
        private val NAU_PREFIX = Regex("""\bnau\s*$""")
        // "nấu mất bao lâu", "nấu lúc mấy giờ": a question about cooking, not a dish name.
        // Avoid bare syllables like "luc" ("bò lúc lắc") or "mat" ("gà nướng mật ong").
        private val QUESTION_WORD = Regex("""(?:^|\b)(?:gi|nao|sao|may|bao lau|bao nhieu|mat bao lau|luc (?:may|nao)|khi nao|the nao|ra sao)\b""")
        // Cooking-question tails cut before "khong" by CLAUSE_STOP ("nấu kịp không?", "nấu mất khoảng 30 phút", "nấu khi về").
        private val TAIL_QUESTION = Regex("""^(?:kip(?:\s+khong|\s*$|[?!.,])|mat\s+(?:bao\s+lau|khoang|tam|\d)|khi\s+\w)""")
        private val MORNING_AFTER =Regex("""^(?:mai|nay|som|mot|hai|ba|thu|chu nhat|ngay|hom|kia|an|nau|nao|gi)\b""")
        // Where the dish name ends: punctuation, particles, time words.
        private val CLAUSE_STOP = Regex(
            """[,.;?!]|\b(?:nhe|nha|di|a|voi|va|nhung|hoac|hay|vi|duoc\s+khong|khong|cho\s+(?:minh|toi|em|anh|chi|nha|do)|""" +
                """(?:giup|ho)\s+(?:minh|toi|em|anh|chi|chau|nha)|(?:sang|toi|trua)\s+(?:nay|mai)|ngay\s+(?:mai|kia|mot)|""" +
                """hom\s+nay|tuan\s+nay|bua\s+(?:sang|trua|toi)|thu\s+(?:hai|ba|tu|bon|nam|sau|bay|[2-7])|chu\s+nhat)\b""",
        )
        // Targets that name no dish: "sang món khác", "nấu gì", "nấu nhanh dưới 45 phút", "nấu tầm 20 phút", "nấu hơi chậm".
        private val GENERIC_TARGET = Regex(
            """^(?:khac|nao|gi|moi|bat\s+ky|tuy|sao|the\s+nao|duoc|het|xong|lai|them|cho|co|an|bang|voi|tu|trong|duoi|tren|it|""" +
                """khong|nhanh|gon|cham|lau|hoi|kem|tam|khoang|kieu|cach|com|de\s+(?:nau|lam|an)|don\s+gian|nhe|chay|kieng|thanh\s+dam|""" +
                """\d+\s*(?:phut|p|mon|bua|nguoi)|(?:man|canh|rau)(?:\s+(?:khac|nao|gi|moi)|$)|""" +
                """(?:cai|thu|do|bua|mon)\s+(?:khac|nao|gi|moi|chay|nhe|nhanh|an))\b""",
        )
        fun normalize(value: String): String = Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace("đ", "d").replace(Regex("\\p{M}+"), "").trim().replace(Regex("\\s+"), " ")
        fun parseDay(value: String): LocalDate = LocalDate.parse(value).also { require(it.toString() == value) }
        private val relative = mapOf("hom nay" to 0L, "ngay mai" to 1L, "mai" to 1L,
            "ngay mai nua" to 2L, "mai nua" to 2L, "ngay kia" to 2L, "ngay mot" to 2L,
            "hom qua" to -1L, "hom kia" to -2L)
        private val datePattern = Regex("""\b(?<relative>${relative.keys.sortedByDescending { it.length }.joinToString("|")})\b|\b(?<iso>\d{4}-\d{2}-\d{2})\b|\b(?<day>\d{1,2})/(?<month>\d{1,2})(?:/(?<year>\d{4}))?(?![\d/])|\b(?<weekday>thu (?:hai|ba|tu|bon|nam|sau|bay|[2-7])|chu nhat)(?<nextweek> tuan sau)?\b""")
        private val mealPattern = Regex("""\b(trưa|trua|tối(?! (?:đa|thiểu)\b)|bua toi|toi(?= (?:nay|mai|ngay|thu)\b)|bữa sáng|bua sang|sáng(?= (?:nay|mai|ngày|thứ)\b)|sang(?= (?:nay|mai|ngay|thu)\b))\b""")
        val menuRequest = Regex("""\b(?:doi (?:mon|mam|canh|rau|sang|lai)|thay (?:mon|canh|rau)|tu lanh|goi y mam|len thuc don|nau gi|muon an|muon nau)\b""")
        val dishReference = Regex("""\b(?:doi|thay) (?:mon|mon an) (?:do|nay)\b""")
        private val followUp = Regex("""^(?:a|y minh la|y toi la|thoi)\b|\b(?:doi sang|doi lai|thay bang|mon do)\b""")
        private val aliases = mapOf(
            "Thịt ba chỉ" to listOf("thịt heo", "thịt lợn", "ba chỉ", "ba rọi", "thịt ba rọi"),
            "Thịt heo bằm" to listOf("thịt heo", "thịt lợn", "thịt bằm", "thịt băm", "thịt heo băm", "thịt heo xay", "thịt lợn xay"),
            "Trứng gà" to listOf("trứng"), "Thịt gà" to listOf("gà"), "Cá basa" to listOf("cá", "cá ba sa"),
            "Đậu hũ" to listOf("đậu phụ", "tàu hũ"), "Thơm" to listOf("dứa", "khóm"),
            "Dưa leo" to listOf("dưa chuột"), "Bí đỏ" to listOf("bí ngô"),
            "Cải xanh" to listOf("cải bẹ xanh"), "Bông cải xanh" to listOf("súp lơ xanh"),
            // Short words such as "bò", "giá" or "nấm" are left out: they collide with "bỏ", "gia đình" and "năm".
            "Thịt nạc" to listOf("thịt heo", "thịt lợn", "nạc vai", "thịt nạc vai"),
            "Sườn non" to listOf("thịt heo", "thịt lợn", "sườn", "sườn heo", "sườn lợn"),
            "Cá thu" to listOf("cá"), "Cá lóc" to listOf("cá", "cá quả"),
            "Cá diêu hồng" to listOf("cá", "cá điêu hồng", "cá rô phi đỏ"),
            "Rau mồng tơi" to listOf("mồng tơi", "mùng tơi", "rau mùng tơi"), "Bí xanh" to listOf("bí đao"),
            "Khổ qua" to listOf("mướp đắng"), "Cải thìa" to listOf("cải chíp"), "Củ cải trắng" to listOf("củ cải"),
            "Bông cải trắng" to listOf("súp lơ trắng"), "Đậu que" to listOf("đậu cô ve"),
            "Giá đỗ" to listOf("giá đậu"), "Rau lang" to listOf("rau khoai lang", "ngọn khoai lang"),
        )
        private val catalogNamesByAlias by lazy {
            aliases.entries.flatMap { (name, variants) -> variants.map { normalize(it) to normalize(name) } }
                .groupBy({ it.first }, { it.second })
        }

        internal fun catalogNamesForAlias(normalized: String): List<String> =
            catalogNamesByAlias[normalized].orEmpty()

        fun isComparison(question: String): Boolean {
            val text = normalize(question)
            return Regex("""\bmam\b""").containsMatchIn(text) && Regex("""\b(?:so sanh|khac|giong)\b""").containsMatchIn(text) &&
                !Regex("""\b(?:doi|thay|tranh|het|khong|chi|ngay|mai|nay|trua|toi)\b""").containsMatchIn(text)
        }
    }

    private val ingredientGroups = recipes.values.flatMap { it.ingredients }.associate { it.name to it.group } + ("Gạo" to STAPLES)
    private val namesByAlias = buildMap<String, Set<String>> {
        ingredientGroups.keys.forEach { name ->
            (listOf(name) + aliases[name].orEmpty()).forEach { alias ->
                val key = normalize(alias)
                put(key, get(key).orEmpty() + name)
            }
        }
    }
    private val ingredientPattern = Regex("\\b(?:${namesByAlias.keys.sortedByDescending { it.length }.joinToString("|", transform = Regex::escape)})\\b")

    fun mentionedDays(question: String, today: LocalDate): Set<LocalDate> = buildSet {
        val original = Normalizer.normalize(question.lowercase(Locale.ROOT), Normalizer.Form.NFC)
        if (Regex("""\bmốt\b""").containsMatchIn(original)) add(today.plusDays(2))
        if (Regex("""\b(?:tối|toi|trưa|trua|sáng|sang) nay\b""").containsMatchIn(original)) add(today)
        datePattern.findAll(normalize(question)).forEach { match ->
            fun part(name: String) = match.groups[name]?.value
            add(when {
                part("relative") != null -> today.plusDays(relative.getValue(part("relative")!!))
                part("iso") != null -> parseDay(part("iso")!!)
                part("weekday") != null -> {
                    val word = part("weekday")!!.removePrefix("thu ")
                    val weekday = word.toIntOrNull()?.minus(2) ?: mapOf("hai" to 0, "ba" to 1, "tu" to 2, "bon" to 2, "nam" to 3, "sau" to 4, "bay" to 5).getOrDefault(word, 6)
                    val offset = weekday - (today.dayOfWeek.value - 1)
                    today.plusDays((if (part("nextweek") != null) offset + 7 else Math.floorMod(offset, 7)).toLong())
                }
                else -> {
                    val day = part("day")!!.toInt(); val month = part("month")!!.toInt()
                    val inWeek = (0L..6L).map(today::plusDays).firstOrNull { it.dayOfMonth == day && it.monthValue == month }
                    if (part("year") == null && inWeek != null) inWeek else LocalDate.of(part("year")?.toInt() ?: today.year, month, day)
                }
            })
        }
    }

    fun mentionedMeals(question: String): Set<String> = buildSet {
        val text = Normalizer.normalize(question.lowercase(Locale.ROOT), Normalizer.Form.NFC)
        mealPattern.findAll(text).forEach { match ->
            val name = normalize(match.value)
            val isVerb = name == "sang" && Regex("""\b(?:doi|chuyen|thay)(?: \w+){0,3}$""").containsMatchIn(normalize(text.substring(0, match.range.first)))
            if (!isVerb) add(when (name) { "trua" -> "lunch"; "toi", "bua toi" -> "dinner"; else -> "breakfast" })
        }
    }

    fun previousQuestion(history: List<AssistantChatMessage>): String {
        val fragments = mutableListOf<String>()
        var i = history.lastIndex
        while (i >= 1) {
            val reply = history[i]; val question = history[i - 1]
            if (question.role != "user" || reply.role != "assistant" || reply.text !in listOf(MEAL_QUESTION, DISH_QUESTION)) break
            fragments.add(0, question.text); i -= 2
        }
        return fragments.joinToString(" ")
    }

    fun scope(question: String, context: JSONObject, previous: String = ""): MenuScope {
        val today = parseDay(context.getString("today"))
        val days: Set<LocalDate>; val meals: Set<String>
        try {
            days = mentionedDays(question, today).ifEmpty { mentionedDays(previous, today) }
            meals = mentionedMeals(question).ifEmpty { mentionedMeals(previous) }
        } catch (_: RuntimeException) { return MenuScope(clarification = "Bạn cho mình ngày hợp lệ trong thực đơn bảy ngày nhé.") }
        if ("breakfast" in meals && context.getJSONArray("meals").let { list ->
                (0 until list.length()).none { list.getJSONObject(it).optString("meal") == "breakfast" }
            }) return MenuScope(clarification = "Thực đơn hiện chưa có bữa sáng. Bạn muốn chọn bữa nào?")
        if (days.size > 1 || meals.size > 1) return MenuScope(clarification = "Bạn muốn chỉnh hoặc gợi ý cho ngày và bữa nào trước?")
        val current = target(context)
        var focus = changeTarget(context, "pending_menu_changes")
        if (focus == null) focus = context.optJSONObject("suggested_meal")?.let(::target)
        if (focus == null && followUp.containsMatchIn(normalize(question))) focus = changeTarget(context, "last_menu_changes")
        val currentRequested = "bua nay" in normalize(question)
        if (currentRequested) focus = current
        val day = days.firstOrNull() ?: focus?.first ?: current.first
        if (day !in today..today.plusDays(6)) return MenuScope(clarification = "Ngày đó nằm ngoài thực đơn bảy ngày. Bạn muốn chọn ngày nào trong tuần đang xem?")
        if (meals.isNotEmpty()) return MenuScope(day, Meal.from(meals.first()))
        if (focus?.first == day) return MenuScope(day, focus.second)
        if (days.isNotEmpty() && day != current.first && !currentRequested) return MenuScope(day, clarification = MEAL_QUESTION)
        return MenuScope(day, current.second)
    }

    private fun target(o: JSONObject) = parseDay(o.getString("date")) to requireNotNull(Meal.from(o.getString("meal")))
    private fun changeTarget(context: JSONObject, key: String): Pair<LocalDate, Meal>? {
        val changes = context.optJSONArray(key) ?: return null
        return (0 until changes.length()).map { target(changes.getJSONObject(it)) }.distinct().singleOrNull()
    }

    fun namedSlots(question: String, command: String): Set<Int> {
        val slot = "(?:mon )?(?:man|canh|rau)"
        val pattern = Regex("""\b(?:$command)\s+($slot(?:(?:, *| va | cung )$slot)*)\b""")
        return pattern.findAll(normalize(question)).flatMap { Regex("""\b(man|canh|rau)\b""").findAll(it.groupValues[1]) }
            .map { mapOf("man" to 0, "canh" to 1, "rau" to 2).getValue(it.value) }.toSet()
    }

    /**
     * "Lên thực đơn cả tuần cho nhà mình": an unambiguous request to plan the whole week from today. Questions, negations,
     * other spans ("3 ngày tới", "tuần sau"), extra constraints, and named meals ("bữa tối tuần này") are left to the model.
     */
    fun isWholeWeekPlanRequest(question: String): Boolean {
        if ('?' in question) return false
        val text = normalize(question)
        val nfc = Normalizer.normalize(question.lowercase(Locale.ROOT), Normalizer.Form.NFC)
        val hasAccents = text != nfc.trim().replace(Regex("\\s+"), " ")
        val negated = if (hasAccents) PLAN_NEGATION_ACCENTED.containsMatchIn(nfc) else PLAN_NEGATION_PLAIN.containsMatchIn(text)
        return WEEK_PLAN_VERB.containsMatchIn(text) && WEEK_SPAN.containsMatchIn(text) &&
            !negated && !HOWTO_QUESTION.containsMatchIn(text) &&
            !EXTRA_PLAN_CONSTRAINTS.containsMatchIn(text) && mentionedMeals(question).isEmpty()
    }

    /**
     * A dish the user asked to change to or eat ("thành phở bò", "sang món phở bò", "muốn ăn bún chả") that is not in
     * the catalog; null when every named dish is in the catalog or the target is generic ("sang món khác", "nấu gì").
     * Only the current message is read, so accepting a suggestion in the next turn is not blocked.
     */
    fun unknownRequestedDish(question: String): String? {
        val text = normalize(question)
        val catalogNames = recipes.values.map { normalize(it.name) }
        for (match in TARGET_TRIGGER.findAll(text)) {
            val trigger = match.groupValues[1]
            val prefix = text.substring(0, match.range.first)
            if (trigger == "bang" && NAU_PREFIX.containsMatchIn(prefix)) continue
            val tail0 = text.substring(match.range.last + 1)
            // Without accents "sáng" (morning: "sáng mai", "bữa sáng") reads like "sang" (to).
            if (trigger == "sang" && (MORNING_AFTER.containsMatchIn(tail0) || Regex("""\bbua\s*$""").containsMatchIn(prefix))) continue
            if (trigger in setOf("muon an", "muon nau", "nau") && NEGATION_PREFIX.containsMatchIn(prefix)) continue
            val tail = text.substring(match.range.last + 1).trim()
            if (tail.isEmpty() || GENERIC_TARGET.containsMatchIn(tail) || TAIL_QUESTION.containsMatchIn(tail)) continue
            val candidate = CLAUSE_STOP.split(tail, limit = 2).first().trim()
            if (candidate.isEmpty() || GENERIC_TARGET.containsMatchIn(candidate) || QUESTION_WORD.containsMatchIn(candidate)) continue
            val inCatalog = catalogNames.any { name ->
                Regex("^${Regex.escape(name)}\\b").containsMatchIn(tail) || Regex("\\b${Regex.escape(candidate)}\\b").containsMatchIn(name)
            } || candidate in namesByAlias || PlannerEngine.searchSynonyms.keys.any { normalize(it) == candidate }
            if (!inCatalog) return candidate
        }
        return null
    }

    fun requestedRecipes(question: String): Map<Int, String> {
        val text = normalize(question)
        if (Regex("""\b(?:hay|hoac)\b""").containsMatchIn(text)) return emptyMap()
        val result = mutableMapOf<Int, String>()
        Regex("""\b(?:sang|thanh|bang|muon an|muon nau)\s+(?:mon\s+)?""").findAll(text).forEach { match ->
            recipes.values.forEach { recipe ->
                if (Regex("^${Regex.escape(normalize(recipe.name))}\\b").containsMatchIn(text.substring(match.range.last + 1))) result[if (recipe.kind == RecipeKind.BREAKFAST) 0 else recipe.kind.ordinal] = recipe.id
            }
        }
        return result
    }

    fun referencedSlot(context: JSONObject, scope: MenuScope): Int? {
        val changes = context.optJSONArray("pending_menu_changes")?.takeIf { it.length() > 0 } ?: context.optJSONArray("last_menu_changes")
        if (changes?.length() == 1) {
            val item = changes.getJSONObject(0)
            if (item.optString("date") == scope.day.toString() && item.optString("meal") == scope.meal?.value && item.optInt("index", -1) in 0..2) return item.getInt("index")
        }
        val recipeId = context.optString("recipe_id")
        val meals = context.optJSONArray("meals") ?: return null
        for (i in 0 until meals.length()) {
            val entry = meals.getJSONObject(i)
            if (entry.optString("date") == scope.day.toString() && entry.optString("meal") == scope.meal?.value) {
                val ids = entry.getJSONArray("recipes")
                return (0 until ids.length()).firstOrNull { ids.getString(it) == recipeId }
            }
        }
        return null
    }

    fun clarification(question: String, history: List<AssistantChatMessage>, context: JSONObject, scope: MenuScope): String? {
        val request = "${previousQuestion(history)} $question"
        if (!menuRequest.containsMatchIn(normalize(request))) return null
        scope.clarification?.let { return it }
        if (!dishReference.containsMatchIn(normalize(request)) || requestedRecipes(request).isNotEmpty()) return null
        if (history.lastOrNull()?.text == DISH_QUESTION && namedSlots("doi $question", "doi").isNotEmpty()) return null
        return if (referencedSlot(context, scope) == null) DISH_QUESTION else null
    }

    fun ingredientNames(terms: List<String>): Set<String> = terms.flatMap { namesByAlias[normalize(it)].orEmpty() }.toSet()
    private fun ingredientSource(message: String): String {
        val original = Normalizer.normalize(message.lowercase(Locale.ROOT), Normalizer.Form.NFC)
            .replace(Regex("""\b(?:tối|tôi)\b"""), "___")
        return normalize(original).replace(Regex("""\b(?:bua toi|toi (?=mai|nay|ngay|thu|mot\b|co\b|con\b|muon\b|vua\b|moi\b))"""), "___ ")
    }
    fun ingredientTerms(messages: List<String>): List<String> = messages.flatMap { ingredientPattern.findAll(ingredientSource(it)).map { match -> match.value }.toList() }.distinct()

    /** Messages are newest first; an exhaustive inventory replaces older contents. */
    fun pantryNames(terms: List<String>, messages: List<String>): Set<String> {
        val remaining = ingredientNames(terms).toMutableSet(); val grounded = mutableSetOf<String>()
        for (message in messages) {
            val text = ingredientSource(message); val availability = mutableMapOf<String, Boolean>()
            ingredientPattern.findAll(text).forEach { mention ->
                val clause = text.substring(0, mention.range.first).split(Regex("""[.;!?]|\bnhung\b""")).last()
                val marker = Regex("""\b(?:khong (?:co|con|dung|an)|tranh|bo qua|het|thieu|co|con|moi mua|mua them)\b""").findAll(clause).lastOrNull()?.value
                val available = marker !in listOf("khong co", "khong con", "khong dung", "khong an", "tranh", "bo qua", "het", "thieu") &&
                    !Regex("""^\s+(?:da )?het\b""").containsMatchIn(text.substring(mention.range.last + 1))
                namesByAlias.getValue(mention.value).forEach { availability[it] = available }
            }
            grounded += remaining.filter { availability[it] == true }
            remaining -= availability.keys
            if (Regex("""\bchi (?:co|con)\b""").containsMatchIn(text)) break
        }
        return grounded
    }

    fun constraints(messages: List<String>): PantryConstraints {
        val pantry = pantryNames(ingredientTerms(messages), messages)
        var only: Boolean? = null; var excluded: Set<String>? = null; var unknown = false
        for (message in messages) {
            val text = normalize(message)
            if (only == null) {
                if (Regex("""\b(?:co the|duoc|chap nhan) mua them\b""").containsMatchIn(text)) only = false
                else if (Regex("""\b(?:chi (?:dung|su dung|nau)|khong mua them)\b""").containsMatchIn(text)) only = true
            }
            if (excluded == null) {
                val clauses = Regex("""\b(?:tranh|khong (?:dung|an)|bo qua|khong co mon chua)\s+([^.;!?]+)""").findAll(text).toList()
                if (clauses.isNotEmpty()) {
                    excluded = clauses.flatMap { ingredientNames(ingredientTerms(listOf(it.groupValues[1]))) }.toSet()
                    unknown = clauses.any { clause ->
                        // Every requested exclusion must be understood, including mixed known/unknown lists.
                        val list = clause.groupValues[1].split(Regex("""\b(?:cho bua|vao bua|toi mai|trua mai|nhe|nha|khong mua them)\b"""), limit = 2).first()
                        list.split(Regex("""\s*(?:,|\bva\b|\bcung\b)\s*""")).filter { it.isNotBlank() }.any { term ->
                            ingredientTerms(listOf(term)).isEmpty() || ingredientPattern.replace(term, "")
                                .replace(Regex("""\b(?:mon|chua|cac|loai|nguyen lieu)\b"""), "").trim().isNotEmpty()
                        }
                    }
                }
            }
        }
        return PantryConstraints(pantry, excluded.orEmpty(), only ?: false, unknown)
    }

    fun rankMeals(
        pantry: Set<String>, excluded: Set<String>, allowed: (Recipe) -> Boolean = { true },
        meal: Meal = Meal.DINNER, fits: (List<Recipe>) -> Boolean = { true },
        penalty: (List<Recipe>) -> Int = { 0 },
    ): List<MealOption> {
        data class Ranked(
            val freshCovered: Int, val covered: Int, val penalty: Int, val freshMissing: Int, val missing: Int,
            val ids: String, val option: MealOption,
        )
        val groups = recipes.values.filter(allowed).groupBy { it.kind }
        val menus = if (meal.tray) sequence {
            for (main in groups[RecipeKind.MAIN].orEmpty())
                for (soup in groups[RecipeKind.SOUP].orEmpty())
                    for (veg in groups[RecipeKind.VEG].orEmpty()) yield(listOf(main, soup, veg))
        } else groups[RecipeKind.BREAKFAST].orEmpty().asSequence().map(::listOf)
        val ranked = mutableListOf<Ranked>()
        val rice = listOf(Ingredient("Gạo", 0.0, "g", STAPLES)).takeIf { meal.tray }.orEmpty()
        val missingOrder = compareBy<String> { ingredientGroups[it] == STAPLES }.thenBy { it }
        for (menu in menus.filter(fits)) {
            val ingredients = menu.flatMap { it.ingredients } + rice
            val names = ingredients.map { it.name }.toSet()
            val available = pantry intersect names
            if (available.isEmpty() || (excluded intersect names).isNotEmpty()) continue
            val missing = names - pantry
            val option = MealOption(menu.map { it.id }, ingredients.filter { it.name in pantry }.map { it.key }.toSortedSet(),
                missing.sortedWith(missingOrder))
            ranked += Ranked(available.count { ingredientGroups[it] != STAPLES }, available.size,
                penalty(menu),
                missing.count { ingredientGroups[it] != STAPLES }, missing.size, option.recipeIds.joinToString("|"), option)
        }
        return ranked.sortedWith(compareByDescending<Ranked> { it.freshCovered }.thenByDescending { it.covered }
            .thenBy { it.penalty }.thenBy { it.freshMissing }.thenBy { it.missing }.thenBy { it.ids }).map { it.option }
    }
}
