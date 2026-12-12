@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package vn.team03.bepnha

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Unified "Nấu cùng tôi" (Cook Hub):
 * 1) Hero card for the upcoming planned meal (1 tap into hands-free voice CookAlong, or view 2-burner timeline)
 * 2) Quick single-dish picker (search + ❤️ Đã lưu + < 30p + kind chips → 1 tap into CookAlong)
 * 3) Quick multi-timers migrated from the old AskScreen.
 */
@Composable fun CookHubScreen(vm: PlannerViewModel, actions: NativeActions) {
    val meal = vm.state.meal
    val menu = vm.menu
    val isToday = vm.state.date == vm.today
    val runningTimers = vm.state.timers.sortedBy { it.end }
    val catalog = remember(vm.engine) { vm.engine.recipes.values.toList() }
    var query by rememberSaveable { mutableStateOf("") }
    var favOnly by rememberSaveable { mutableStateOf(false) }
    var quickOnly by rememberSaveable { mutableStateOf(false) }
    var kindFilter by rememberSaveable { mutableStateOf<String?>(null) }

    val singleDishResults = remember(catalog, query, favOnly, quickOnly, kindFilter, vm.state.favorites, vm.state.diet) {
        val base = catalog.filter { r ->
            (!favOnly || r.id in vm.state.favorites) &&
                (!quickOnly || r.minutes <= 30) &&
                (kindFilter == null || r.kind.name == kindFilter)
        }
        val searched = if (query.isBlank()) base else vm.engine.search.search(query, base).map { it.recipe }
        searched.sortedWith(
            compareBy<Recipe> { vm.assessRecipe(it).blocked }
                .thenByDescending { it.id in vm.state.favorites }
                .thenBy { it.minutes }
                .thenBy { it.name },
        ).take(if (query.isBlank() && !favOnly && !quickOnly && kindFilter == null) 6 else 24)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(KitchenPaper).testTag("cook-hub"),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item("meal-switcher") {
            KitchenSegmented(
                options = Meal.entries.map { it.title },
                selected = meal.ordinal,
                onSelect = { vm.selectCookMeal(Meal.entries[it]) },
                modifier = Modifier.fillMaxWidth(),
                tag = { "cook-hub-meal-${Meal.entries[it].value}" },
            )
        }

        item("hero-meal") {
            CookHubHeroMealCard(vm = vm, meal = meal, menu = menu, isToday = isToday)
        }

        item("single-dish-header") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Nấu nhanh 1 món lẻ", style = MaterialTheme.typography.titleLarge, color = KitchenInk,
                    modifier = Modifier.semantics { heading() })
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it.take(60) },
                    placeholder = { Text("Tìm món để nấu ngay...") },
                    leadingIcon = { Icon(Icons.Outlined.Search, null, Modifier.size(20.dp), tint = KitchenMuted) },
                    trailingIcon = if (query.isNotEmpty()) {
                        { IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, "Xóa tìm kiếm") } }
                    } else null,
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = Color.White,
                        unfocusedContainerColor = Color.White,
                        focusedBorderColor = KitchenGreen,
                        unfocusedBorderColor = KitchenCardBorder,
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("cook-hub-search"),
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item("fav") {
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
                            border = FilterChipDefaults.filterChipBorder(true, favOnly, borderColor = KitchenCardBorder, selectedBorderColor = KitchenTerracotta.copy(alpha = 0.35f)),
                            modifier = Modifier.testTag("cook-hub-filter-fav"),
                        )
                    }
                    item("quick") {
                        FilterChip(
                            selected = quickOnly,
                            onClick = { quickOnly = !quickOnly },
                            label = { Text("Nấu nhanh < 30p") },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = KitchenGreen, selectedLabelColor = Color.White, containerColor = Color.White),
                            border = FilterChipDefaults.filterChipBorder(true, quickOnly, borderColor = KitchenCardBorder),
                            modifier = Modifier.testTag("cook-hub-filter-quick"),
                        )
                    }
                    items(RecipeKind.entries, key = { it.name }) { kind ->
                        val active = kindFilter == kind.name
                        FilterChip(
                            selected = active,
                            onClick = { kindFilter = if (active) null else kind.name },
                            label = { Text(kind.label) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = KitchenGreen, selectedLabelColor = Color.White, containerColor = Color.White),
                            border = FilterChipDefaults.filterChipBorder(true, active, borderColor = KitchenCardBorder),
                        )
                    }
                }
            }
        }

        if (singleDishResults.isEmpty()) {
            item("single-empty") {
                KitchenPanel {
                    Text(
                        if (favOnly) "Chưa có món đã lưu nào phù hợp bộ lọc này."
                        else "Chưa tìm thấy món phù hợp. Thử đổi từ khóa hoặc bỏ bộ lọc nhé.",
                        color = KitchenMuted,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        } else {
            items(singleDishResults, key = { "cook-dish-${it.id}" }) { recipe ->
                val assessment = remember(recipe.id, vm.state.diet, vm.state.key) { vm.assessRecipe(recipe) }
                QuickCookDishTile(
                    recipe = recipe,
                    conflictMessage = assessment.hardConflicts.firstOrNull()?.message,
                    onOpen = { vm.openRecipe(recipe.id) },
                    onCook = { vm.startCookAlongRecipe(recipe.id) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        item("quick-timers") {
            QuickTimersSection(vm = vm, actions = actions, running = runningTimers)
        }
    }
}

@Composable
private fun CookHubHeroMealCard(
    vm: PlannerViewModel,
    meal: Meal,
    menu: List<Recipe>,
    isToday: Boolean,
) {
    val dayText = if (isToday) "HÔM NAY" else PlannerEngine.shortDate(vm.state.date).uppercase(PlannerEngine.locale)
    val serveTime = vm.state.profile.time(meal)
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = KitchenGreen,
        contentColor = Color.White,
        modifier = Modifier.fillMaxWidth().testTag("cook-hub-hero"),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Surface(color = KitchenGold, contentColor = KitchenGreen, shape = CircleShape) {
                Text(
                    "${meal.title.uppercase(PlannerEngine.locale)} $dayText · DỌN CƠM $serveTime",
                    Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            if (menu.isEmpty()) {
                Text(
                    "Chưa có thực đơn ${meal.title.lowercase(PlannerEngine.locale)}",
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                )
                Text(
                    "Bạn có thể chọn nhanh 1 món lẻ bên dưới để nấu rảnh tay ngay, hoặc nhờ Bếp gợi ý mâm cơm.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = KitchenOnGreen,
                )
                KitchenActions(
                    first = { mod ->
                        Button(
                            onClick = {
                                vm.openAssistantForPrompt(
                                    "Gợi ý thực đơn cho ${meal.title.lowercase(PlannerEngine.locale)} ${PlannerEngine.dayLabel(vm.state.date, vm.today)}",
                                    vm.state.date,
                                    meal,
                                )
                            },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = KitchenGold, contentColor = KitchenGreen),
                            modifier = mod.heightIn(min = 48.dp).testTag("cook-hub-ai-suggest"),
                        ) {
                            KitchenIcon(KitchenGlyph.SPARKLE, Modifier.size(16.dp), KitchenGreen)
                            Spacer(Modifier.width(6.dp))
                            Text("Nhờ Bếp gợi ý", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    },
                    second = { mod ->
                        OutlinedButton(
                            onClick = { vm.openAddDish(vm.state.date, meal) },
                            shape = CircleShape,
                            border = BorderStroke(1.dp, KitchenOnGreen.copy(alpha = 0.45f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                            modifier = mod.heightIn(min = 48.dp),
                        ) { Text("Thêm món", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    },
                )
            } else {
                Text(
                    if (menu.size == 1) "${menu.single().name} · ${vm.state.profile.people} người"
                    else "Mâm cơm ${menu.size} món · ${vm.state.profile.people} người",
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    menu.forEach { recipe ->
                        Column(
                            Modifier.weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(role = Role.Button) { vm.openRecipe(recipe.id) },
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            RecipePhoto(recipe, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)))
                            Text(
                                recipe.name,
                                style = MaterialTheme.typography.labelMedium,
                                color = KitchenOnGreen,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    KitchenIcon(KitchenGlyph.CLOCK, Modifier.size(16.dp), KitchenOnGreen)
                    Text(
                        "${vm.engine.minutes(menu)} phút · ${if (meal.tray && menu.size > 1) "Bếp 2 vùng nấu" else "1 vùng nấu"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = KitchenOnGreen,
                    )
                }
                val playInteraction = remember { MutableInteractionSource() }
                Button(
                    onClick = { vm.startCookAlong(vm.state.date, meal) },
                    interactionSource = playInteraction,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = KitchenGold, contentColor = KitchenGreen),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).pressCompression(playInteraction).testTag("start-cook-along"),
                ) {
                    Icon(Icons.Outlined.PlayArrow, null, Modifier.size(22.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Bắt đầu nấu rảnh tay", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                }
                TextButton(
                    onClick = { vm.navigate(Screen.COOK_PLAN) },
                    colors = ButtonDefaults.textButtonColors(contentColor = KitchenOnGreen),
                    modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = 44.dp).testTag("open-cook-plan"),
                ) {
                    Text("Xem trước trình tự các bước ›", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun QuickCookDishTile(
    recipe: Recipe,
    conflictMessage: String? = null,
    onOpen: () -> Unit,
    onCook: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cardInteraction = remember { MutableInteractionSource() }
    val playInteraction = remember { MutableInteractionSource() }
    Surface(
        onClick = onOpen,
        interactionSource = cardInteraction,
        shape = RoundedCornerShape(16.dp),
        color = Color.White,
        border = BorderStroke(1.dp, if (conflictMessage != null) DietConflictInk.copy(alpha = 0.35f) else KitchenCardBorder),
        modifier = modifier.pressCompression(cardInteraction, playInteraction).testTag("cook-dish-tile-${recipe.id}"),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RecipePhoto(recipe, Modifier.size(58.dp).clip(RoundedCornerShape(12.dp)))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    recipe.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = KitchenInk,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${recipe.kind.label} · ${recipe.minutes} phút · ${PlannerEngine.caloriesLabel(recipe.calories)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = KitchenMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!conflictMessage.isNullOrBlank()) {
                    Text(
                        conflictMessage,
                        style = MaterialTheme.typography.labelSmall,
                        color = DietConflictInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(
                onClick = onCook,
                interactionSource = playInteraction,
                modifier = Modifier.size(48.dp).semantics { contentDescription = "Nấu ngay ${recipe.name}" }.testTag("quick-cook-${recipe.id}"),
            ) {
                Box(
                    Modifier.size(38.dp).clip(CircleShape).background(KitchenGreen),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.PlayArrow, null, Modifier.size(20.dp), tint = Color.White)
                }
            }
        }
    }
}

@Composable
private fun QuickTimersSection(
    vm: PlannerViewModel,
    actions: NativeActions,
    running: List<CookingTimer>,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.testTag("cook-hub-timers")) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Hẹn giờ nhanh", style = MaterialTheme.typography.titleLarge, color = KitchenInk,
                modifier = Modifier.semantics { heading() })
            Text("Hỗ trợ tới ${PlannerEngine.MAX_TIMERS} đồng hồ cùng lúc", style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
        }
        KitchenPanel {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(3, 5, 10, 15, 20, 30).forEach { minutes ->
                        AssistChip(
                            onClick = {
                                vm.startTimer(minutes, "Hẹn giờ $minutes phút")
                                if (!vm.notifications) actions.notifications()
                            },
                            label = { Text("$minutes phút") },
                            leadingIcon = { KitchenIcon(KitchenGlyph.CLOCK, Modifier.size(16.dp), KitchenGreen) },
                            colors = AssistChipDefaults.assistChipColors(containerColor = KitchenPaper),
                            border = BorderStroke(1.dp, KitchenCardBorder),
                            modifier = Modifier.testTag("quick-timer-$minutes"),
                        )
                    }
                }
                if (running.isNotEmpty()) {
                    HorizontalDivider(color = KitchenLine)
                    running.forEach { timer ->
                        key(timer.id) {
                            val seconds = ((timer.end - vm.now + 999) / 1000).coerceAtLeast(0)
                            val formatted = "%02d:%02d".format(seconds / 60, seconds % 60)
                            Surface(
                                color = KitchenSoft,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth().testTag("running-timer-${timer.id}"),
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(timer.label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = KitchenGreen, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    RollingDigitsText(
                                        text = formatted,
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, fontSize = 18.sp),
                                        color = KitchenGreen,
                                    )
                                    IconButton(onClick = { vm.cancelTimer(timer.id) }) {
                                        Icon(Icons.Outlined.Close, "Dừng hẹn giờ ${timer.label}", tint = KitchenMuted)
                                    }
                                }
                            }
                        }
                    }
                }
                if (!vm.notifications && running.isNotEmpty()) {
                    OutlinedButton(
                        onClick = actions.notifications,
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, KitchenGreen.copy(alpha = 0.4f)),
                    ) { Text("Cho phép thông báo khi hết giờ") }
                }
            }
        }
    }
}
