package vn.team03.bepnha

import java.time.LocalDate
import java.time.LocalTime

enum class AssistantActionType {
    navigate, open_recipe, swap_recipe, set_people, set_meal_time, set_reminder, start_timer, cancel_timer,
    set_ingredient, set_task, set_favorite,
    select_meal, open_sheet, close_assistant, share_shopping_list, add_to_calendar, request_permission, set_family_name,
    set_diet_tag, set_avoid, set_meal_limits, set_custom_requirement, start_cook_along,
}

/**
 * READ runs at once and changes no saved data. LOW is applied at once and can be undone.
 * HIGH is shown as a preview and needs the user's confirmation.
 */
enum class AssistantRisk { READ, LOW, HIGH }

data class AssistantAction(
    val type: AssistantActionType, val date: LocalDate, val meal: Meal,
    val screen: Screen? = null, val recipeId: String? = null, val index: Int? = null,
    val people: Int? = null, val time: LocalTime? = null, val enabled: Boolean? = null,
    val minutes: Int? = null, val label: String? = null, val key: String? = null,
    val option: String? = null, val name: String? = null, val cost: Int? = null,
) {
    val risk: AssistantRisk get() = when (type) {
        AssistantActionType.swap_recipe, AssistantActionType.set_people, AssistantActionType.set_meal_time,
        AssistantActionType.set_family_name, AssistantActionType.set_diet_tag, AssistantActionType.set_avoid,
        AssistantActionType.set_meal_limits, AssistantActionType.set_custom_requirement -> AssistantRisk.HIGH
        AssistantActionType.set_ingredient, AssistantActionType.set_task, AssistantActionType.set_favorite,
        AssistantActionType.start_timer, AssistantActionType.cancel_timer, AssistantActionType.set_reminder -> AssistantRisk.LOW
        else -> AssistantRisk.READ
    }
    val mutates get() = risk != AssistantRisk.READ
    /** Global actions apply to the whole family, not to one meal in the seven-day window. */
    val global get() = type in GLOBAL
    fun targetsSameMealAs(other: AssistantAction) = date == other.date && meal == other.meal

    companion object {
        val GLOBAL = setOf(
            AssistantActionType.set_people, AssistantActionType.set_family_name, AssistantActionType.set_favorite,
            AssistantActionType.cancel_timer, AssistantActionType.close_assistant, AssistantActionType.request_permission,
            AssistantActionType.set_diet_tag, AssistantActionType.set_avoid, AssistantActionType.set_meal_limits,
            AssistantActionType.set_custom_requirement,
        )
        const val MAX_ACTIONS = 48
        val SHEETS = setOf("swap_options", "reminder")
        val PERMISSIONS = setOf("notifications", "exact_alarms")
        val SHOPPING_SCOPES = setOf("meal", "day")
    }
}

/** Pure validation/reducer shared by preview and execution. Never toggles state. */
class AssistantCommands(private val engine: PlannerEngine) {
    private val rules by lazy { MealPlanning(engine.recipes) }

    /** An allergen code ("tôm" → shrimp) or the canonical ingredient names a spoken term means. */
    fun resolveAvoid(term: String): Pair<String?, Set<String>> {
        val plain = MealPlanning.normalize(term)
        DietProfile.ALLERGEN_LABELS.entries.firstOrNull { it.key == term || MealPlanning.normalize(it.value) == plain }?.let { return it.key to emptySet() }
        // Exact names and aliases first; then a general word covers its kinds ("hành" → Hành lá, Hành tím).
        val names = rules.ingredientNames(listOf(term)).ifEmpty {
            engine.recipes.values.flatMap { it.ingredients }.map { it.name }.distinct()
                .filter { plain.isNotEmpty() && MealPlanning.normalize(it).startsWith("$plain ") }.toSet()
        }
        require(names.isNotEmpty()) { "Không có nguyên liệu “$term” trong kho công thức; dùng tên nguyên liệu có trong công thức." }
        return null to names
    }

