@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package vn.team03.bepnha

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.time.LocalDate
import java.time.LocalTime

@Composable private fun SheetTitle(title: String, vm: PlannerViewModel) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
        FilledTonalIconButton(onClick = { vm.dismissSheet() }) { Icon(Icons.Outlined.Close, "Đóng") }
    }
}

@Composable fun RecipeSheet(vm: PlannerViewModel, id: String, actions: NativeActions) {
    val recipe = vm.engine.recipes[id] ?: return
    val people = vm.state.profile.people
    val assessment = vm.assessRecipe(recipe)
    val nutrition = remember(recipe.id) { vm.recipeNutrition(recipe) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        SheetTitle("Công thức", vm)
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Surface(color = KitchenSoft, contentColor = KitchenGreen, shape = MaterialTheme.shapes.large) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        RecipePortrait(recipe, 82.dp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            RecipeKindLabel(recipe.kind)
                            Text(recipe.name, style = MaterialTheme.typography.headlineSmall)
                            Text("${recipe.minutes} phút · ${PlannerEngine.caloriesLabel(recipe.calories)}/người · $people người", style = MaterialTheme.typography.bodyMedium, color = KitchenMuted)
                        }
                    }
                    Text(recipe.note, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (assessment.hasAnyNotice) {
                DishAssessmentBadges(assessment)
            }
            KitchenCard {
                KitchenSection("Ước tính dinh dưỡng / 1 khẩu phần")
                Text(
                    "Năng lượng: ${nutrition.energyKcal} kcal · Đạm: ${nutrition.proteinG} g · Béo: ${nutrition.fatG} g · Tinh bột: ${nutrition.carbsG} g · Natri: ${nutrition.sodiumMg} mg",
                    style = MaterialTheme.typography.bodyMedium,
                )
                val sugarLine = when (nutrition.sugarCoverage) {
                    NutritionCoverage.COMPLETE ->
                        "Đường tổng: ${nutrition.totalSugarG} g · Đường bổ sung: ${nutrition.addedSugarG} g · Đường tự do: ${nutrition.freeSugarG} g"
                    NutritionCoverage.PARTIAL ->
                        "Đường (ước tính phần đã biết): tổng ${nutrition.totalSugarG} g, bổ sung ${nutrition.addedSugarG} g. Chưa đủ số liệu đường từ: ${nutrition.missingSugarIngredients.joinToString { it.lowercase(PlannerEngine.locale) }}."
                    NutritionCoverage.UNKNOWN ->
                        "Chưa có số liệu đường theo khẩu phần."
                }
                Text(sugarLine, style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
                if (nutrition.sourcesUsed.isNotEmpty()) {
                    Text(
                        "Nguồn: ${nutrition.sourcesUsed.joinToString("; ") { it.name }} (bản ${vm.engine.nutrition.datasetVersion}). Chỉ mang tính tham khảo, không thay thế tư vấn bác sĩ.",
                        style = MaterialTheme.typography.bodySmall,
                        color = KitchenMuted,
                    )
                }
            }
            KitchenCard {
                KitchenSection("Chuẩn bị nguyên liệu")
                recipe.ingredients.forEachIndexed { index, item ->
                    if (index > 0) HorizontalDivider(color = KitchenLine)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(item.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Text("${PlannerEngine.quantity(item.amount * people / 4.0)} ${item.unit}",
                            style = MaterialTheme.typography.labelLarge, color = KitchenGreen)
                    }
                }
            }
            KitchenSection("Cách nấu từng bước")
            recipe.steps.forEachIndexed { index, step ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(shape = MaterialTheme.shapes.small, color = KitchenPeach, contentColor = KitchenTerracotta) {
                        Text("${index + 1}", Modifier.padding(horizontal = 10.dp, vertical = 5.dp), style = MaterialTheme.typography.labelLarge)
                    }
                    Text(step, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                }
            }
            Surface(color = KitchenSoft, shape = MaterialTheme.shapes.medium) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Mẹo nấu", style = MaterialTheme.typography.titleMedium, color = KitchenGreen)
                    Text(recipe.tip, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Thời gian là gợi ý. Bạn cần kiểm tra độ chín thực tế trước khi dùng.", style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
            KitchenActions(
                first = { modifier ->
                    KitchenButton(onClick = { vm.startCookAlongRecipe(recipe.id) }, modifier = modifier.testTag("recipe-cook-along")) {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Nấu cùng tôi")
                    }
                },
                second = { modifier ->
                    KitchenOutlinedButton(
                        onClick = { vm.openPickMealForRecipe(recipe.id) },
                        modifier = modifier.testTag("recipe-add-to-plan"),
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Thêm thực đơn")
                    }
                },
            )
            TextButton(
                onClick = {
                    vm.startTimer(recipe.minutes, recipe.name)
                    if (!vm.notifications) actions.notifications()
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).testTag("recipe-start-timer"),
            ) {
                KitchenIcon(KitchenGlyph.CLOCK, Modifier.size(16.dp), KitchenGreen)
                Spacer(Modifier.width(6.dp))
                Text("Hẹn giờ ${recipe.minutes} phút")
            }
        }
    }
}

@Composable fun SwapSheet(vm: PlannerViewModel, index: Int) {
    val motion = rememberMotionEnabled()
    val current = remember(index, vm.state.key, vm.state.plans) { vm.menu.getOrNull(index) } ?: return
    var pendingOverride by remember { mutableStateOf<Pair<Recipe, RecipeAssessment>?>(null) }
    var favOnly by rememberSaveable { mutableStateOf(false) }
    val evaluated = remember(current.id, vm.state.diet, vm.state.key, vm.state.favorites, favOnly) {
        vm.engine.recipes.values
            .filter { it.kind == current.kind && it.id != current.id && (!favOnly || it.id in vm.state.favorites) }
            .map { it to vm.assessRecipe(it) }
    }
    val fitting = remember(evaluated) {
        evaluated.filter { !it.second.blocked && it.second.nonSeasoningUnverified.isEmpty() }
            .sortedWith(compareBy<Pair<Recipe, RecipeAssessment>> { it.second.preferencePenalty }.thenBy { it.first.minutes }.thenBy { it.first.name })
    }
    val unverified = remember(evaluated) {
        evaluated.filter { !it.second.blocked && it.second.nonSeasoningUnverified.isNotEmpty() }
            .sortedWith(compareBy<Pair<Recipe, RecipeAssessment>> { it.second.preferencePenalty }.thenBy { it.first.minutes }.thenBy { it.first.name })
    }
    val conflicted = remember(evaluated) {
        evaluated.filter { it.second.blocked }
            .sortedWith(compareBy<Pair<Recipe, RecipeAssessment>> { it.first.minutes }.thenBy { it.first.name })
    }

    pendingOverride?.let { (recipe, assessment) ->
        ConflictSwapConfirmDialog(
            recipe = recipe,
            assessment = assessment,
            onDismiss = { pendingOverride = null },
            onConfirmOverride = {
                pendingOverride = null
                vm.swap(index, recipe.id, allowConflictOverride = true)
            },
        )
    }

    @Composable fun SwapOptionCard(recipe: Recipe, assessment: RecipeAssessment, modifier: Modifier = Modifier) {
        val interaction = remember { MutableInteractionSource() }
        OutlinedCard(
            onClick = {
                if (assessment.blocked) pendingOverride = recipe to assessment
                else vm.swap(index, recipe.id)
            },
            interactionSource = interaction,
            modifier = modifier.fillMaxWidth().pressCompression(interaction).testTag("choose-${recipe.id}"),
            shape = MaterialTheme.shapes.large,
            border = BorderStroke(1.dp, if (assessment.blocked) DietConflictInk.copy(alpha = 0.45f) else KitchenLine),
            colors = CardDefaults.outlinedCardColors(containerColor = KitchenSurface),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    RecipePortrait(recipe, 60.dp)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(recipe.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${recipe.minutes} phút · ${PlannerEngine.caloriesLabel(recipe.calories)}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = KitchenMuted,
                        )
                    }
                    Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, Modifier.size(18.dp),
                        tint = if (assessment.blocked) DietConflictInk else KitchenGreen)
                }
                if (assessment.hasOnlySeasoningNotices) {
                    val seasoningNote = remember(recipe.id) {
                        vm.recipeNutrition(recipe).missingSugarIngredients
                            .joinToString("/") { it.lowercase(PlannerEngine.locale) }
                            .ifBlank { "gia vị" }
                    }
                    Text(
                        "Kiểm tra nhãn $seasoningNote",
                        style = MaterialTheme.typography.bodySmall,
                        color = KitchenMuted,
                        modifier = Modifier.testTag("diet-issue-unverified"),
                    )
                } else if (assessment.hasAnyNotice) {
                    DishAssessmentBadges(assessment)
                }
            }
        }
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        SheetTitle("Đổi món", vm)
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).testTag("swap-list"),
            contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Chọn món thay cho ${current.name.lowercase(PlannerEngine.locale)}. Danh sách đi chợ và lịch nấu sẽ tự cập nhật.", color = KitchenMuted)
                    FilterChip(
                        selected = favOnly,
                        onClick = { favOnly = !favOnly },
                        label = { Text("Đã lưu") },
                        leadingIcon = { Icon(if (favOnly) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder, null, Modifier.size(16.dp)) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = KitchenPeach,
                            selectedLabelColor = KitchenTerracotta,
                            selectedLeadingIconColor = KitchenTerracotta,
                            containerColor = Color.White,
                        ),
                        modifier = Modifier.testTag("swap-filter-favorites"),
                    )
                }
            }
            if (fitting.isEmpty() && unverified.isEmpty() && conflicted.isEmpty()) {
                item("empty") {
                    Text(
                        if (favOnly) "Chưa có món đã lưu nào thuộc nhóm ${current.kind.label.lowercase(PlannerEngine.locale)}."
                        else "Chưa có món thay thế phù hợp.",
                        color = KitchenMuted,
                    )
                }
            }
            if (fitting.isNotEmpty() && (unverified.isNotEmpty() || conflicted.isNotEmpty())) {
                item(key = "sec-fit") { Text("Phù hợp với gia đình", style = MaterialTheme.typography.labelLarge, color = KitchenGreen) }
            }
            items(fitting, key = { it.first.id }) { (recipe, assessment) ->
                SwapOptionCard(recipe, assessment, kitchenItemModifier(motion))
            }
            if (unverified.isNotEmpty()) {
                item(key = "sec-unverified") { Text("Chưa đủ dữ liệu kiểm tra", style = MaterialTheme.typography.labelLarge, color = KitchenMuted) }
                items(unverified, key = { it.first.id }) { (recipe, assessment) ->
                    SwapOptionCard(recipe, assessment, kitchenItemModifier(motion))
                }
            }
            if (conflicted.isNotEmpty()) {
                item(key = "sec-conflict") { Text("Không phù hợp / Xung đột hồ sơ", style = MaterialTheme.typography.labelLarge, color = DietConflictInk) }
                items(conflicted, key = { it.first.id }) { (recipe, assessment) ->
                    SwapOptionCard(recipe, assessment, kitchenItemModifier(motion))
                }
            }
        }
    }
}

