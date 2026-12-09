@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package vn.team03.bepnha

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private val CookChip = Color(0xFFEDF1EA)
private val CookAccent = Color(0xFF5E7F4F)

@Composable fun CookScreen(vm: PlannerViewModel, actions: NativeActions) {
    val tasks = vm.tasks
    val menu = vm.menu
    val main = menu.firstOrNull()
    val done = vm.state.done[vm.state.key].orEmpty()
    val completed = tasks.count { it.key in done }
    val meal = vm.state.meal
    val isToday = vm.state.date == vm.today
    val hasOverride = vm.cookServeOverrideMillis != null
    val motion = rememberMotionEnabled()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().testTag("cook-list"),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item("controls") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Surface(
                            color = if (isToday) KitchenSoft else KitchenPeach,
                            shape = CircleShape,
                        ) {
                            Text(
                                text = if (isToday) "Hôm nay · ${PlannerEngine.fullDate(vm.state.date)}"
                                    else PlannerEngine.fullDate(vm.state.date),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp).testTag("cook-date-label"),
                                style = MaterialTheme.typography.labelLarge,
                                color = if (isToday) KitchenGreen else KitchenTerracotta,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        if (!isToday) {
                            TextButton(
                                onClick = vm::resetCookToToday,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.heightIn(min = 40.dp).testTag("cook-reset-today"),
                            ) {
                                Text("Về hôm nay", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                    KitchenSegmented(
                        options = Meal.entries.map { it.title },
                        selected = meal.ordinal,
                        onSelect = { vm.selectCookMeal(Meal.entries[it]) },
                        modifier = Modifier.fillMaxWidth(),
                        tag = { "cook-meal-${Meal.entries[it].value}" },
                    )
                }
            }
            if (main == null || tasks.isEmpty()) {
                item("empty") {
                    KitchenCard {
                        Text("Chưa có thực đơn phù hợp cho ${meal.title.lowercase(PlannerEngine.locale)}.", color = KitchenMuted)
                    }
                }
            } else {
                val startTime = PlannerEngine.time(tasks.first().at)
                val serveTime = PlannerEngine.time(tasks.last().at)
                val isLate = !hasOverride && isToday && tasks.first().at < vm.now
                item("hero") { CookHero(vm, main) }
                item("title") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "${meal.title} · ${if (isToday) "Hôm nay" else PlannerEngine.shortDate(vm.state.date)}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = KitchenMuted,
                                )
                                Text(
                                    "Dọn cơm lúc $serveTime",
                                    style = KitchenHeroTitle,
                                    color = KitchenInk,
                                    modifier = Modifier.semantics { heading() }.testTag("cook-serve-time"),
                                )
                            }
                            CookIconButton(onClick = vm::openReminders) {
                                KitchenIcon(KitchenGlyph.CLOCK, Modifier.size(20.dp).semantics { contentDescription = "Chỉnh giờ" }, KitchenGreen)
                            }
                            Spacer(Modifier.width(8.dp))
                            CookIconButton(onClick = { actions.calendar(tasks) }) {
                                Icon(Icons.Outlined.DateRange, "Thêm vào lịch", Modifier.size(20.dp), tint = KitchenGreen)
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            CookPill("Bắt đầu $startTime", KitchenGlyph.CLOCK)
                            CookPill("${vm.state.profile.people} người", KitchenGlyph.PEOPLE)
                            CookPill(if (meal.tray) "2 vùng nấu" else "1 vùng nấu", KitchenGlyph.POT)
                        }
                        if (hasOverride) {
                            Surface(
                                color = KitchenSoft,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, KitchenGreen.copy(alpha = 0.2f)),
                                modifier = Modifier.fillMaxWidth().testTag("cook-override-banner"),
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    KitchenIcon(KitchenGlyph.CLOCK, Modifier.size(16.dp), KitchenGreen)
                                    Text(
                                        "Đang tính lịch nấu từ hiện tại",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = KitchenGreen,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(
                                        onClick = vm::clearCookTimeOverride,
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                        modifier = Modifier.heightIn(min = 40.dp).testTag("cook-reset-time"),
                                    ) {
                                        Text("Về ${vm.state.profile.time(meal)}", style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                            }
                        } else if (isLate) {
                            Surface(
                                color = KitchenPeach,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, KitchenTerracotta.copy(alpha = 0.25f)),
                                modifier = Modifier.fillMaxWidth().testTag("cook-late-banner"),
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            "Đã qua giờ bắt đầu ($startTime)",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = KitchenTerracotta,
                                        )
                                        Text(
                                            "Nấu trễ? Dời lịch các bước theo giờ hiện tại.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = KitchenMuted,
                                        )
                                    }
                                    Button(
                                        onClick = vm::startCookingNow,
                                        shape = RoundedCornerShape(10.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = KitchenTerracotta, contentColor = Color.White),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        modifier = Modifier.heightIn(min = 40.dp).testTag("cook-start-now"),
                                    ) {
                                        Text("Nấu từ bây giờ", style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                            }
                        }
                    }
                }
                if (menu.size > 1) item("dishes") {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        menu.forEach { recipe ->
                            Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button) { vm.openRecipe(recipe.id) }
                                .testTag("cook-dish-${recipe.id}"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                RecipePhoto(recipe, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp)))
                                Text(recipe.name, style = MaterialTheme.typography.labelLarge, color = KitchenInk, maxLines = 2, minLines = 2,
                                    overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                item("steps-heading") {
                    val progress = animateFloatAsState(completed.toFloat() / tasks.size, if (motion) progressSpring else snap(), label = "cooking task progress")
                    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Các bước nấu", style = MaterialTheme.typography.titleLarge, color = KitchenInk,
                                modifier = Modifier.weight(1f).semantics { heading() })
                            Text("$completed/${tasks.size}", style = MaterialTheme.typography.labelLarge, color = KitchenMuted)
                        }
                        LinearProgressIndicator(progress = { progress.value }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                            color = KitchenGreen, trackColor = KitchenGreen.copy(alpha = 0.1f), gapSize = 0.dp, drawStopIndicator = {})
                    }
                }
                item("steps") {
                    KitchenPanel {
                        tasks.forEachIndexed { index, task ->
                            if (index > 0) KitchenRowDivider(start = 64.dp)
                            CookStep(vm, actions, task, index, task.key in done)
                        }
                    }
                }
            }
        }
        // Floating like the reference's "Start Cooking" pill; it stays reachable however far the steps scroll.
        if (main != null && tasks.isNotEmpty()) {
            val cookInteraction = remember { MutableInteractionSource() }
            Surface(onClick = { vm.startCookAlong() }, interactionSource = cookInteraction, color = KitchenGreen, contentColor = Color.White, shape = CircleShape, shadowElevation = 6.dp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp).heightIn(min = 56.dp).pressCompression(cookInteraction).testTag("start-cook-along")) {
                Row(Modifier.padding(start = 20.dp, end = 24.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Outlined.PlayArrow, null, Modifier.size(22.dp))
                    Text("Nấu cùng tôi", style = MaterialTheme.typography.titleSmall)
                }
            }
        }
    }
}