    /** Replacing a running timer cannot be undone safely, so it needs confirmation. */
    fun risk(state: PlannerState, action: AssistantAction, now: Long): AssistantRisk =
        if (action.type == AssistantActionType.start_timer && state.timers.any {
            it.end > now && it.label == action.label && it.date == action.date && it.meal == action.meal
        }) AssistantRisk.HIGH
        else action.risk

    fun proposal(state: PlannerState, actions: List<AssistantAction>, today: LocalDate, now: Long): AssistantProposal {
        require(actions.size <= AssistantAction.MAX_ACTIONS) { "Đề xuất có quá nhiều thao tác." }
        val slots = actions.filter { it.type == AssistantActionType.swap_recipe }.map { Triple(it.date, it.meal, it.index) }
        require(slots.distinct().size == slots.size) { "Một vị trí món có nhiều thay đổi." }
        var simulated = state
        val effective = mutableListOf<AssistantAction>()
        val descriptions = mutableListOf<String>()
        for (action in actions) {
            val next = apply(simulated, action, today, now)
            if (action.type != AssistantActionType.swap_recipe || next != simulated) {
                effective.add(action)
                descriptions.add(preview(simulated, action, now))
            }
            simulated = next
        }
        return AssistantProposal(state, effective, descriptions,
            effective.any { risk(state, it, now) == AssistantRisk.HIGH })
    }

    fun reviseMenu(previous: AssistantProposal, changes: List<AssistantAction>): List<AssistantAction> {
        val target = changes.firstOrNull() ?: return changes
        if (!changes.all { it.type == AssistantActionType.swap_recipe && it.targetsSameMealAs(target) }) return changes
        val isTargetSwap: (AssistantAction) -> Boolean = {
            it.type == AssistantActionType.swap_recipe && it.targetsSameMealAs(target)
        }
        val insertAt = previous.actions.indexOfFirst(isTargetSwap)
        if (insertAt < 0) return changes
        val replaced = changes.map { it.index }.toSet()
        val mergedMealSwaps = (previous.actions.filter { isTargetSwap(it) && it.index !in replaced } + changes)
            .sortedBy { it.index }
        val result = mutableListOf<AssistantAction>()
        var inserted = false
        previous.actions.forEachIndexed { idx, action ->
            if (idx == insertAt) {
                result += mergedMealSwaps
                inserted = true
            }
            if (!isTargetSwap(action)) result += action
        }
        if (!inserted) result += mergedMealSwaps
        return result
    }

    fun actionsFor(state: PlannerState, suggestion: AssistantMealSuggestion, today: LocalDate): List<AssistantAction> {
        requireDateInWindow(suggestion.date, today)
        val current = engine.menu(state, suggestion.date, suggestion.meal).map { it.id }
        require(engine.validPlan(suggestion.recipeIds, suggestion.meal)) { "Mâm gợi ý có món hoặc nhóm món chưa hợp lệ." }
        val recipes = suggestion.recipeIds.map(engine.recipes::getValue)
        val keys = engine.ingredients(recipes, state.profile.people).map { it.key }.toSet()
        require(suggestion.pantryKeys.isNotEmpty() && suggestion.pantryKeys.all { it in keys }) {
            "Nguyên liệu có sẵn chưa khớp với mâm gợi ý."
        }
        return swapsTo(current, suggestion.recipeIds, suggestion.date, suggestion.meal)
    }

    /** Swap actions that turn [current] (empty, partial, or full) into [target] for one meal; unchanged slots are skipped. */
    fun swapsTo(current: List<String>, target: List<String>, date: LocalDate, meal: Meal): List<AssistantAction> {
        val currentByKind = current.mapNotNull { id -> engine.recipes[id]?.let { it.kind to id } }.toMap()
        return target.mapNotNull { id ->
            val recipe = engine.recipes[id] ?: return@mapNotNull null
            val slot = if (!meal.tray) 0 else RecipeKind.trayKinds.indexOf(recipe.kind)
            if (slot < 0 || currentByKind[recipe.kind] == id) null
            else AssistantAction(AssistantActionType.swap_recipe, date, meal, recipeId = id, index = slot)
        }
    }