/** Manual dish picker for an empty or partial meal: search, filter by kind or ❤️ Đã lưu, and add in 1 tap. */
@Composable fun AddDishSheet(vm: PlannerViewModel, date: LocalDate, meal: Meal) {
    val motion = rememberMotionEnabled()
    val allowedKinds = remember(meal) { if (meal.tray) RecipeKind.trayKinds else listOf(RecipeKind.BREAKFAST) }
    val currentMenu = remember(vm.state.plans, date, meal) { vm.engine.menu(vm.state, date, meal) }
    val currentByKind = remember(currentMenu) { currentMenu.associateBy { it.kind } }
    val defaultKind = remember(allowedKinds, currentByKind) { allowedKinds.firstOrNull { it !in currentByKind } ?: allowedKinds.first() }
    var selectedKind by rememberSaveable(date, meal) { mutableStateOf<RecipeKind?>(if (meal.tray) defaultKind else RecipeKind.BREAKFAST) }
    var favOnly by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var pendingOverride by remember { mutableStateOf<Pair<Recipe, RecipeAssessment>?>(null) }

    val catalog = remember(vm.engine, allowedKinds) { vm.engine.recipes.values.filter { it.kind in allowedKinds } }
    val candidates = remember(catalog, selectedKind, favOnly, query, vm.state.favorites, vm.state.diet, date, meal) {
        val subset = catalog.filter { r ->
            (selectedKind == null || r.kind == selectedKind) &&
                (!favOnly || r.id in vm.state.favorites)
        }
        val searched = if (query.isBlank()) subset else vm.engine.search.search(query, subset).map { it.recipe }
        searched.map { it to vm.assessRecipe(it, date, meal) }
            .sortedWith(compareBy<Pair<Recipe, RecipeAssessment>> { it.second.blocked }
                .thenBy { it.second.preferencePenalty }
                .thenBy { it.first.minutes }
                .thenBy { it.first.name })
    }

    pendingOverride?.let { (recipe, assessment) ->
        ConflictSwapConfirmDialog(
            recipe = recipe,
            assessment = assessment,
            onDismiss = { pendingOverride = null },
            onConfirmOverride = {
                pendingOverride = null
                vm.addDishToMeal(date, meal, recipe.id, allowConflictOverride = true)
            },
        )
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).testTag("add-dish-sheet")) {
        SheetTitle("Thêm món · ${meal.title}", vm)
        Text(
            "${PlannerEngine.fullDate(date)} · Chọn món để thêm vào bữa (1–3 món linh hoạt).",
            style = MaterialTheme.typography.bodySmall,
            color = KitchenMuted,
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it.take(60) },
            placeholder = { Text("Tìm tên món hoặc nguyên liệu...") },
            leadingIcon = { Icon(Icons.Outlined.Search, null, Modifier.size(20.dp)) },
            trailingIcon = if (query.isNotEmpty()) {
                { IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, "Xóa") } }
            } else null,
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().testTag("add-dish-search"),
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FilterChip(
                selected = favOnly,
                onClick = { favOnly = !favOnly },
                label = { Text("Đã lưu") },
                leadingIcon = { Icon(if (favOnly) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder, null, Modifier.size(16.dp)) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = KitchenPeach,
                    selectedLabelColor = KitchenTerracotta,
                    selectedLeadingIconColor = KitchenTerracotta,
                    containerColor = Color.White,
                ),
                modifier = Modifier.testTag("add-dish-filter-favorites"),
            )
            if (meal.tray) {
                allowedKinds.forEach { kind ->
                    val active = selectedKind == kind
                    FilterChip(
                        selected = active,
                        onClick = { selectedKind = if (active) null else kind },
                        label = { Text(kind.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = KitchenGreen,
                            selectedLabelColor = Color.White,
                            containerColor = Color.White,
                        ),
                    )
                }
            }
        }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false).padding(top = 8.dp),
            contentPadding = PaddingValues(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (candidates.isEmpty()) {
                item("empty") {
                    Text(
                        if (favOnly) "Chưa có món đã lưu nào phù hợp. Thử tắt bộ lọc Đã lưu nhé."
                        else "Chưa tìm thấy món phù hợp.",
                        color = KitchenMuted,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
            }
            items(candidates, key = { it.first.id }) { (recipe, assessment) ->
                val replacing = currentByKind[recipe.kind]
                val interaction = remember { MutableInteractionSource() }
                OutlinedCard(
                    onClick = {
                        if (assessment.blocked) pendingOverride = recipe to assessment
                        else vm.addDishToMeal(date, meal, recipe.id)
                    },
                    interactionSource = interaction,
                    modifier = kitchenItemModifier(motion).fillMaxWidth().pressCompression(interaction).testTag("add-choice-${recipe.id}"),
                    shape = MaterialTheme.shapes.large,
                    border = BorderStroke(1.dp, if (assessment.blocked) DietConflictInk.copy(alpha = 0.45f) else KitchenLine),
                    colors = CardDefaults.outlinedCardColors(containerColor = KitchenSurface),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            RecipePortrait(recipe, 56.dp)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(recipe.name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "${recipe.kind.label} · ${recipe.minutes} phút · ${PlannerEngine.caloriesLabel(recipe.calories)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = KitchenMuted,
                                )
                                if (replacing != null && replacing.id != recipe.id) {
                                    Text("Thay cho ${replacing.name}", style = MaterialTheme.typography.labelMedium, color = KitchenTerracotta)
                                }
                            }
                            Icon(Icons.Outlined.Add, "Thêm ${recipe.name}", tint = if (assessment.blocked) DietConflictInk else KitchenGreen)
                        }
                        if (assessment.hasAnyNotice) DishAssessmentBadges(assessment, compact = true)
                    }
                }
            }
        }
    }
}

