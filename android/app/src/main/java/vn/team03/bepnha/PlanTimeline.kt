@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package vn.team03.bepnha

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import java.time.LocalTime

private val TimelineSection = Color(0xFFEEEBE3)
private val TimelineTrack = Color(0xFFD9D2C4)

/** Distance from the list's padded edge to the centre of the timeline track. */
private val TrackX = 12.dp
/** Left edge of each meal section, leaving room for the track and its markers. */
private val SectionStart = 32.dp
/** Half the meal header's height, so the marker and the track's start line up with the title. */
private val HeaderCenter = 28.dp

@Composable fun WeekScreen(vm: PlannerViewModel) {
    val week = vm.planWeekMode
    Column(Modifier.fillMaxSize()) {
        PlanModeTabs(week, vm::setPlanWeek, Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 4.dp))
        KitchenContentTransition(
            target = week,
            label = "plan mode",
            modifier = Modifier.weight(1f).fillMaxWidth(),
            horizontal = true,
            animateSize = false,
            direction = { from, to -> if (to && !from) 1 else -1 },
        ) { isWeek ->
            if (isWeek) WeekOverview(vm, Modifier.fillMaxSize()) else DayTimeline(vm, Modifier.fillMaxSize())
        }
    }
}

@Composable private fun PlanModeTabs(week: Boolean, onWeek: (Boolean) -> Unit, modifier: Modifier) {
    val motion = rememberMotionEnabled()
    val indicator by animateFloatAsState(
        targetValue = if (week) 1f else 0f,
        animationSpec = if (motion) selectionSpring else snap(),
        label = "plan mode pill",
    )
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(TimelineSection).padding(4.dp)
            .drawBehind {
                val gap = 4.dp.toPx()
                val width = ((size.width - gap) / 2f).coerceAtLeast(0f)
                val start = indicator.coerceIn(0f, 1f) * (width + gap)
                val left = if (layoutDirection == LayoutDirection.Ltr) start else size.width - width - start
                drawRoundRect(KitchenGreen, Offset(left, 0f), Size(width, size.height), CornerRadius(9.dp.toPx()))
            }.selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        listOf("Theo ngày" to false, "Cả tuần" to true).forEach { (label, value) ->
            val active = week == value
            val interaction = remember { MutableInteractionSource() }
            val textColor by animateColorAsState(
                if (active) Color.White else KitchenMuted,
                tween(180, easing = KitchenFastEase),
                label = "plan tab text",
            )
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(9.dp))
                    .selectable(active, interactionSource = interaction, indication = null, role = Role.Tab) { onWeek(value) }
                    .pressCompression(interaction)
                    .testTag(if (value) "plan-week" else "plan-day"),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = MaterialTheme.typography.labelLarge, color = textColor)
            }
        }
    }
}

@Composable private fun DayTimeline(vm: PlannerViewModel, modifier: Modifier) {
    val date = vm.state.date
    val now = remember(date) { LocalTime.now() }
    LazyColumn(modifier.fillMaxSize().testTag("plan-timeline"), contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp)) {
        item("month") {
            Text("Tháng ${date.monthValue}, ${date.year}", style = MaterialTheme.typography.titleLarge, color = KitchenInk,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp).semantics { heading() })
        }
        item("dates") { KitchenDateStrip(vm, mealFilter = null) }
        item("gap") { Spacer(Modifier.height(20.dp)) }
        items(Meal.entries, key = { "timeline-${it.value}" }) { meal ->
            val done = date < vm.today || (date == vm.today && now > vm.state.profile.time(meal))
            TimelineMeal(vm, meal, done, first = meal == Meal.entries.first(), last = meal == Meal.entries.last())
        }
    }
}