@Composable private fun CookHero(vm: PlannerViewModel, main: Recipe) {
    val saved = main.id in vm.state.favorites
    Box {
        RecipePhoto(main, Modifier.fillMaxWidth().height(210.dp).clip(RoundedCornerShape(24.dp)))
        Row(Modifier.align(Alignment.TopStart).padding(12.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.92f))
            .padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            KitchenIcon(KitchenGlyph.CLOCK, Modifier.size(16.dp), KitchenGreen)
            Text("${vm.engine.minutes(vm.menu)} phút", style = MaterialTheme.typography.labelLarge, color = KitchenGreen)
        }
        Surface(onClick = { vm.toggleFavorite(main.id) }, color = Color.White.copy(alpha = 0.92f), contentColor = KitchenTerracotta, shape = CircleShape,
            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).size(44.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(if (saved) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
                    if (saved) "Bỏ lưu ${main.name}" else "Lưu ${main.name}", Modifier.size(20.dp))
            }
        }
    }
}

@Composable private fun CookIconButton(onClick: () -> Unit, content: @Composable () -> Unit) {
    Surface(onClick = onClick, color = Color.White, shape = CircleShape, border = BorderStroke(1.dp, KitchenCardBorder), modifier = Modifier.size(44.dp)) {
        Box(contentAlignment = Alignment.Center) { content() }
    }
}