/** Pick day & compatible meal to add a recipe directly from RecipeSheet. */
@Composable fun PickMealForRecipeSheet(vm: PlannerViewModel, recipeId: String) {
    val recipe = vm.engine.recipes[recipeId] ?: return
    val compatibleMeals = remember(recipe.kind) {
        if (recipe.kind == RecipeKind.BREAKFAST) listOf(Meal.BREAKFAST) else listOf(Meal.LUNCH, Meal.DINNER)
    }
    var chosenDate by rememberSaveable(recipeId) { mutableStateOf(vm.state.date.toString()) }
    var chosenMeal by rememberSaveable(recipeId) {
        mutableStateOf((vm.state.meal.takeIf { it in compatibleMeals } ?: compatibleMeals.last()).value)
    }
    val date = runCatching { LocalDate.parse(chosenDate) }.getOrDefault(vm.today)
    val meal = Meal.from(chosenMeal)?.takeIf { it in compatibleMeals } ?: compatibleMeals.last()
    val existing = remember(vm.state.plans, date, meal, recipe.kind) {
        vm.engine.menu(vm.state, date, meal).firstOrNull { it.kind == recipe.kind }
    }
    val assessment = remember(recipe.id, vm.state.diet, date, meal) { vm.assessRecipe(recipe, date, meal) }
    var confirmConflict by remember { mutableStateOf(false) }

    if (confirmConflict) {
        ConflictSwapConfirmDialog(
            recipe = recipe,
            assessment = assessment,
            onDismiss = { confirmConflict = false },
            onConfirmOverride = {
                confirmConflict = false
                vm.addDishToMeal(date, meal, recipe.id, allowConflictOverride = true)
            },
        )
    }

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp).padding(bottom = 28.dp).testTag("pick-meal-sheet"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SheetTitle("Thêm vào thực đơn", vm)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RecipePortrait(recipe, 56.dp)
            Column(Modifier.weight(1f)) {
                Text(recipe.name, style = MaterialTheme.typography.titleMedium)
                Text("${recipe.kind.label} · ${recipe.minutes} phút", style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
            }
        }
        Text("Chọn ngày", style = MaterialTheme.typography.labelLarge, color = KitchenInk)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            vm.days.forEach { d ->
                val selected = d == date
                val label = when (d) {
                    vm.today -> "Hôm nay"
                    vm.today.plusDays(1) -> "Ngày mai"
                    else -> "${PlannerEngine.weekdayShort(d)} ${PlannerEngine.shortDate(d)}"
                }
                FilterChip(
                    selected = selected,
                    onClick = { chosenDate = d.toString() },
                    label = { Text(label) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = KitchenGreen, selectedLabelColor = Color.White, containerColor = Color.White),
                )
            }
        }
        Text("Chọn bữa", style = MaterialTheme.typography.labelLarge, color = KitchenInk)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            compatibleMeals.forEach { m ->
                val selected = m == meal
                val mod = Modifier.weight(1f).heightIn(min = 48.dp)
                if (selected) KitchenButton(onClick = { chosenMeal = m.value }, modifier = mod) { Text(m.title) }
                else KitchenOutlinedButton(onClick = { chosenMeal = m.value }, modifier = mod) { Text(m.title) }
            }
        }
        if (existing != null && existing.id != recipe.id) {
            Text(
                "Bữa này đang có ${existing.name} (${recipe.kind.label.lowercase(PlannerEngine.locale)}) — sẽ được thay bằng ${recipe.name}.",
                style = MaterialTheme.typography.bodySmall,
                color = KitchenTerracotta,
            )
        }
        if (assessment.hasAnyNotice) DishAssessmentBadges(assessment, compact = true)
        KitchenButton(
            onClick = {
                if (assessment.blocked) confirmConflict = true
                else vm.addDishToMeal(date, meal, recipe.id)
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("pick-meal-confirm"),
        ) {
            Text("Thêm vào ${meal.title.lowercase(PlannerEngine.locale)} ${PlannerEngine.dayLabel(date, vm.today)}")
        }
    }
}

@Composable fun PermissionInfo(vm: PlannerViewModel, actions: NativeActions) {
    Surface(color = KitchenSoft, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (vm.notifications) "Thông báo đã bật" else "Cho phép thông báo để nhận nhắc nấu",
                style = MaterialTheme.typography.titleMedium, color = KitchenGreen)
            if (!vm.notifications) KitchenOutlinedButton(onClick = actions.notifications,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Cho phép thông báo") }
            Text(if (vm.exactAlarms) "Quyền nhắc đúng giờ đã bật." else "Android có thể trì hoãn nhắc. Bạn có thể cấp quyền nhắc đúng giờ để hạn chế việc này.",
                style = MaterialTheme.typography.bodySmall)
            if (!vm.exactAlarms) KitchenOutlinedButton(onClick = actions.exactAlarms,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Bật quyền nhắc đúng giờ") }
        }
    }
}