@Composable private fun TimelineMeal(vm: PlannerViewModel, meal: Meal, done: Boolean, first: Boolean, last: Boolean) {
    val motion = rememberMotionEnabled()
    val dishes = vm.engine.menu(vm.state, meal = meal)
    val people = vm.state.profile.people
    val mealAssessment = remember(dishes, vm.state.diet, people, vm.state.date, meal) { vm.assessMeal(vm.state.date, meal) }
    var menuOpen by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp).drawBehind {
        // One continuous track from the first meal's marker down past the last card.
        val x = TrackX.toPx()
        drawLine(TimelineTrack, Offset(x, if (first) HeaderCenter.toPx() else 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx())
    }) {
        KitchenPanel(
            Modifier.padding(start = SectionStart, bottom = if (last) 0.dp else 14.dp)
                .let { if (motion) it.animateContentSize(layoutSpring) else it }
                .testTag("timeline-${meal.value}"),
        ) {
            Box(Modifier.fillMaxWidth().height(HeaderCenter * 2).padding(start = 16.dp, end = 4.dp)) {
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    Text(meal.title, style = MaterialTheme.typography.titleMedium, color = KitchenInk,
                        modifier = Modifier.semantics { heading() })
                    Text("  ${vm.state.profile.time(meal)}", style = MaterialTheme.typography.bodySmall, color = KitchenMuted,
                        modifier = Modifier.weight(1f))
                    if (dishes.isNotEmpty()) {
                        Text(PlannerEngine.caloriesLabel(vm.engine.calories(dishes)), style = MaterialTheme.typography.labelLarge, color = KitchenGreen)
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }, enabled = dishes.isNotEmpty(),
                            modifier = Modifier.testTag("timeline-menu-${meal.value}")) {
                            Icon(Icons.Outlined.MoreVert, "Tùy chọn ${meal.title.lowercase(PlannerEngine.locale)}", tint = KitchenMuted)
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            dishes.forEachIndexed { index, recipe ->
                                DropdownMenuItem(text = { Text("Đổi ${recipe.name.lowercase(PlannerEngine.locale)}") },
                                    onClick = { menuOpen = false; vm.selectMeal(meal); vm.openSwap(index) })
                            }
                        }
                    }
                }
            }
            if (dishes.isEmpty()) {
                Text("Chưa có thực đơn phù hợp.", Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp), color = KitchenMuted)
            }
            if (mealAssessment.mealIssues.isNotEmpty()) {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    mealAssessment.mealIssues.forEach { issue -> DietIssueChip(issue, compact = true) }
                }
            }
            dishes.forEachIndexed { index, recipe ->
                KitchenRowDivider()
                TimelineDish(vm, meal, index, recipe)
            }
        }
        // Drawn outside the panel, which clips its own content.
        MealMarker(done, Modifier.offset(x = TrackX - 11.dp, y = HeaderCenter - 11.dp))
    }
}

@Composable private fun MealMarker(done: Boolean, modifier: Modifier) {
    val motion = rememberMotionEnabled()
    val fill by animateColorAsState(if (done) KitchenGreen else KitchenPaper, tween(200, easing = KitchenFastEase), label = "meal marker")
    Box(modifier.size(22.dp).background(fill, CircleShape)
        .border(2.dp, KitchenGreen, CircleShape), contentAlignment = Alignment.Center) {
        AnimatedVisibility(
            visible = done,
            enter = if (motion) scaleIn(tactileSpring) + fadeIn(tween(160, easing = KitchenFastEase)) else EnterTransition.None,
            exit = if (motion) scaleOut(tween(120, easing = KitchenFastEase)) + fadeOut(tween(120, easing = KitchenFastEase)) else ExitTransition.None,
        ) {
            Icon(Icons.Outlined.Check, "Đã qua giờ ăn", Modifier.size(14.dp), tint = Color.White)
        }
    }
}

@Composable private fun TimelineDish(vm: PlannerViewModel, meal: Meal, index: Int, recipe: Recipe) {
    val assessment = remember(recipe.id, vm.state.diet, vm.state.date, meal) { vm.assessRecipe(recipe, vm.state.date, meal) }
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { vm.openRecipe(recipe.id) }
        .padding(horizontal = 16.dp, vertical = 10.dp).testTag("timeline-dish-${recipe.id}"),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RecipePhoto(recipe, Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(recipe.name, style = MaterialTheme.typography.titleSmall, color = KitchenInk, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${recipe.kind.label} · ${recipe.minutes} phút · ${PlannerEngine.caloriesLabel(recipe.calories)}",
                    style = MaterialTheme.typography.bodySmall, color = KitchenMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (assessment.blocked) {
                TextButton(
                    onClick = { vm.openMealSwap(vm.state.date, meal, index) },
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier.testTag("timeline-swap-${meal.value}-${recipe.id}"),
                ) { Text("Đổi món", color = DietConflictInk) }
            }
        }
        if (assessment.hasAnyNotice) {
            DishAssessmentBadges(assessment, compact = true)
        }
    }
}
