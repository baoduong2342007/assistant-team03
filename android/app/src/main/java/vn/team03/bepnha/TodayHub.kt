package vn.team03.bepnha

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** The three sub-tabs of "Hôm nay", in display order. */
internal val TodayHubScreens = listOf(Screen.TODAY, Screen.SHOPPING, Screen.COOK)

private val Screen.hubLabel: String
    get() = when (this) {
        Screen.SHOPPING -> "Đi chợ"
        Screen.COOK -> "Vào bếp"
        else -> "Khám phá"
    }

/** The page a screen is drawn on: the "Hôm nay" sub-tabs share the TODAY page. */
internal val Screen.page: PlannerPage
    get() = PlannerPage.ScreenPage(if (isTodayHub) Screen.TODAY else this)

/** Sub-tab switcher drawn inside the green home header: a white pill slides under the selected tab. */
@Composable fun TodayHubTabs(selected: Screen, onSelect: (Screen) -> Unit) {
    val motion = rememberMotionEnabled()
    val index = TodayHubScreens.indexOf(selected).coerceAtLeast(0)
    val indicator by animateFloatAsState(index.toFloat(), if (motion) selectionSpring else snap(), label = "hub tab indicator")
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 12.dp)
            .background(Color.White.copy(alpha = 0.16f), shape)
            .padding(4.dp)
            .drawBehind {
                val count = TodayHubScreens.size
                val width = size.width / count
                val start = indicator.coerceIn(0f, (count - 1).toFloat()) * width
                val left = if (layoutDirection == LayoutDirection.Ltr) start else size.width - width - start
                drawRoundRect(Color.White, Offset(left, 0f), Size(width, size.height), CornerRadius(11.dp.toPx()))
            }
            .selectableGroup(),
    ) {
        TodayHubScreens.forEach { screen ->
            val active = screen == selected
            val interaction = remember { MutableInteractionSource() }
            val color by animateColorAsState(if (active) KitchenGreen else Color.White, tween(180, easing = KitchenFastEase), label = "hub tab text")
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(11.dp))
                    .selectable(active, interactionSource = interaction, indication = LocalIndication.current, role = Role.Tab) { onSelect(screen) }
                    .testTag(if (screen == Screen.TODAY) "hub-tab-today" else "tab-${screen.name.lowercase()}"),
                contentAlignment = Alignment.Center,
            ) {
                Text(screen.hubLabel, style = MaterialTheme.typography.labelLarge, color = color, textAlign = TextAlign.Center,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * "Hôm nay" with its three sub-tabs. Each keeps its own scroll position; switching slides sideways in tab order.
 * Shopping and cooking sit on the paper background under a short green band that continues the header.
 */
@Composable fun TodayHub(vm: PlannerViewModel, actions: NativeActions) {
    // Keep the last active hub sub-tab while TodayHub animates out to another screen (e.g. Thực đơn, Gia đình).
    var lastSub by rememberSaveable { mutableStateOf(vm.screen.takeIf { it.isTodayHub } ?: Screen.TODAY) }
    val sub = vm.screen.takeIf { it.isTodayHub } ?: lastSub
    SideEffect { if (vm.screen.isTodayHub && lastSub != vm.screen) lastSub = vm.screen }
    val states = rememberSaveableStateHolder()
    val band by animateDpAsState(if (sub == Screen.TODAY) 0.dp else 20.dp, tween(240, easing = KitchenFastEase), label = "hub band")
    Column(Modifier.fillMaxSize().background(if (sub == Screen.TODAY) Color.White else KitchenPaper)) {
        if (band > 0.dp) Box(Modifier.fillMaxWidth().height(band)
            .background(KitchenGreen, RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp)))
        KitchenContentTransition(
            target = sub,
            label = "today hub",
            modifier = Modifier.fillMaxWidth().weight(1f),
            horizontal = true,
            animateSize = false,
            direction = { from, to -> TodayHubScreens.indexOf(to).compareTo(TodayHubScreens.indexOf(from)) },
        ) { shown ->
            Box(Modifier.fillMaxSize().background(if (shown == Screen.TODAY) Color.White else KitchenPaper)) {
                states.SaveableStateProvider(shown.name) {
                    when (shown) {
                        Screen.SHOPPING -> ShoppingScreen(vm, actions)
                        Screen.COOK -> CookScreen(vm, actions)
                        else -> TodayScreen(vm)
                    }
                }
            }
        }
    }
}