    private fun requireDateInWindow(date: LocalDate, today: LocalDate) {
        require(date in today..today.plusDays(6)) { "Ngày $date nằm ngoài thực đơn bảy ngày (từ $today đến ${today.plusDays(6)})." }
    }

    private fun requireMeal(state: PlannerState, date: LocalDate, meal: Meal, today: LocalDate): List<String> {
        requireDateInWindow(date, today)
        val ids = state.plans[PlannerEngine.key(date, meal)].orEmpty()
        require(engine.validPlan(ids, meal)) { "Chưa có thực đơn cho ${meal.title.lowercase(PlannerEngine.locale)} ngày $date." }
        return ids
    }

    fun apply(state: PlannerState, action: AssistantAction, today: LocalDate, now: Long): PlannerState {
        if (!action.global) requireDateInWindow(action.date, today)
        val key = PlannerEngine.key(action.date, action.meal)
        fun flag(set: Set<String>, item: String): Set<String> =
            if (requireNotNull(action.enabled) { "Thiếu trạng thái bật/tắt." }) set + item else set - item
        return when (action.type) {
            AssistantActionType.navigate -> { requireNotNull(action.screen) { "Thiếu màn hình cần mở." }; state }
            AssistantActionType.open_recipe -> { require(action.recipeId in engine.recipes) { "Không có công thức ${action.recipeId}." }; state }
            AssistantActionType.select_meal, AssistantActionType.close_assistant -> state
            AssistantActionType.add_to_calendar, AssistantActionType.start_cook_along -> {
                requireMeal(state, action.date, action.meal, today)
                state
            }
            AssistantActionType.open_sheet -> {
                require(action.option in AssistantAction.SHEETS) { "Sheet phải là swap_options hoặc reminder." }
                if (action.option == "swap_options") {
                    val current = requireMeal(state, action.date, action.meal, today)
                    val idx = requireNotNull(action.index) { "Vị trí món phải là 0, 1 hoặc 2." }
                    val expectedKind = requireNotNull(engine.slotKind(action.meal, idx)) { "Vị trí món phải là 0, 1 hoặc 2." }
                    require(current.any { engine.recipes[it]?.kind == expectedKind }) { "Bữa này chưa có ${expectedKind.label.lowercase(PlannerEngine.locale)} để đổi." }
                }
                state
            }
            AssistantActionType.share_shopping_list -> {
                require(action.option in AssistantAction.SHOPPING_SCOPES) { "Phạm vi danh sách phải là meal hoặc day." }
                state
            }
            AssistantActionType.request_permission -> {
                require(action.option in AssistantAction.PERMISSIONS) { "Quyền phải là notifications hoặc exact_alarms." }
                state
            }
            AssistantActionType.swap_recipe -> {
                val index = requireNotNull(action.index) { "Thiếu vị trí món." }
                val expectedKind = requireNotNull(engine.slotKind(action.meal, index)) { "Vị trí món phải là 0, 1 hoặc 2." }
                val recipe = engine.recipes[action.recipeId]
                requireNotNull(recipe) { "Không có công thức ${action.recipeId} trong kho." }
                require(recipe.kind == expectedKind) { "${recipe.name} là ${recipe.kind.label.lowercase(PlannerEngine.locale)}, không đặt được vào vị trí $index." }
                val existing = engine.menu(state, action.date, action.meal).firstOrNull { it.kind == expectedKind }
                if (existing?.id == recipe.id) return state
                engine.setSlot(state, action.date, action.meal, index, recipe.id)
            }
            AssistantActionType.set_people -> {
                val people = requireNotNull(action.people) { "Thiếu số người." }; require(people in 1..12) { "Số người phải từ 1 đến 12." }
                state.copy(profile = state.profile.copy(people = people), checked = if (people == state.profile.people) state.checked else emptyMap())
            }
            AssistantActionType.set_diet_tag -> {
                val tag = requireNotNull(action.key) { "Thiếu key (tag)." }
                require(tag in Recipe.TAGS) { "Tag phải là một trong ${Recipe.TAGS.joinToString()}." }
                val sev = action.option?.let { opt ->
                    require(opt in setOf("required", "prefer")) { "option của set_diet_tag phải là required hoặc prefer." }
                    RequirementSeverity.from(opt)
                }
                val nextTags = flag(state.diet.tags, tag)
                val nextSevs = when {
                    action.enabled == false -> state.diet.tagSeverities - tag
                    sev != null -> state.diet.tagSeverities + (tag to sev)
                    else -> state.diet.tagSeverities
                }
                state.copy(diet = state.diet.copy(tags = nextTags, tagSeverities = nextSevs))
            }
            AssistantActionType.set_avoid -> {
                val (allergen, names) = resolveAvoid(requireNotNull(action.key) { "Thiếu key (nguyên liệu cần tránh)." })
                state.copy(diet = if (allergen != null) state.diet.copy(allergens = flag(state.diet.allergens, allergen))
                    else state.diet.copy(avoid = names.fold(state.diet.avoid) { set, name -> flag(set, name) }))
            }
            AssistantActionType.set_custom_requirement -> {
                val raw = requireNotNull(action.label) { "Thiếu label (nội dung yêu cầu ăn uống)." }.trim().take(80)
                require(raw.isNotEmpty()) { "Nội dung yêu cầu không được để trống." }
                val enabled = requireNotNull(action.enabled) { "Thiếu trạng thái bật/tắt." }
                val parts = action.option?.split('|').orEmpty()
                val severity = RequirementSeverity.from(parts.getOrNull(0))
                val scope = RequirementScope.from(parts.getOrNull(1))
                if (scope == RequirementScope.MEAL_ONLY) {
                    requireDateInWindow(action.date, today)
                }
                val mealKey = if (scope == RequirementScope.MEAL_ONLY) PlannerEngine.key(action.date, action.meal) else null
                val normRaw = MealPlanning.normalize(raw)
                val existing = state.diet.customRequirements.filterNot {
                    MealPlanning.normalize(it.rawText) == normRaw && it.scope == scope && it.mealKey == mealKey
                }
                val nextList = if (enabled) {
                    require(existing.size < 20) { "Tối đa 20 yêu cầu; hãy bỏ bớt một yêu cầu trước." }
                    existing + CustomRequirement(rawText = raw, severity = severity, scope = scope, mealKey = mealKey)
                } else {
                    state.diet.customRequirements.filterNot { MealPlanning.normalize(it.rawText) == normRaw }
                }
                state.copy(diet = state.diet.copy(customRequirements = nextList))
            }
            AssistantActionType.set_meal_limits -> {
                require(action.minutes != null || action.cost != null) { "set_meal_limits cần minutes hoặc cost (0 để bỏ giới hạn)." }
                action.minutes?.let { require(it == 0 || it in 10..240) { "minutes phải là 0 hoặc từ 10 đến 240." } }
                action.cost?.let { require(it == 0 || it in 1_000..10_000_000) { "cost phải là 0 hoặc từ 1.000 đến 10.000.000." } }
                state.copy(diet = state.diet.copy(
                    maxMinutes = action.minutes?.let { it.takeIf { m -> m > 0 } } ?: state.diet.maxMinutes.takeIf { action.minutes == null },
                    maxCost = action.cost?.let { it.toLong().takeIf { c -> c > 0 } } ?: state.diet.maxCost.takeIf { action.cost == null },
                ))
            }
            AssistantActionType.set_family_name -> {
                val name = requireNotNull(action.name) { "Thiếu tên gia đình." }.trim()
                require(name.isNotEmpty() && name.length <= 35) { "Tên gia đình cần từ 1 đến 35 ký tự." }
                state.copy(profile = state.profile.copy(name = name))
            }
            AssistantActionType.set_meal_time -> {
                val time = requireNotNull(action.time) { "Thiếu giờ ăn." }
                state.copy(profile = state.profile.with(action.meal, time))
            }
            AssistantActionType.set_reminder -> {
                if (action.enabled == true) {
                    val timeline = engine.timeline(state, action.date, action.meal)
                    if (timeline.isNotEmpty()) {
                        require(timeline.first().at > now) { "Giờ chuẩn bị đã qua. Hãy chỉnh giờ ăn trước." }
                    }
                }
                state.copy(reminders = flag(state.reminders, key))
            }
            AssistantActionType.start_timer -> {
                val minutes = requireNotNull(action.minutes) { "Thiếu số phút." }; require(minutes in 1..180) { "Hẹn giờ từ 1 đến 180 phút." }
                val label = requireNotNull(action.label) { "Thiếu tên hẹn giờ." }; require(label.isNotBlank() && label.length <= 200)
                engine.startTimer(state, now, minutes, label, action.date, action.meal)
            }
            AssistantActionType.cancel_timer -> {
                val running = state.timers.filter { it.end > now }
                require(running.size <= 1) { "Đang chạy nhiều đồng hồ. Hãy mở Hẹn giờ và chọn đồng hồ muốn dừng." }
                state.copy(timers = state.timers - running.toSet())
            }
            AssistantActionType.set_ingredient -> {
                requireMeal(state, action.date, action.meal, today)
                val ingredient = requireNotNull(action.key) { "Thiếu key nguyên liệu." }
                require(engine.shoppingIngredients(engine.menu(state, action.date, action.meal), state.profile.people).any { it.key == ingredient }) { "Nguyên liệu không thuộc bữa này." }
                val shop = PlannerEngine.shopKey(action.date)
                val checkedKey = if (shop in state.checked) shop else key
                state.copy(checked = state.checked + (checkedKey to flag(state.checked[checkedKey].orEmpty(), ingredient)))
            }
            AssistantActionType.set_task -> {
                requireMeal(state, action.date, action.meal, today)
                val task = requireNotNull(action.key) { "Thiếu key bước nấu." }
                require(engine.timeline(state, action.date, action.meal).any { it.key == task }) { "Bước nấu không thuộc bữa này." }
                state.copy(done = state.done + (key to flag(state.done[key].orEmpty(), task)))
            }
            AssistantActionType.set_favorite -> {
                val id = requireNotNull(action.recipeId) { "Thiếu món." }; require(id in engine.recipes) { "Không có công thức $id." }
                state.copy(favorites = flag(state.favorites, id))
            }
        }
    }