@Composable private fun CookPill(text: String, glyph: KitchenGlyph) {
    Row(Modifier.clip(CircleShape).background(Color.White).border(1.dp, KitchenCardBorder, CircleShape).padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        KitchenIcon(glyph, Modifier.size(15.dp), KitchenMuted)
        Text(text, style = MaterialTheme.typography.labelMedium, color = KitchenInk, maxLines = 1)
    }
}

@Composable private fun CookStep(vm: PlannerViewModel, actions: NativeActions, task: CookingTask, index: Int, finished: Boolean) {
    val motion = rememberMotionEnabled()
    val fill by animateColorAsState(if (finished) KitchenGreen else Color.White, tween(180, easing = KitchenFastEase), label = "cooking task marker")
    val borderColor by animateColorAsState(if (finished) KitchenGreen else KitchenCardBorder, tween(180, easing = KitchenFastEase), label = "cooking task border")
    val titleColor by animateColorAsState(if (finished) KitchenMuted else KitchenInk, tween(180, easing = KitchenFastEase), label = "cooking task title")
    val timeColor by animateColorAsState(if (finished) KitchenMuted else KitchenTerracotta, tween(180, easing = KitchenFastEase), label = "cooking task time")
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp).testTag("task-${task.key}"),
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(34.dp).clip(CircleShape).background(fill).border(1.5.dp, borderColor, CircleShape)
            .toggleable(finished, role = Role.Checkbox) { vm.checkTask(task.key) }
            .semantics { contentDescription = "Đã xong ${task.title}" }, contentAlignment = Alignment.Center) {
            if (!finished) {
                Text("${index + 1}", style = MaterialTheme.typography.labelLarge, color = KitchenGreen)
            }
            androidx.compose.animation.AnimatedVisibility(
                visible = finished,
                enter = if (motion) scaleIn(tactileSpring) + fadeIn(tween(160, easing = KitchenFastEase)) else EnterTransition.None,
                exit = if (motion) scaleOut(tween(120, easing = KitchenFastEase)) + fadeOut(tween(120, easing = KitchenFastEase)) else ExitTransition.None,
            ) {
                Icon(Icons.Outlined.Check, null, Modifier.size(18.dp), tint = Color.White)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(task.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f),
                    color = titleColor, textDecoration = if (finished) TextDecoration.LineThrough else null)
                Text(PlannerEngine.time(task.at), style = MaterialTheme.typography.labelLarge, color = timeColor)
            }
            Text(task.detail, style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
            val recipeId = task.recipeId
            if (recipeId != null || task.minutes > 0) Row(Modifier.offset(x = (-10).dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                if (task.minutes > 0) TextButton(onClick = {
                    vm.startTimer(task.minutes, task.title)
                    if (!vm.notifications) actions.notifications()
                }, contentPadding = PaddingValues(horizontal = 10.dp), modifier = Modifier.heightIn(min = 40.dp)) {
                    KitchenIcon(KitchenGlyph.CLOCK, Modifier.size(15.dp), KitchenGreen)
                    Spacer(Modifier.width(6.dp))
                    Text("Hẹn ${task.minutes} phút", style = MaterialTheme.typography.labelLarge)
                }
                if (recipeId != null) TextButton(onClick = { vm.openRecipe(recipeId) }, contentPadding = PaddingValues(horizontal = 10.dp),
                    modifier = Modifier.heightIn(min = 40.dp)) { Text("Xem cách làm", style = MaterialTheme.typography.labelLarge) }
            }
        }
    }
}
