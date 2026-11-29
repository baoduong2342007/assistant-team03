package vn.team03.bepnha

/**
 * Actions in a chat reply that leave the chat or cover it with a sheet. Run at once, they would hide the
 * reply before it is read, so they are offered as buttons under it instead, unless the user's own message
 * plainly asked for that screen ("mở thực đơn", "bắt đầu nấu", "đóng trợ lý").
 */
object AssistantLinks {
    private val LEAVING = setOf(
        AssistantActionType.navigate, AssistantActionType.open_recipe, AssistantActionType.open_sheet,
        AssistantActionType.close_assistant, AssistantActionType.start_cook_along,
    )

    fun leavesChat(action: AssistantAction) = action.type in LEAVING

    /** True when [prompt] (the user's message) asked for exactly what [action] opens. */
    fun requested(prompt: String, action: AssistantAction, recipeName: String? = null): Boolean {
        val words = PlannerEngine.words(prompt)
        fun has(pattern: String) = Regex("(?:^| )(?:$pattern)(?: |$)").containsMatchIn(words)
        return when (action.type) {
            AssistantActionType.navigate -> {
                val target = SCREEN_WORDS[action.screen] ?: return false
                has("(?:$OPEN)(?: (?:$PLACE))? (?:$target)")
            }
            AssistantActionType.start_cook_along -> has(COOK_ALONG)
            AssistantActionType.close_assistant -> has(CLOSE)
            AssistantActionType.open_recipe -> has("(?:mo|xem) (?:cong thuc|cach nau)") ||
                (recipeName != null && has("(?:mo|xem)(?: cong thuc| mon)? ${Regex.escape(PlannerEngine.words(recipeName))}"))
            AssistantActionType.open_sheet -> if (action.option == "reminder") has("(?:mo|xem) (?:phan |muc )?nhac")
                else has("(?:mo|xem) (?:danh sach |cac )?mon (?:co the |de )?thay")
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

    // Words are accent-free ("mở" → "mo"). Short words that also mean something else ("tôi", "về", "sáng",
    // "vào") are left out so "tôi đi chợ mua gì", "hỏi về thực đơn" or "vào bếp lúc mấy giờ" are not requests.
    private const val OPEN = "mo|mo ra|chuyen sang|chuyen qua|chuyen toi|chuyen den|qua|di toi|di den"
    private const val PLACE = "man hinh|trang|tab|muc|phan|danh sach"
    private const val COOK_ALONG = "bat dau nau|nau cung|doc tung buoc|huong dan tung buoc|che do nau"
    private const val CLOSE = "dong tro ly|tat tro ly|thoat tro ly|dong chat|dong lai|thoat ra"
    private val SCREEN_WORDS = mapOf(
        Screen.TODAY to "hom nay|trang chu|man hinh chinh",
        Screen.PLAN to "thuc don|ke hoach",
        Screen.SHOPPING to "di cho|mua",
        Screen.COOK to "vao bep|bep",
        Screen.FAMILY to "gia dinh|ho so",
        Screen.FAVORITES to "mon da luu|mon yeu thich|yeu thich",
    )
}