    /** One short sentence per action, suitable for reading aloud. */
    fun preview(state: PlannerState, a: AssistantAction, now: Long = System.currentTimeMillis()): String {
        val target = "${a.meal.title} · ${PlannerEngine.fullDate(a.date)}"
        val name = engine.recipes[a.recipeId]?.name.orEmpty()
        val flag = if (a.enabled == true) "Bật" else "Tắt"
        val text = when (a.type) {
            AssistantActionType.navigate -> "Mở ${a.screen?.title}"
            AssistantActionType.open_recipe -> "Xem công thức $name"
            AssistantActionType.select_meal -> "Chọn ${a.meal.title.lowercase()}"
            AssistantActionType.open_sheet -> if (a.option == "reminder") "Mở phần nhắc nấu" else "Mở danh sách món có thể thay"
            AssistantActionType.close_assistant -> "Đóng trợ lý"
            AssistantActionType.share_shopping_list -> if (a.option == "day") "Chia sẻ danh sách đi chợ cả ngày" else "Chia sẻ danh sách đi chợ bữa này"
            AssistantActionType.add_to_calendar -> "Thêm lịch nấu vào lịch điện thoại"
            AssistantActionType.start_cook_along -> "Bắt đầu nấu cùng trợ lý, đọc to từng bước"
            AssistantActionType.request_permission -> if (a.option == "exact_alarms") "Mở phần cho phép nhắc đúng giờ" else "Mở phần cho phép thông báo"
            AssistantActionType.swap_recipe -> "${swapLine(state, a)}. Nguyên liệu và lịch nấu sẽ cập nhật."
            AssistantActionType.set_people -> "Đổi khẩu phần từ ${state.profile.people} thành ${a.people} người cho mọi bữa. Dấu đã có trong danh sách đi chợ sẽ được xóa."
            AssistantActionType.set_family_name -> "Đổi tên gia đình thành “${a.name?.trim()}”"
            AssistantActionType.set_diet_tag -> {
                val label = DietProfile.TAG_LABELS[a.key] ?: a.key
                val mode = if (a.option == "prefer" || (a.option == null && a.key != null && DietProfile.defaultSeverityFor(a.key) == RequirementSeverity.PREFER)) "Ưu tiên món" else "Luôn chọn món"
                "${if (a.enabled == true) mode else "Thôi yêu cầu món"} $label cho mọi bữa"
            }
            AssistantActionType.set_avoid -> "${if (a.enabled == true) "Luôn tránh" else "Thôi tránh"} ${a.key?.trim()} trong mọi món"
            AssistantActionType.set_custom_requirement -> {
                val parts = a.option?.split('|').orEmpty()
                val sev = RequirementSeverity.from(parts.getOrNull(0)).label.lowercase(PlannerEngine.locale)
                val scope = if (RequirementScope.from(parts.getOrNull(1)) == RequirementScope.MEAL_ONLY) "cho ${a.meal.title.lowercase(PlannerEngine.locale)} ${PlannerEngine.shortDate(a.date)}" else "cho cả nhà"
                if (a.enabled == true) "Thêm yêu cầu ($sev, $scope): “${a.label?.trim()}”" else "Bỏ yêu cầu “${a.label?.trim()}”"
            }
            AssistantActionType.set_meal_limits -> listOfNotNull(
                a.minutes?.let { if (it == 0) "Bỏ giới hạn thời gian nấu" else "Mỗi bữa nấu tối đa $it phút" },
                a.cost?.let { if (it == 0) "Bỏ giới hạn tiền chợ" else "Mỗi bữa tối đa ${PlannerEngine.money(it.toLong())}" },
            ).joinToString("; ")
            AssistantActionType.set_meal_time -> "Đổi giờ ăn ${a.meal.title.lowercase()} từ ${state.profile.time(a.meal)} thành ${a.time} cho mọi ngày."
            AssistantActionType.set_reminder -> "$flag nhắc chuẩn bị bữa ăn."
            AssistantActionType.start_timer -> "Hẹn ${a.minutes} phút: ${a.label}." + state.timers.firstOrNull { it.end > now && it.label == a.label && it.date == a.date && it.meal == a.meal }
                ?.let { " Đặt lại đồng hồ đang có: ${it.label}." }.orEmpty()
            AssistantActionType.cancel_timer -> "Dừng đồng hồ: ${state.timers.filter { it.end > now }.singleOrNull()?.label ?: "không có"}."
            AssistantActionType.set_ingredient -> "${if (a.enabled == true) "Đánh dấu đã có" else "Bỏ đánh dấu"}: ${a.key?.substringBefore('|')}"
            AssistantActionType.set_task -> "${if (a.enabled == true) "Đánh dấu đã xong" else "Bỏ đánh dấu"}: ${engine.timeline(state, a.date, a.meal).first { it.key == a.key }.title}"
            AssistantActionType.set_favorite -> "${if (a.enabled == true) "Lưu" else "Bỏ lưu"} món $name"
        }
        return if (a.global) text else "$target\n$text"
    }

    /** "Món canh: Canh bí → Canh chua cá" or "Món canh: Thêm Canh chua cá" when the slot was empty. */
    fun swapLine(state: PlannerState, a: AssistantAction): String {
        val index = requireNotNull(a.index)
        val expectedKind = engine.slotKind(a.meal, index)
        val old = engine.menu(state, a.date, a.meal).firstOrNull { it.kind == expectedKind }
        val next = engine.recipes[a.recipeId]
        val kindLabel = old?.kind?.label ?: next?.kind?.label ?: expectedKind?.label.orEmpty()
        return if (old != null) "$kindLabel: ${old.name} → ${next?.name.orEmpty()}"
        else "$kindLabel: Thêm ${next?.name.orEmpty()}"
    }
}
