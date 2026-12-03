@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package vn.team03.bepnha

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.LocalDate

/** High-contrast warning/info surfaces (WCAG AA >= 4.5:1 verified in AccessibilityContrastTest). */
val DietConflictBg = KitchenPeach
val DietConflictInk = KitchenTerracotta
val DietWarnBg = Color(0xFFF6ECD4)
val DietWarnInk = Color(0xFF5D4200)
val DietUnverifiedBg = KitchenSoft
val DietUnverifiedInk = KitchenMuted

@Composable
fun DishAssessmentBadges(
    assessment: RecipeAssessment,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    if (!assessment.hasAnyNotice) return
    val shown = if (compact) assessment.issues.take(1) else assessment.issues
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        shown.forEach { issue ->
            DietIssueChip(issue, compact = compact)
        }
        if (compact && assessment.issues.size > 1) {
            Text(
                "+${assessment.issues.size - 1} lưu ý khác",
                style = MaterialTheme.typography.labelSmall,
                color = KitchenMuted,
            )
        }
    }
}

@Composable
fun DietIssueChip(issue: DietIssue, modifier: Modifier = Modifier, compact: Boolean = false) {
    val (bg, ink, icon) = when (issue.severity) {
        IssueSeverity.BLOCK -> Triple(DietConflictBg, DietConflictInk, Icons.Outlined.Warning)
        IssueSeverity.WARN -> Triple(DietWarnBg, DietWarnInk, Icons.Outlined.Info)
        IssueSeverity.UNVERIFIED -> Triple(DietUnverifiedBg, DietUnverifiedInk, Icons.Outlined.Info)
    }
    Surface(
        modifier = modifier.testTag("diet-issue-${issue.severity.name.lowercase()}"),
        color = bg,
        contentColor = ink,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, ink.copy(alpha = 0.25f)),
    ) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(15.dp).padding(top = 1.dp), tint = ink)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    issue.message,
                    style = MaterialTheme.typography.labelMedium,
                    color = ink,
                    maxLines = if (compact) 2 else 4,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!compact && !issue.detail.isNullOrBlank()) {
                    Text(
                        issue.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = ink.copy(alpha = 0.85f),
                    )
                }
            }
        }
    }
}

@Composable
fun ConflictSwapConfirmDialog(
    recipe: Recipe,
    assessment: RecipeAssessment,
    onDismiss: () -> Unit,
    onConfirmOverride: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Món này xung đột hồ sơ ăn uống") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${recipe.name} có các lưu ý sau:")
                assessment.issues.forEach { issue ->
                    DietIssueChip(issue)
                }
                Text(
                    "Bạn có chắc vẫn muốn chọn món này cho bữa ăn không?",
                    style = MaterialTheme.typography.bodySmall,
                    color = KitchenMuted,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("conflict-choose-other")) {
                Text("Chọn món khác")
            }
        },
        dismissButton = {
            TextButton(onClick = onConfirmOverride, modifier = Modifier.testTag("conflict-confirm-override")) {
                Text("Vẫn chọn", color = DietConflictInk)
            }
        },
    )
}