@Composable fun ReminderSheet(vm: PlannerViewModel, actions: NativeActions) {
    var timeText by rememberSaveable(vm.state.key) { mutableStateOf(vm.state.profile.time(vm.state.meal).toString()) }
    var enabled by rememberSaveable(vm.state.key) { mutableStateOf(vm.reminderEnabled) }
    val time = LocalTime.parse(timeText)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        SheetTitle("Nhắc mình vào bếp", vm)
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 30.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Text("${vm.state.meal.title}\n${PlannerEngine.fullDate(vm.state.date)}", color = KitchenMuted)
            Text("Giờ ăn áp dụng cho mọi ${vm.state.meal.title.lowercase()}, không chỉ ngày này.", style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
            Text("Cả nhà ăn lúc mấy giờ?", style = MaterialTheme.typography.titleMedium)
            KitchenOutlinedButton(onClick = { actions.pickTime(time) { timeText = it.toString() } },
                modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).testTag("meal-time")) {
                Text(timeText, fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .toggleable(value = enabled, role = Role.Switch, onValueChange = { enabled = it }).testTag("reminder-enabled"),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Nhắc khi đến giờ chuẩn bị", modifier = Modifier.weight(1f))
                Switch(checked = enabled, onCheckedChange = null)
            }
            PermissionInfo(vm, actions)
            Text("Lịch nhắc dùng được khi đóng ứng dụng. Chế độ tiết kiệm pin hoặc dừng bắt buộc có thể ảnh hưởng thông báo.",
                style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
            KitchenButton(onClick = {
                vm.saveReminder(time, enabled)
                if (enabled && !vm.notifications) actions.notifications()
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Lưu lịch nhắc") }
            KitchenOutlinedButton(onClick = {
                val profile = vm.state.profile.with(vm.state.meal, time)
                actions.calendar(vm.engine.timeline(vm.state.copy(profile = profile)))
            }, enabled = vm.tasks.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Thêm vào lịch điện thoại") }
        }
    }
}

@Composable fun FamilyScreen(vm: PlannerViewModel, actions: NativeActions) {
    val original = vm.state.profile
    val focus = LocalFocusManager.current
    var name by rememberSaveable(original.name) { mutableStateOf(original.name) }
    var people by rememberSaveable(original.people) { mutableIntStateOf(original.people) }
    var lunchText by rememberSaveable(original.lunch.toString()) { mutableStateOf(original.lunch.toString()) }
    var dinnerText by rememberSaveable(original.dinner.toString()) { mutableStateOf(original.dinner.toString()) }
    var breakfastText by rememberSaveable(original.breakfast.toString()) { mutableStateOf(original.breakfast.toString()) }
    val breakfast = LocalTime.parse(breakfastText)
    val lunch = LocalTime.parse(lunchText)
    val dinner = LocalTime.parse(dinnerText)
    LazyColumn(Modifier.fillMaxSize().imePadding().testTag("family-list"), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)) {
        item { SectionHeading("Gia đình của mình", "Điều chỉnh khẩu phần và giờ ăn.") }
        item { KitchenCard {
            OutlinedTextField(value = name, onValueChange = { name = it.take(35) }, label = { Text("Tên gia đình") },
                singleLine = true, modifier = Modifier.fillMaxWidth().testTag("family-name"))
            Text("Nhà mình có mấy người ăn?", style = MaterialTheme.typography.titleMedium)
            Text("$people người", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().testTag("family-people"))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                KitchenOutlinedButton(onClick = { if (people > 1) people-- }, enabled = people > 1,
                    modifier = Modifier.weight(1f).heightIn(min = 56.dp).semantics { contentDescription = "Giảm số người ăn" }) { Text("−", fontSize = 24.sp) }
                KitchenOutlinedButton(onClick = { if (people < 12) people++ }, enabled = people < 12,
                    modifier = Modifier.weight(1f).heightIn(min = 56.dp).semantics { contentDescription = "Tăng số người ăn" }) { Text("+", fontSize = 24.sp) }
            }
            TimeField("Giờ ăn sáng", breakfast, Modifier.fillMaxWidth()) { actions.pickTime(breakfast) { breakfastText = it.toString() } }
            KitchenActions(
                { TimeField("Giờ ăn trưa", lunch, it) { actions.pickTime(lunch) { lunchText = it.toString() } } },
                { TimeField("Giờ ăn tối", dinner, it) { actions.pickTime(dinner) { dinnerText = it.toString() } } },
            )
            KitchenButton(onClick = { focus.clearFocus(); vm.saveFamily(name, people, breakfast, lunch, dinner) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Lưu thông tin gia đình") }
        } }
        item { AccountCard(vm, actions) }
        item { DietCard(vm) }
        item { VoiceSettingsCard(vm) }
        item { ShoppingReminderCard(vm, actions) }
        item { PermissionInfo(vm, actions) }
        item { SecurityPrivacyCard(vm, actions) }
    }
}

/** An email account that is not verified yet: a gentle reminder; the app keeps working and syncing meanwhile. */
@Composable internal fun EmailVerificationBanner(vm: PlannerViewModel, actions: NativeActions) {
    var sending by rememberSaveable { mutableStateOf(false) }
    var checking by rememberSaveable { mutableStateOf(false) }
    Surface(color = KitchenPeach, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().testTag("account-verify-banner")) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Email chưa xác minh", style = MaterialTheme.typography.titleSmall, color = KitchenTerracotta)
            Text("Mở thư Bếp Nhà gửi tới ${vm.state.account.email} và bấm vào link để xác minh. Bạn vẫn dùng app bình thường trong lúc chờ.",
                style = MaterialTheme.typography.bodyMedium, color = KitchenInk)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = { sending = true; actions.sendEmailVerification { error -> sending = false; vm.onVerificationEmailSent(error) } },
                    enabled = !sending,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("account-verify-resend"),
                ) { Text(if (sending) "Đang gửi…" else "Gửi lại thư") }
                TextButton(
                    onClick = {
                        val epoch = vm.currentAuthEpoch()
                        checking = true
                        actions.refreshAccount { result ->
                            checking = false
                            vm.onAccountRefreshed(result, expectedEpoch = epoch)
                        }
                    },
                    enabled = !checking,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("account-verify-check"),
                ) { Text(if (checking) "Đang kiểm tra…" else "Tôi đã xác minh") }
            }
        }
    }
}

