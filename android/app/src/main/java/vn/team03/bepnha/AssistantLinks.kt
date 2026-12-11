package vn.team03.bepnha

import java.text.Normalizer

/**
 * Actions in a chat reply that leave the chat or cover it with a sheet. Run at once, they would hide the
 * reply before it is read, so they are offered as buttons under it instead, unless the user's own message
 * plainly asked for that screen ("mở thực đơn", "bắt đầu nấu", "đóng trợ lý").
 *
 * When unsure, the answer is "not requested": a button costs one tap, a wrong jump hides the reply.
 */
object AssistantLinks {
    private val LEAVING = setOf(
        AssistantActionType.navigate, AssistantActionType.open_recipe, AssistantActionType.open_sheet,
        AssistantActionType.close_assistant, AssistantActionType.start_cook_along,
    )

    fun leavesChat(action: AssistantAction) = action.type in LEAVING

    /** True when [prompt] (the user's message) asked for exactly what [action] opens. */
    fun requested(prompt: String, action: AssistantAction, recipeName: String? = null): Boolean {
        val text = Prompt(prompt)
        // A question ("mấy giờ bắt đầu nấu?", "thực đơn nào hợp?") wants an answer, not a screen.
        if (text.question) return false
        return when (action.type) {
            AssistantActionType.navigate -> {
                val targets = SCREENS[action.screen] ?: return false
                text.has("${text.any(OPEN)}(?: ${text.any(PLACE)})? ${text.any(targets)}")
            }
            AssistantActionType.start_cook_along -> text.has(text.any(COOK_ALONG))
            AssistantActionType.close_assistant -> text.has(text.any(CLOSE))
            AssistantActionType.open_recipe -> text.has("${text.any(SHOW)} ${text.any(listOf("công thức", "cách nấu"))}") ||
                (recipeName != null && text.has("${text.any(SHOW)}(?: ${text.any(listOf("công thức", "món"))})? ${text.phrase(recipeName)}"))
            AssistantActionType.open_sheet -> if (action.option == "reminder") {
                text.has("${text.any(SHOW)}(?: ${text.any(listOf("phần", "mục"))})? ${text.phrase("nhắc")}")
            } else {
                text.has("${text.any(SHOW)}(?: ${text.any(listOf("danh sách", "các"))})? ${text.phrase("món")}" +
                    "(?: ${text.any(listOf("có thể", "để"))})? ${text.phrase("thay")}")
            }
            else -> false
        }
    }

    /** Button text; null for open_recipe, whose recipe already has its own "Xem …" button. */
    fun label(action: AssistantAction): String? = when (action.type) {
        AssistantActionType.navigate -> action.screen?.let { "Mở ${it.title}" }
        AssistantActionType.open_sheet -> if (action.option == "reminder") "Mở phần nhắc nấu" else "Xem món có thể thay"
        AssistantActionType.close_assistant -> "Đóng trợ lý"
        AssistantActionType.start_cook_along -> "Nấu cùng tôi"
        else -> null
    }

    /**
     * The user's words, compared with accents when they typed accents: without them "mở" (open) reads
     * like "mỡ" (fat) and "qua" (go to) like "quá" (too). Unaccented messages are compared unaccented.
     */
    private class Prompt(prompt: String) {
        private val accented = PlannerEngine.normalize(prompt) != prompt.lowercase(PlannerEngine.locale)
        private val plain = PlannerEngine.words(prompt)
        // "hôm qua" (yesterday) is never "qua" (go to); keep clause breaks (comma/period/semicolon) separate for negation checks.
        private val clauses = prompt.split(CLAUSE_SPLIT).map { clause ->
            " ${form(clause)} ".replace(" ${form("hôm qua")} ", " ")
        }
        val question = '?' in prompt || QUESTION.any { Regex("(?:^| )$it(?: |$)").containsMatchIn(plain) }

        fun form(text: String): String = if (!accented) PlannerEngine.words(text)
            else Normalizer.normalize(text.lowercase(PlannerEngine.locale), Normalizer.Form.NFC).replace(NON_WORD, " ").trim()
        fun phrase(text: String) = Regex.escape(form(text))
        fun any(phrases: List<String>) = phrases.joinToString("|", "(?:", ")") { phrase(it) }
        fun has(pattern: String): Boolean {
            val regex = Regex(" (?:$pattern) ")
            val negation = if (accented) NEGATION_BEFORE_ACCENTED else NEGATION_BEFORE_PLAIN
            return clauses.any { clause ->
                regex.findAll(clause).any { match ->
                    val before = clause.substring(0, match.range.first).trim()
                    !negation.containsMatchIn(before)
                }
            }
        }
    }

    private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")
    private val CLAUSE_SPLIT = Regex("[,.;!?]+")
    private val NEGATION_BEFORE_PLAIN = Regex("""(?:^| )(?:dung|khoi|khong|thoi)(?: [a-z0-9]+){0,2}$""")
    private val NEGATION_BEFORE_ACCENTED = Regex("""(?:^| )(?:đừng|khỏi|không|thôi)(?: [\p{L}\p{N}]+){0,2}$""")
    // Short words that also mean something else ("tôi", "về", "sáng", "vào") are not verbs here, so
    // "tôi đi chợ mua gì", "hỏi về thực đơn" or "vào bếp lúc mấy giờ" are not requests.
    private val OPEN = listOf("mở", "mở ra", "chuyển sang", "chuyển qua", "chuyển tới", "chuyển đến", "qua", "đi tới", "đi đến")
    private val SHOW = listOf("mở", "xem")
    private val PLACE = listOf("màn hình", "trang", "tab", "mục", "phần", "danh sách")
    private val COOK_ALONG = listOf("bắt đầu nấu", "nấu cùng tôi", "nấu cùng mình", "chế độ nấu cùng", "đọc từng bước", "hướng dẫn từng bước")
    private val CLOSE = listOf("đóng trợ lý", "tắt trợ lý", "thoát trợ lý", "đóng chat", "đóng lại", "thoát ra")
    /** Accent-free question words; checked on unaccented words, so a homonym only ever makes a button. */
    private val QUESTION = listOf("gi", "nao", "sao", "may", "khong", "chua", "bao gio", "bao lau", "khi nao", "luc nao", "the nao", "o dau")
    // Plain "mua", "bếp" and "hôm nay" are too common in questions to mean a screen on their own.
    private val SCREENS = mapOf(
        Screen.TODAY to listOf("trang chủ", "màn hình chính", "màn hình hôm nay", "trang hôm nay", "tab hôm nay"),
        Screen.PLAN to listOf("thực đơn", "kế hoạch"),
        Screen.SHOPPING to listOf("đi chợ", "danh sách mua"),
        Screen.PROFILE to listOf("cá nhân", "cài đặt"),
        Screen.COOK to listOf("vào bếp", "nhà bếp", "nấu cùng tôi"),
        Screen.FAMILY to listOf("gia đình", "hồ sơ"),
        Screen.DIET to listOf("chế độ ăn", "dị ứng"),
        Screen.FAVORITES to listOf("món đã lưu", "món yêu thích", "yêu thích"),
        Screen.REMINDERS to listOf("nhắc nấu", "thông báo", "nhắc nhở"),
    )
}