@Composable
fun WeekConflictReviewSheet(
    conflicts: List<MealConflictSummary>,
    today: LocalDate,
    onSwapDish: (LocalDate, Meal, Int) -> Unit,
    onDismiss: () -> Unit,
    onAutoResolve: () -> Unit = {},
) {
    val motion = rememberMotionEnabled()
    val priorityConflicts = remember(conflicts) {
        conflicts.filterNot { it.isOnlySeasoningNotices }
            .sortedWith(compareByDescending<MealConflictSummary> { it.hasHardConflict }.thenByDescending { it.hasWarnings })
    }
    val seasoningOnlyConflicts = remember(conflicts) { conflicts.filter { it.isOnlySeasoningNotices } }
    var showSeasoning by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Các bữa cần xem lại",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            FilledTonalIconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "Đóng") }
        }
        Spacer(Modifier.height(6.dp))
        if (conflicts.isEmpty()) {
            Text("Tất cả các bữa trong tuần đều phù hợp hồ sơ hiện tại.", color = KitchenGreen)
            Spacer(Modifier.height(24.dp))
        } else {
            val subtitle = when {
                priorityConflicts.isNotEmpty() && seasoningOnlyConflicts.isNotEmpty() ->
                    "Có ${priorityConflicts.size} bữa cần xem xét đổi món (${seasoningOnlyConflicts.size} bữa khác chỉ cần kiểm tra nhãn gia vị)."
                priorityConflicts.isNotEmpty() ->
                    "Có ${priorityConflicts.size} bữa trong tuần vướng hồ sơ mới. Bấm Đổi món để chọn món thay thế ngay."
                else ->
                    "Không có món nào xung đột. ${seasoningOnlyConflicts.size} bữa bên dưới chỉ cần kiểm tra nhãn nước mắm hoặc nước tương khi nấu."
            }
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = KitchenMuted)
            Spacer(Modifier.height(12.dp))
            if (priorityConflicts.any { it.hasHardConflict }) {
                KitchenButton(onClick = onAutoResolve,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("review-auto-resolve")) {
                    Text("Tự động đổi tất cả món xung đột")
                }
                Spacer(Modifier.height(12.dp))
            }
            LazyColumn(
                Modifier.fillMaxWidth().heightIn(max = 460.dp).testTag("conflict-review-list"),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(priorityConflicts, key = { "${it.date}|${it.meal.value}" }) { summary ->
                    ConflictSummaryCard(summary, today, onSwapDish, kitchenItemModifier(motion))
                }
                if (seasoningOnlyConflicts.isNotEmpty()) {
                    item(key = "seasoning-only-group") {
                        val toggleInteraction = remember { MutableInteractionSource() }
                        KitchenCard(
                            Modifier.let { if (motion) it.animateContentSize(layoutSpring) else it },
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        "${seasoningOnlyConflicts.size} bữa chỉ có lưu ý nhãn gia vị",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = KitchenInk,
                                    )
                                    Text(
                                        "Kiểm tra nhãn nước mắm/nước tương không thêm đường khi nấu.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = KitchenMuted,
                                    )
                                }
                                TextButton(
                                    onClick = { showSeasoning = !showSeasoning },
                                    interactionSource = toggleInteraction,
                                    modifier = Modifier.pressCompression(toggleInteraction).testTag("toggle-seasoning-reviews"),
                                ) {
                                    Text(if (showSeasoning) "Thu gọn" else "Xem")
                                    Spacer(Modifier.width(4.dp))
                                    Icon(
                                        if (showSeasoning) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            KitchenReveal(visible = showSeasoning, label = "seasoning conflicts") {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    seasoningOnlyConflicts.forEach { summary ->
                                        HorizontalDivider(color = KitchenLine)
                                        ConflictSummaryBody(summary, today, onSwapDish)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConflictSummaryCard(
    summary: MealConflictSummary,
    today: LocalDate,
    onSwapDish: (LocalDate, Meal, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    KitchenCard(modifier) {
        ConflictSummaryBody(summary, today, onSwapDish)
    }
}

@Composable
private fun ConflictSummaryBody(
    summary: MealConflictSummary,
    today: LocalDate,
    onSwapDish: (LocalDate, Meal, Int) -> Unit,
) {
    Text(
        "${summary.meal.title} · ${PlannerEngine.dayLabel(summary.date, today)} (${PlannerEngine.shortDate(summary.date)})",
        style = MaterialTheme.typography.titleMedium,
        color = KitchenGreen,
    )
    summary.mealIssues.forEach { issue -> DietIssueChip(issue) }
    summary.dishes.forEach { dish ->
        HorizontalDivider(color = KitchenLine)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(dish.recipe.name, style = MaterialTheme.typography.titleSmall)
                    Text(dish.recipe.kind.label, style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
                }
                val swapInteraction = remember { MutableInteractionSource() }
                OutlinedButton(
                    onClick = { onSwapDish(summary.date, summary.meal, dish.index) },
                    interactionSource = swapInteraction,
                    modifier = Modifier.heightIn(min = 44.dp).pressCompression(swapInteraction)
                        .testTag("review-swap-${summary.date}-${summary.meal.value}-${dish.index}"),
                    border = BorderStroke(1.dp, DietConflictInk.copy(alpha = 0.5f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Icon(Icons.Outlined.Refresh, null, Modifier.size(16.dp), tint = DietConflictInk)
                    Spacer(Modifier.width(4.dp))
                    Text("Đổi món", color = DietConflictInk)
                }
            }
            DishAssessmentBadges(dish.assessment)
        }
    }
}