@Composable internal fun AccountCard(vm: PlannerViewModel, actions: NativeActions) {
    val account = vm.state.account
    var confirmSignOut by rememberSaveable { mutableStateOf(false) }
    var confirmDeleteCloud by rememberSaveable { mutableStateOf(false) }
    var showEmailAuth by rememberSaveable { mutableStateOf(false) }
    val signingOut = vm.authSigningOut
    LaunchedEffect(account.isSignedIn) {
        if (account.isSignedIn && showEmailAuth) showEmailAuth = false
    }

    KitchenCard(Modifier.testTag("account-card")) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "Tài khoản",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            Surface(
                color = if (account.isSignedIn) KitchenSoft else KitchenPeach,
                shape = RoundedCornerShape(50),
            ) {
                Text(
                    when {
                        !account.isSignedIn -> "Đang dùng thử (Khách)"
                        account.mode == AuthMode.EMAIL -> "Tài khoản Email"
                        else -> "Tài khoản Google"
                    },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp).testTag("account-status"),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (account.isSignedIn) KitchenGreen else KitchenTerracotta,
                )
            }
        }
        if (account.isSignedIn) {
            Surface(color = KitchenSoft, shape = MaterialTheme.shapes.medium) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (account.displayName.isNotBlank()) {
                        Text(account.displayName, style = MaterialTheme.typography.titleMedium, color = KitchenInk)
                    }
                    Text(
                        account.email,
                        style = MaterialTheme.typography.bodyLarge,
                        color = KitchenMuted,
                        modifier = Modifier.testTag("account-email"),
                    )
                }
            }
            if (account.needsEmailVerification) EmailVerificationBanner(vm, actions)
            Text(
                "Thực đơn, gia đình, dị ứng, món đã lưu, đồ đi chợ và trò chuyện được đồng bộ với tài khoản này trên mọi máy bạn đăng nhập.",
                style = MaterialTheme.typography.bodyMedium,
                color = KitchenMuted,
            )
            vm.syncStatusText?.let { status ->
                Text(
                    status,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (vm.syncStatus is SyncStatus.Failed) DietConflictInk else KitchenGreen,
                    modifier = Modifier.testTag("account-sync-status"),
                )
            }
            OutlinedButton(
                onClick = { confirmSignOut = true },
                enabled = !signingOut && !vm.authBusy && !vm.wipeInProgress && !vm.syncDeleting,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("account-sign-out"),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, DietConflictInk),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = DietConflictInk),
            ) {
                Text(
                    if (signingOut) "Đang đăng xuất…" else "Đăng xuất",
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                )
            }
            if (vm.syncStatus != SyncStatus.Off || vm.syncDeleting) {
                TextButton(
                    onClick = { confirmDeleteCloud = true },
                    enabled = !vm.syncDeleting && !signingOut && !vm.authBusy && !vm.wipeInProgress,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("account-delete-cloud"),
                ) {
                    Text(
                        if (vm.syncDeleting) "Đang xóa dữ liệu trên tài khoản…" else "Xóa dữ liệu đồng bộ trên tài khoản",
                        color = DietConflictInk,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        } else {
            Text(
                "Đăng nhập bằng Google hoặc Email để đồng bộ thực đơn, dị ứng, món đã lưu và trò chuyện giữa các máy. Thực đơn hiện tại trên máy vẫn được giữ nguyên.",
                style = MaterialTheme.typography.bodyLarge,
                color = KitchenMuted,
            )
            KitchenButton(
                onClick = {
                    val token = vm.onGoogleSignInStarted()
                    if (token != null) {
                        actions.signInWithGoogle { result -> vm.onGoogleSignInResult(result, fromWelcome = false, token = token) }
                    }
                },
                enabled = !vm.authBusy && !vm.wipeInProgress,
                modifier = Modifier.fillMaxWidth().testTag("account-google-signin"),
            ) {
                if (vm.authBusy && !showEmailAuth) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                    Spacer(Modifier.width(10.dp))
                    Text("Đang đăng nhập…", style = MaterialTheme.typography.bodyLarge)
                } else {
                    Text("Đăng nhập bằng Google", style = MaterialTheme.typography.bodyLarge)
                }
            }
            KitchenOutlinedButton(
                onClick = {
                    vm.clearAuthError()
                    vm.clearPasswordResetState()
                    showEmailAuth = true
                },
                enabled = !vm.authBusy && !vm.wipeInProgress && !vm.syncDeleting,
                modifier = Modifier.fillMaxWidth().testTag("account-email-signin"),
            ) {
                Text("Đăng nhập / Đăng ký bằng Email", style = MaterialTheme.typography.bodyLarge)
            }
        }
    }

    if (showEmailAuth && !account.isSignedIn) {
        val modalBusy = vm.authBusy || vm.passwordResetBusy
        Dialog(
            onDismissRequest = {
                if (!modalBusy) {
                    vm.clearAuthError()
                    vm.clearPasswordResetState()
                    showEmailAuth = false
                }
            },
            properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = !modalBusy, dismissOnClickOutside = false),
        ) {
            WelcomeAuth(
                vm = vm,
                actions = actions,
                fromWelcome = false,
                showGoogle = false,
                showGuest = false,
                onClose = {
                    vm.clearAuthError()
                    vm.clearPasswordResetState()
                    showEmailAuth = false
                },
            )
        }
    }

    if (confirmSignOut) {
        SignOutConfirmDialog(
            vm = vm,
            actions = actions,
            confirmTag = "account-sign-out-confirm",
            onDismiss = { confirmSignOut = false },
        )
    }

    if (confirmDeleteCloud) {
        AlertDialog(
            onDismissRequest = { confirmDeleteCloud = false },
            title = { Text("Xóa dữ liệu trên tài khoản?") },
            text = {
                Text(
                    "Bản đồng bộ của ${account.email} sẽ bị xóa vĩnh viễn khỏi máy chủ và không khôi phục được. Máy này sẽ đăng xuất; dữ liệu trên máy này vẫn giữ nguyên. Nếu máy khác vẫn đăng nhập tài khoản này, hãy đăng xuất ở máy đó để dữ liệu không được gửi lại.",
                    style = MaterialTheme.typography.bodyLarge,
                )
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteCloud = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Hủy") }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDeleteCloud = false
                        vm.deleteCloudData {
                            val token = vm.onGoogleSignOutStarted()
                            if (token != null) {
                                actions.signOutGoogle { vm.signOutAccount(token, clearLocalData = false) }
                            }
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("account-delete-cloud-confirm"),
                ) { Text("Xóa vĩnh viễn", color = DietConflictInk) }
            },
        )
    }
}

/** Shared sign-out confirmation dialog warning clearly about unsynced changes before clearing local cache and returning to Login. */
@Composable internal fun SignOutConfirmDialog(
    vm: PlannerViewModel,
    actions: NativeActions,
    confirmTag: String,
    onDismiss: () -> Unit,
) {
    val account = vm.state.account
    val unsynced = vm.hasUnsyncedChanges
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Đăng xuất tài khoản?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (unsynced) {
                    Surface(color = DietConflictBg, shape = RoundedCornerShape(10.dp)) {
                        Text(
                            "Cảnh báo: Máy đang có thay đổi chưa đồng bộ lên ${account.email}. Nếu đăng xuất ngay lúc này, các thay đổi mới nhất trên máy có thể bị mất.",
                            modifier = Modifier.padding(12.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = DietConflictInk,
                        )
                    }
                }
                Text(
                    "Bạn sẽ quay về màn hình Đăng nhập / Đăng ký. Dữ liệu đã đồng bộ vẫn được giữ an toàn trên tài khoản ${account.email}; dữ liệu tạm trên máy sẽ được dọn sạch để sẵn sàng cho tài khoản mới.",
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("Hủy") }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    val token = vm.onGoogleSignOutStarted()
                    if (token != null) {
                        vm.stopSync()
                        actions.signOutGoogle { vm.signOutAccount(token, clearLocalData = true) }
                    }
                },
                modifier = Modifier.heightIn(min = 48.dp).testTag(confirmTag),
            ) { Text("Đăng xuất", color = DietConflictInk) }
        },
    )
}

/** First sign-in on a phone that already has its own data while the account has data too. */
@Composable fun SyncChoiceDialog(vm: PlannerViewModel) {
    if (!vm.syncNeedsChoice) return
    val email = (vm.pendingWelcomeAccount ?: vm.state.account).email
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Chọn dữ liệu để đồng bộ") },
        text = {
            Text(
                "Máy này và tài khoản $email đều đã có thực đơn, dị ứng hoặc trò chuyện riêng. Bạn muốn dùng bản nào trên mọi máy?",
                style = MaterialTheme.typography.bodyLarge,
            )
        },
        dismissButton = {
            TextButton(onClick = { vm.resolveSyncChoice(useCloud = false) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("sync-choice-local")) { Text("Đưa dữ liệu máy này lên") }
        },
        confirmButton = {
            TextButton(onClick = { vm.resolveSyncChoice(useCloud = true) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("sync-choice-cloud")) { Text("Dùng dữ liệu trên tài khoản") }
        },
    )
}

@Composable private fun SecurityPrivacyCard(vm: PlannerViewModel, actions: NativeActions) {
    val security = vm.state.security
    var authenticating by remember { mutableStateOf(false) }
    var confirmClearChat by rememberSaveable { mutableStateOf(false) }
    var wipeStep by rememberSaveable { mutableIntStateOf(0) }

    KitchenCard {
        Text(
            "Bảo mật & Quyền riêng tư",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            "Hồ sơ gia đình, dị ứng và lịch sử trò chuyện được mã hóa trên máy bằng Android Keystore.",
            style = MaterialTheme.typography.bodyLarge,
            color = KitchenMuted,
        )
        SecurityToggle(
            title = "Trợ lý AI trực tuyến",
            subtitle = if (security.cloudAiEnabled) "Gửi câu hỏi và ngữ cảnh bữa ăn đến máy chủ khi dùng AI."
                else "Chỉ dùng công thức và trợ lý có sẵn trên máy",
            checked = security.cloudAiEnabled,
            modifier = Modifier.testTag("security-cloud-ai"),
        ) { vm.saveSecuritySettings(vm.state.security.copy(cloudAiEnabled = it)) }
        if (security.cloudAiEnabled) {
            SecurityToggle(
                title = "Tự động ẩn thông tin cá nhân khi hỏi AI",
                subtitle = "Che thông tin như số điện thoại và email trước khi gửi câu hỏi.",
                checked = security.piiRedactionEnabled,
                modifier = Modifier.testTag("security-pii-redaction"),
            ) { vm.saveSecuritySettings(vm.state.security.copy(piiRedactionEnabled = it)) }
        }
        SecurityToggle(
            title = "Khóa ứng dụng khi mở lại",
            subtitle = "Dùng khóa màn hình hoặc sinh trắc học để mở Bếp Nhà.",
            checked = security.appLockEnabled,
            enabled = !authenticating,
            modifier = Modifier.testTag("security-app-lock"),
        ) { enabled ->
            if (enabled && !actions.canUseAppLock()) {
                vm.showMessage("Hãy thiết lập khóa màn hình trong Cài đặt của điện thoại rồi thử lại.")
            } else if (!authenticating) {
                authenticating = true
                actions.authenticate(
                    "Xác thực khóa ứng dụng",
                    if (enabled) "Xác thực để bật khóa ứng dụng." else "Xác thực để tắt khóa ứng dụng.",
                    {
                        authenticating = false
                        vm.saveSecuritySettings(vm.state.security.copy(appLockEnabled = enabled))
                    },
                    { error ->
                        authenticating = false
                        vm.showMessage(error)
                    },
                )
            }
        }
        SecurityToggle(
            title = "Ẩn nội dung khi chuyển ứng dụng",
            subtitle = "Ẩn bản xem trước của Bếp Nhà và chặn chụp ảnh màn hình.",
            checked = security.screenProtectionEnabled,
            modifier = Modifier.testTag("security-screen-protect"),
        ) { vm.saveSecuritySettings(vm.state.security.copy(screenProtectionEnabled = it)) }

        HorizontalDivider(color = KitchenLine)
        Text("Dữ liệu của nhà mình", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        KitchenOutlinedButton(onClick = { vm.navigate(Screen.FAVORITES) }, modifier = Modifier.fillMaxWidth()) {
            Text("Xem món đã lưu", style = MaterialTheme.typography.bodyLarge)
        }
        KitchenOutlinedButton(onClick = { confirmClearChat = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Xóa lịch sử trò chuyện", style = MaterialTheme.typography.bodyLarge)
        }
        OutlinedButton(
            onClick = { wipeStep = 1 },
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("security-wipe-all"),
            shape = MaterialTheme.shapes.small,
            border = BorderStroke(1.dp, DietConflictInk),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = DietConflictInk),
        ) {
            Text("Xóa toàn bộ dữ liệu trên máy", style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        }
    }

    if (confirmClearChat) {
        AlertDialog(
            onDismissRequest = { confirmClearChat = false },
            title = { Text("Xóa lịch sử trò chuyện?") },
            text = {
                Text(
                    if (vm.state.account.isSignedIn) "Các tin nhắn sẽ bị xóa khỏi máy này và mọi máy đăng nhập ${vm.state.account.email}."
                    else "Các tin nhắn sẽ bị xóa khỏi máy.",
                    style = MaterialTheme.typography.bodyLarge,
                )
            },
            dismissButton = {
                TextButton(onClick = { confirmClearChat = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Hủy") }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearChat = false
                    vm.clearAssistantHistory()
                }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Xóa", color = DietConflictInk) }
            },
        )
    }

    if (wipeStep > 0) {
        val finalStep = wipeStep == 2
        AlertDialog(
            onDismissRequest = { wipeStep = 0 },
            title = { Text("Bước $wipeStep/2 · ${if (finalStep) "Xác nhận xóa hẳn" else "Xóa dữ liệu trên máy"}") },
            text = {
                Text(
                    if (finalStep) "Toàn bộ dữ liệu của Bếp Nhà trên máy này sẽ bị xóa vĩnh viễn. Bạn có chắc muốn xóa?"
                    else "Thao tác này sẽ xóa hồ sơ gia đình, thông tin dị ứng, lịch sử trò chuyện, nhắc nhở, món đã lưu và các dữ liệu khác của Bếp Nhà trên máy này." +
                        if (vm.state.account.isSignedIn) " Bản đồng bộ trên tài khoản ${vm.state.account.email} vẫn được giữ; đăng nhập lại để lấy về." else "",
                    style = MaterialTheme.typography.bodyLarge,
                )
            },
            dismissButton = {
                TextButton(onClick = { wipeStep = 0 }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Hủy") }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (finalStep) {
                        wipeStep = 0
                        vm.wipeAllLocalData()
                    } else {
                        wipeStep = 2
                    }
                }, modifier = Modifier.heightIn(min = 48.dp)) {
                    if (finalStep) Text("Xóa hẳn", color = DietConflictInk) else Text("Tiếp tục")
                }
            },
        )
    }
}

@Composable private fun SecurityToggle(
    title: String,
    subtitle: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyLarge, color = KitchenMuted)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

private fun formatMealKeyLabel(mealKey: String?): String {
    val datePart = mealKey?.substringBefore('|').orEmpty()
    val mealPart = mealKey?.substringAfter('|', "").orEmpty()
    val date = runCatching { LocalDate.parse(datePart) }.getOrNull()
    val meal = Meal.from(mealPart)
    return if (date != null && meal != null) "chỉ ${meal.title} ${PlannerEngine.shortDate(date)}" else "chỉ một bữa"
}

private val StringSetSaver = listSaver<Set<String>, String>(
    save = { it.toList() },
    restore = { it.toSet() },
)
private val SeverityMapSaver = listSaver<Map<String, RequirementSeverity>, String>(
    save = { m -> m.flatMap { (k, v) -> listOf(k, v.value) } },
    restore = { l -> l.chunked(2).filter { it.size == 2 }.associate { (k, v) -> k to RequirementSeverity.from(v) } },
)
private val CustomReqListSaver = listSaver<List<CustomRequirement>, String>(
    save = { l -> l.flatMap { listOf(it.id, it.rawText, it.severity.value, it.scope.value, it.mealKey.orEmpty()) } },
    restore = { l ->
        l.chunked(5).filter { it.size == 5 }.map { (id, raw, sev, scope, key) ->
            CustomRequirement(
                id = id,
                rawText = raw,
                severity = RequirementSeverity.from(sev),
                scope = RequirementScope.from(scope),
                mealKey = key.ifEmpty { null },
            )
        }
    },
)

@Composable internal fun DietCard(vm: PlannerViewModel) {
    val saved = vm.state.diet
    val motion = rememberMotionEnabled()
    val rules = remember(vm.engine) { MealPlanning(vm.engine.recipes) }
    var tags by rememberSaveable(saved, stateSaver = StringSetSaver) { mutableStateOf(saved.tags) }
    var tagSeverities by rememberSaveable(saved, stateSaver = SeverityMapSaver) { mutableStateOf(saved.tagSeverities) }
    var allergens by rememberSaveable(saved, stateSaver = StringSetSaver) { mutableStateOf(saved.allergens) }
    var avoid by rememberSaveable(saved, stateSaver = StringSetSaver) { mutableStateOf(saved.avoid) }
    var customReqs by rememberSaveable(saved, stateSaver = CustomReqListSaver) { mutableStateOf(saved.customRequirements) }
    var maxMinutes by rememberSaveable(saved) { mutableStateOf(saved.maxMinutes) }
    var term by rememberSaveable { mutableStateOf("") }
    var reqSeverity by rememberSaveable { mutableStateOf(RequirementSeverity.REQUIRED.value) }
    var reqScope by rememberSaveable { mutableStateOf(RequirementScope.FAMILY.value) }

    @Composable fun ToggleRow(label: String, on: Boolean, tag: String, onChange: (Boolean) -> Unit) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(value = on, role = Role.Checkbox, onValueChange = onChange).testTag(tag),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Checkbox(checked = on, onCheckedChange = null)
            Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        }
    }
    KitchenCard {
        Text("Ăn uống của gia đình", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        Text("Gợi ý món, thực đơn tuần và trợ lý sẽ luôn theo những điều này. Không thay cho lời khuyên của bác sĩ.",
            style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
        Text("Mọi món cần hoặc ưu tiên", style = MaterialTheme.typography.bodySmall)
        DietProfile.TAG_LABELS.forEach { (tag, label) ->
            val checked = tag in tags
            val currentSeverity = tagSeverities[tag] ?: DietProfile.defaultSeverityFor(tag)
            Column {
                ToggleRow(label.replaceFirstChar { it.titlecase() }, checked, "diet-tag-$tag") {
                    tags = if (it) tags + tag else tags - tag
                    if (!it) tagSeverities = tagSeverities - tag
                }
                KitchenReveal(visible = checked, label = "tag severity $tag") {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 40.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        RequirementSeverity.entries.forEach { sev ->
                            FilterChip(
                                selected = currentSeverity == sev,
                                onClick = { tagSeverities = tagSeverities + (tag to sev) },
                                label = { Text(sev.label) },
                                modifier = Modifier.testTag("diet-tag-$tag-${sev.value}"),
                            )
                        }
                    }
                }
            }
        }
        Text("Dị ứng hoặc không ăn (luôn chặn món xung đột)", style = MaterialTheme.typography.bodySmall)
        DietProfile.ALLERGEN_LABELS.forEach { (code, label) ->
            ToggleRow(label.replaceFirstChar { it.titlecase() }, code in allergens, "diet-allergen-$code") { allergens = if (it) allergens + code else allergens - code }
        }
        avoid.sorted().forEach { name ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Tránh $name", modifier = Modifier.weight(1f))
                TextButton(onClick = { avoid = avoid - name }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Bỏ") }
            }
        }
        KitchenReveal(visible = customReqs.isNotEmpty(), label = "custom requirements list") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Yêu cầu nấu ăn thêm", style = MaterialTheme.typography.bodySmall)
                customReqs.forEach { req ->
                    val (understood, _) = remember(req.rawText) {
                        CustomRequirementParser.previewStatus(req.rawText, vm.engine.recipes.values, rules)
                    }
                    val scopeText = if (req.scope == RequirementScope.MEAL_ONLY) {
                        formatMealKeyLabel(req.mealKey)
                    } else "cả nhà"
                    val statusText = if (understood) "${req.severity.label} · $scopeText" else "${req.severity.label} · $scopeText · Chưa kiểm tra được"
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(req.rawText, style = MaterialTheme.typography.bodyMedium)
                            Text(statusText, style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
                        }
                        TextButton(onClick = { customReqs = customReqs.filterNot { it.id == req.id } }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Bỏ") }
                    }
                }
            }
        }
        OutlinedTextField(
            value = term,
            onValueChange = { term = it.take(80) },
            label = { Text("Thêm yêu cầu ăn uống hoặc nguyên liệu tránh") },
            placeholder = { Text("Ví dụ: không chiên, ưu tiên hấp, hành, không cay") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("diet-avoid-input"),
        )
        KitchenReveal(visible = term.isNotBlank(), label = "custom requirement preview") {
            val (_, preview) = remember(term) {
                CustomRequirementParser.previewStatus(term, vm.engine.recipes.values, rules)
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(preview, style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RequirementScope.entries.forEach { scope ->
                        FilterChip(
                            selected = reqScope == scope.value,
                            onClick = { reqScope = scope.value },
                            label = { Text(scope.label) },
                            modifier = Modifier.testTag("diet-scope-${scope.value}"),
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RequirementSeverity.entries.forEach { sev ->
                        FilterChip(
                            selected = reqSeverity == sev.value,
                            onClick = { reqSeverity = sev.value },
                            label = { Text(sev.label) },
                            modifier = Modifier.testTag("diet-severity-${sev.value}"),
                        )
                    }
                }
            }
        }
        KitchenOutlinedButton(onClick = {
            val clean = term.trim()
            val scope = RequirementScope.from(reqScope)
            val sev = RequirementSeverity.from(reqSeverity)
            val found = if (scope == RequirementScope.FAMILY && sev == RequirementSeverity.REQUIRED) vm.resolveDietTerm(clean) else null
            when {
                found != null && found.first != null -> { allergens = allergens + found.first!!; term = "" }
                found != null -> { avoid = avoid + found.second; term = "" }
                else -> {
                    val mealKey = if (scope == RequirementScope.MEAL_ONLY) vm.state.key else null
                    val nextReq = CustomRequirement(rawText = clean, severity = sev, scope = scope, mealKey = mealKey)
                    val norm = MealPlanning.normalize(clean)
                    val filtered = customReqs.filterNot { MealPlanning.normalize(it.rawText) == norm && it.scope == scope && it.mealKey == mealKey }
                    if (filtered.size >= 20) {
                        vm.showMessage("Tối đa 20 yêu cầu; hãy bỏ bớt một yêu cầu trước.")
                    } else {
                        customReqs = filtered + nextReq
                        term = ""
                    }
                }
            }
        }, enabled = term.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("diet-add-req")) { Text("Thêm yêu cầu") }
        Text("Thời gian nấu mỗi bữa", style = MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(null to "Không giới hạn", 30 to "30 phút", 45 to "45 phút").forEach { (value, label) ->
                val modifier = Modifier.weight(1f).heightIn(min = 56.dp).semantics { selected = maxMinutes == value }
                if (maxMinutes == value) KitchenButton(onClick = { maxMinutes = value }, modifier = modifier) { Text(label) }
                else KitchenOutlinedButton(onClick = { maxMinutes = value }, modifier = modifier) { Text(label) }
            }
        }
        val draft = saved.copy(
            tags = tags,
            tagSeverities = tagSeverities,
            allergens = allergens,
            avoid = avoid,
            customRequirements = customReqs,
            maxMinutes = maxMinutes,
        )
        val draftConflicts = remember(draft, vm.state.plans, vm.state.profile.people) {
            vm.weekConflicts(draft).sortedWith(
                compareByDescending<MealConflictSummary> { it.hasHardConflict }
                    .thenByDescending { it.hasWarnings }
                    .thenBy { it.isOnlySeasoningNotices },
            )
        }
        val hardCount = draftConflicts.count { it.hasHardConflict }
        val nonSeasoningCount = draftConflicts.count { !it.isOnlySeasoningNotices }
        KitchenReveal(visible = draftConflicts.isNotEmpty(), label = "diet conflicts box") {
            val boxBg by animateColorAsState(
                if (hardCount > 0) DietConflictBg else DietUnverifiedBg,
                tween(200, easing = KitchenFastEase),
                label = "diet box bg",
            )
            Surface(
                color = boxBg,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.let { if (motion) it.animateContentSize(layoutSpring) else it },
            ) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        when {
                            hardCount > 0 -> "$hardCount bữa trong tuần có xung đột với hồ sơ này."
                            nonSeasoningCount > 0 -> "$nonSeasoningCount bữa trong tuần có lưu ý cần kiểm tra:"
                            else -> "${draftConflicts.size} bữa có lưu ý kiểm tra nhãn nước mắm/nước tương:"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = if (hardCount > 0) DietConflictInk else KitchenInk,
                    )
                    if (hardCount > 0 && draft != saved) {
                        Text(
                            "Khi lưu, Bếp Nhà sẽ tự động đổi các món xung đột nếu tìm được món phù hợp.",
                            style = MaterialTheme.typography.bodySmall,
                            color = KitchenInk,
                        )
                    }
                    draftConflicts.take(3).forEach { summary ->
                        val reasons = summary.mealIssues.map { it.message } +
                            summary.dishes.map { d -> "${d.recipe.name} (${d.assessment.issues.firstOrNull()?.message ?: "cần kiểm tra"})" }
                        Text("• ${summary.meal.title} ${PlannerEngine.shortDate(summary.date)}: ${reasons.joinToString()}",
                            style = MaterialTheme.typography.bodySmall, color = KitchenInk)
                    }
                    if (draftConflicts.size > 3) {
                        Text("…và ${draftConflicts.size - 3} bữa khác.", style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
                    }
                    if (draft == saved) {
                        OutlinedButton(
                            onClick = vm::openConflictReview,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("diet-review-conflicts"),
                            border = BorderStroke(1.dp, DietConflictInk.copy(alpha = 0.5f)),
                        ) { Text("Xem & đổi món ngay", color = DietConflictInk) }
                    }
                }
            }
        }
        KitchenButton(onClick = { vm.saveDiet(draft) }, enabled = draft != saved,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("diet-save")) {
            Text(if (hardCount > 0) "Lưu & cập nhật thực đơn" else "Lưu hồ sơ ăn uống")
        }
    }
}

@Composable private fun VoiceSettingsCard(vm: PlannerViewModel) {
    val saved = vm.state.voice
    var address by rememberSaveable(saved) { mutableStateOf(saved.addressAs) }
    var readAloud by rememberSaveable(saved) { mutableStateOf(saved.readAloud) }
    var rate by rememberSaveable(saved) { mutableFloatStateOf(saved.rate) }
    var liveVoice by rememberSaveable(saved) { mutableStateOf(saved.liveVoice) }
    KitchenCard {
        Text("Trợ lý nói chuyện", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        OutlinedTextField(value = address, onValueChange = { address = it.take(20) }, label = { Text("Trợ lý gọi bạn là") },
            placeholder = { Text("Ví dụ: bác, cô, bà, bạn") }, singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("voice-address"))
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .toggleable(value = readAloud, role = Role.Switch, onValueChange = { readAloud = it }).testTag("voice-read-aloud"),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Đọc to câu trả lời", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Switch(checked = readAloud, onCheckedChange = null)
        }
        Text("Tốc độ đọc", style = MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VoiceSettings.RATES.forEach { (value, label) ->
                val selected = rate == value
                val modifier = Modifier.weight(1f).heightIn(min = 56.dp).semantics { this.selected = selected }
                if (selected) KitchenButton(onClick = { rate = value }, modifier = modifier) { Text(label) }
                else KitchenOutlinedButton(onClick = { rate = value }, modifier = modifier) { Text(label) }
            }
        }
        // "Nghe thử" plays the phone's own voice, so it sits with the reading speed, not with the Gemini voices.
        KitchenOutlinedButton(onClick = { vm.previewVoice(address, rate) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("voice-preview")) { Text("Nghe thử giọng đọc") }
        if (vm.assistantConfigured) {
            Text("Giọng Gemini khi “Nấu cùng tôi”", style = MaterialTheme.typography.bodySmall)
            Text("Chỉ nghe được khi bấm micro trò chuyện trong “Nấu cùng tôi”.", style = MaterialTheme.typography.bodySmall,
                color = KitchenMuted)
            VoiceSettings.LIVE_VOICES.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (value, label) ->
                        val selected = liveVoice == value
                        val modifier = Modifier.weight(1f).heightIn(min = 56.dp).testTag("live-voice-$value").semantics { this.selected = selected }
                        if (selected) KitchenButton(onClick = { liveVoice = value }, modifier = modifier) { Text(label) }
                        else KitchenOutlinedButton(onClick = { liveVoice = value }, modifier = modifier) { Text(label) }
                    }
                }
            }
        }
        KitchenButton(onClick = { vm.saveVoiceSettings(address, readAloud, rate, liveVoice) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("voice-save")) { Text("Lưu cách nói chuyện") }
    }
}

@Composable private fun ShoppingReminderCard(vm: PlannerViewModel, actions: NativeActions) {
    val saved = vm.state.shopping
    var enabled by rememberSaveable(saved) { mutableStateOf(saved.enabled) }
    var timeText by rememberSaveable(saved) { mutableStateOf(saved.time.toString()) }
    val time = LocalTime.parse(timeText)
    KitchenCard {
        Text("Nhắc đi chợ", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .toggleable(value = enabled, role = Role.Switch, onValueChange = { enabled = it }).testTag("shopping-enabled"),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Nhắc đi chợ mỗi sáng", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Switch(checked = enabled, onCheckedChange = null)
        }
        Text("Thông báo liệt kê đồ còn thiếu cho các bữa hôm đó. Đã mua đủ thì không nhắc.",
            style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
        TimeField("Giờ nhắc đi chợ", time, Modifier.fillMaxWidth().testTag("shopping-time")) {
            actions.pickTime(time) { timeText = it.toString() }
        }
        KitchenButton(onClick = {
            vm.saveShoppingReminder(enabled, time)
            if (enabled && !vm.notifications) actions.notifications()
        }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("shopping-save")) { Text("Lưu nhắc đi chợ") }
    }
}

@Composable private fun TimeField(label: String, time: LocalTime, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall)
        KitchenOutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(time.toString(), fontSize = 24.sp) }
    }
}
