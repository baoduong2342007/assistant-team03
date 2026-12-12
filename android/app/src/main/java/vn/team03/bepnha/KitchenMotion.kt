package vn.team03.bepnha

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

internal sealed interface PlannerPage {
    data class ScreenPage(val screen: Screen) : PlannerPage
    data object Chat : PlannerPage
    data object Cooking : PlannerPage
}

private val PlannerPage.isDetail: Boolean
    get() = this !is PlannerPage.ScreenPage || screen.isDetail

/** Hero core destinations opened from Home Bento cards use vertical expand / container-like motion. */
private val PlannerPage.isHeroCore: Boolean
    get() = this is PlannerPage.Chat || this is PlannerPage.Cooking ||
        (this is PlannerPage.ScreenPage && screen == Screen.COOK)

internal enum class MotionLevel { FULL, CALM, NONE }

/** Elder-friendly simplified UI flag; calms spatial transitions down to short cross-fades. */
val LocalSimpleMode = staticCompositionLocalOf { false }

internal val KitchenFastEase = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
internal val tabSpring = spring<Float>(dampingRatio = 0.92f, stiffness = 460f, visibilityThreshold = 0.001f)
internal val routeSpring = spring<Float>(dampingRatio = 0.88f, stiffness = 400f, visibilityThreshold = 0.001f)
internal val tactileSpring = spring<Float>(dampingRatio = 0.72f, stiffness = 520f, visibilityThreshold = 0.001f)
internal val selectionSpring = spring<Float>(dampingRatio = 0.84f, stiffness = 560f)
internal val progressSpring = spring<Float>(dampingRatio = 0.88f, stiffness = 420f)
internal val layoutSpring = spring<IntSize>(dampingRatio = 0.9f, stiffness = 420f)
internal val placementSpring = spring<IntOffset>(dampingRatio = 0.9f, stiffness = 420f)
internal const val ComponentMotionMillis = 200

@Composable
internal fun rememberMotionLevel(): MotionLevel {
    val systemEnabled = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor != 0f
    if (!systemEnabled) return MotionLevel.NONE
    return if (LocalSimpleMode.current) MotionLevel.CALM else MotionLevel.FULL
}

@Composable
internal fun rememberMotionEnabled(): Boolean = rememberMotionLevel() != MotionLevel.NONE

internal fun LazyItemScope.kitchenItemModifier(motion: Boolean): Modifier =
    if (motion) Modifier.animateItem(
        fadeInSpec = tween(220, easing = KitchenFastEase),
        fadeOutSpec = tween(140, easing = KitchenFastEase),
        placementSpec = placementSpring,
    ) else Modifier

@Composable
internal fun Modifier.pressCompression(vararg interactions: MutableInteractionSource): Modifier {
    val level = rememberMotionLevel()
    val pressed = interactions.map { it.collectIsPressedAsState() }.any { it.value }
    val scale by animateFloatAsState(
        targetValue = if (pressed && level == MotionLevel.FULL) 0.965f else 1f,
        animationSpec = tactileSpring,
        label = "press scale",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

internal fun Modifier.inactiveContent(inactive: Boolean): Modifier {
    if (!inactive) return this
    return clearAndSetSemantics { hideFromAccessibility() }
        .focusProperties { canFocus = false }
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                }
            }
        }
}

/**
 * Scroll-driven visibility state for the floating 4-tab Bottom Bar.
 * Scrolling down smoothly slides the bar away; scrolling up or switching tabs brings it straight back.
 */
internal class BottomBarScrollState(
    private val hideThresholdPx: Float,
    private val showThresholdPx: Float,
) {
    var visible by mutableStateOf(true)
        private set
    private var accumulated = 0f

    fun show() {
        accumulated = 0f
        visible = true
    }

    val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            val dy = available.y
            if (dy == 0f) return Offset.Zero
            // Reset accumulator on direction reversal so tiny jitters do not flap visibility.
            if ((dy < 0f && accumulated > 0f) || (dy > 0f && accumulated < 0f)) accumulated = 0f
            accumulated += dy
            if (accumulated < -hideThresholdPx && visible) {
                visible = false
                accumulated = 0f
            } else if (accumulated > showThresholdPx && !visible) {
                visible = true
                accumulated = 0f
            }
            return Offset.Zero
        }
    }
}

@Composable
internal fun rememberBottomBarScrollState(resetKey: Any?): BottomBarScrollState {
    val density = LocalDensity.current
    val hidePx = with(density) { 22.dp.toPx() }
    val showPx = with(density) { 12.dp.toPx() }
    val state = remember(hidePx, showPx) { BottomBarScrollState(hidePx, showPx) }
    LaunchedEffect(resetKey) { state.show() }
    return state
}

@Composable
internal fun <T> KitchenContentTransition(
    target: T,
    label: String,
    modifier: Modifier = Modifier,
    horizontal: Boolean = false,
    animateSize: Boolean = true,
    direction: ((T, T) -> Int)? = null,
    content: @Composable (T) -> Unit,
) {
    val level = rememberMotionLevel()
    val layoutDirection = LocalLayoutDirection.current
    val shift = with(LocalDensity.current) { 12.dp.roundToPx() }
    AnimatedContent(
        targetState = target,
        modifier = modifier.clipToBounds(),
        transitionSpec = {
            when (level) {
                MotionLevel.NONE -> (EnterTransition.None togetherWith ExitTransition.None).using(null)
                MotionLevel.CALM -> (fadeIn(tween(160, easing = KitchenFastEase)) togetherWith
                    fadeOut(tween(120, easing = KitchenFastEase))).using(null)
                MotionLevel.FULL -> {
                    val enterFade = fadeIn(tween(220, easing = KitchenFastEase))
                    val exitFade = fadeOut(tween(140, easing = KitchenFastEase))
                    val dir = direction?.invoke(initialState, targetState) ?: 0
                    val rtlSign = if (horizontal && layoutDirection == LayoutDirection.Rtl) -1 else 1
                    val offset = dir * shift * rtlSign
                    val enter = when {
                        offset == 0 -> enterFade
                        horizontal -> enterFade + slideInHorizontally(tween(220, easing = KitchenFastEase)) { offset }
                        else -> enterFade + slideInVertically(tween(220, easing = KitchenFastEase)) { offset }
                    }
                    val exit = when {
                        offset == 0 -> exitFade
                        horizontal -> exitFade + slideOutHorizontally(tween(140, easing = KitchenFastEase)) { -offset }
                        else -> exitFade + slideOutVertically(tween(140, easing = KitchenFastEase)) { -offset }
                    }
                    (enter togetherWith exit).using(
                        if (animateSize) SizeTransform(clip = true) { _, _ -> layoutSpring } else null,
                    )
                }
            }
        },
        label = label,
    ) { value ->
        Box(Modifier.inactiveContent(value != target)) { content(value) }
    }
}

@Composable
internal fun KitchenReveal(
    visible: Boolean,
    modifier: Modifier = Modifier,
    label: String = "kitchen reveal",
    content: @Composable AnimatedVisibilityScope.() -> Unit,
) {
    val level = rememberMotionLevel()
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = when (level) {
            MotionLevel.NONE -> EnterTransition.None
            MotionLevel.CALM -> fadeIn(tween(160, easing = KitchenFastEase))
            MotionLevel.FULL -> expandVertically(layoutSpring) + fadeIn(tween(220, easing = KitchenFastEase))
        },
        exit = when (level) {
            MotionLevel.NONE -> ExitTransition.None
            MotionLevel.CALM -> fadeOut(tween(120, easing = KitchenFastEase))
            MotionLevel.FULL -> shrinkVertically(layoutSpring) + fadeOut(tween(140, easing = KitchenFastEase))
        },
        label = label,
        content = content,
    )
}

/** Dual subtle breathing pulse rings for active voice listening / Gemini Live in CookAlong. */
@Composable
internal fun VoicePulseRing(
    active: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    content: @Composable () -> Unit,
) {
    val level = rememberMotionLevel()
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        if (active && level == MotionLevel.FULL) {
            val infinite = rememberInfiniteTransition(label = "voice pulse")
            val progress by infinite.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Restart),
                label = "pulse ring",
            )
            Box(
                Modifier.size(size)
                    .graphicsLayer {
                        val s = 0.85f + progress * 0.55f
                        scaleX = s
                        scaleY = s
                        alpha = (1f - progress) * 0.35f
                    }
                    .clip(CircleShape)
                    .background(color),
            )
        }
        content()
    }
}

/** Smoothly rolls each changing digit vertically for countdown timers. */
@Composable
internal fun RollingDigitsText(
    text: String,
    style: TextStyle,
    color: Color = Color.Unspecified,
    modifier: Modifier = Modifier,
) {
    val level = rememberMotionLevel()
    if (level != MotionLevel.FULL) {
        Text(text, modifier = modifier, style = style, color = color)
        return
    }
    Row(modifier.clearAndSetSemantics { this.text = AnnotatedString(text) }) {
        text.forEachIndexed { idx, ch ->
            AnimatedContent(
                targetState = ch,
                transitionSpec = {
                    (slideInVertically(tween(180, easing = KitchenFastEase)) { -it / 2 } + fadeIn(tween(150))) togetherWith
                        (slideOutVertically(tween(140, easing = KitchenFastEase)) { it / 2 } + fadeOut(tween(120)))
                },
                label = "timer-digit-$idx",
            ) { digit ->
                Text(digit.toString(), style = style, color = color)
            }
        }
    }
}

@Composable
internal fun PlannerMotionHost(
    page: PlannerPage,
    backDestination: PlannerPage?,
    backEnabled: Boolean,
    returning: Boolean = false,
    onBack: () -> Unit,
    screenStates: SaveableStateHolder,
    contentPadding: PaddingValues,
    content: @Composable (PlannerPage, Boolean) -> Unit,
) {
    val state = remember { SeekableTransitionState(page) }
    val transition = rememberTransition(state, label = "planner page")
    val level = rememberMotionLevel()
    val motion = level != MotionLevel.NONE
    val latestPage by rememberUpdatedState(page)
    val latestDestination by rememberUpdatedState(backDestination)
    val latestBackEnabled by rememberUpdatedState(backEnabled)
    val latestBack by rememberUpdatedState(onBack)
    var seekingFrom by remember { mutableStateOf<PlannerPage?>(null) }
    val previousPadding = remember { mutableStateMapOf<PlannerPage, PaddingValues>() }
    val direction = LocalLayoutDirection.current
    val dirSign = if (direction == LayoutDirection.Ltr) 1 else -1
    val tabShift = with(LocalDensity.current) { 14.dp.roundToPx() } * dirSign
    val heroShift = with(LocalDensity.current) { 28.dp.roundToPx() }

    PredictiveBackHandler(enabled = backEnabled && backDestination != null) { events ->
        val from = latestPage
        val target = latestDestination
        try {
            events.collect { event ->
                if (target != null && level == MotionLevel.FULL && latestBackEnabled && latestPage == from && latestDestination == target) {
                    if (seekingFrom == null) {
                        seekingFrom = from
                        state.snapTo(from)
                    }
                    state.seekTo(event.progress, target)
                }
            }
            if (target != null && latestBackEnabled && latestPage == from && latestDestination == target) {
                latestBack()
            }
        } finally {
            seekingFrom = null
        }
    }

    LaunchedEffect(page, seekingFrom, motion) {
        when {
            !motion -> state.snapTo(page)
            seekingFrom == page -> Unit
            state.currentState != page -> {
                val detail = state.currentState.isDetail || page.isDetail
                state.animateTo(page, if (detail) routeSpring else tabSpring)
            }
            state.targetState != page -> {
                coroutineScope {
                    animate(state.fraction, 0f, animationSpec = routeSpring) { fraction, _ ->
                        launch(start = CoroutineStart.UNDISPATCHED) { state.seekTo(fraction.coerceIn(0f, 1f)) }
                    }
                }
                state.snapTo(page)
            }
        }
    }

    transition.AnimatedContent(
        modifier = Modifier.fillMaxSize().clipToBounds(),
        transitionSpec = {
            when (level) {
                MotionLevel.NONE -> (EnterTransition.None togetherWith ExitTransition.None).using(null)
                MotionLevel.CALM -> (fadeIn(tween(160, easing = KitchenFastEase)) togetherWith
                    fadeOut(tween(120, easing = KitchenFastEase))).using(null)
                MotionLevel.FULL -> {
                    val detail = initialState.isDetail || targetState.isDetail
                    val isReturning = returning || seekingFrom != null || (initialState.isDetail && !targetState.isDetail)
                    val isHeroTransition = (targetState.isHeroCore && !initialState.isDetail) ||
                        (initialState.isHeroCore && !targetState.isDetail)
                    // Predictive Back seek drives fraction directly; linear inner tween keeps finger tracking 1:1.
                    val curve = if (seekingFrom != null) LinearEasing else KitchenFastEase
                    when {
                        // Layer 2: Opening/closing Hero Core destinations (Hỏi bếp, Nấu cùng tôi) with vertical expand.
                        isHeroTransition -> {
                            val duration = 260
                            if (isReturning) {
                                val enter = fadeIn(tween(duration, easing = curve), initialAlpha = 0.88f) +
                                    scaleIn(tween(duration, easing = curve), initialScale = 0.97f)
                                val exit = fadeOut(tween(200, easing = curve)) +
                                    scaleOut(tween(220, easing = curve), targetScale = 0.94f) +
                                    slideOutVertically(tween(220, easing = curve)) { heroShift }
                                ContentTransform(enter, exit, targetContentZIndex = -1f, sizeTransform = null)
                            } else {
                                val enter = fadeIn(tween(duration, easing = curve)) +
                                    scaleIn(tween(duration, easing = curve), initialScale = 0.94f) +
                                    slideInVertically(tween(duration, easing = curve)) { heroShift }
                                val exit = fadeOut(tween(200, easing = curve)) +
                                    scaleOut(tween(220, easing = curve), targetScale = 0.97f)
                                ContentTransform(enter, exit, targetContentZIndex = 1f, sizeTransform = null)
                            }
                        }
                        // Layer 3: Drill-down sub-pages (Profile sub-pages, CookPlan, CookAlong) with horizontal parallax.
                        detail -> {
                            val duration = 260
                            if (isReturning) {
                                val enter = fadeIn(tween(duration, easing = curve), initialAlpha = 0.85f) +
                                    slideInHorizontally(tween(duration, easing = curve)) { -it / 4 * dirSign } +
                                    scaleIn(tween(duration, easing = curve), initialScale = 0.97f)
                                val exit = fadeOut(tween(duration, easing = curve)) +
                                    slideOutHorizontally(tween(duration, easing = curve)) { it * dirSign }
                                ContentTransform(enter, exit, targetContentZIndex = -1f, sizeTransform = null)
                            } else {
                                val enter = fadeIn(tween(duration, easing = curve)) +
                                    slideInHorizontally(tween(duration, easing = curve)) { it * dirSign }
                                val exit = fadeOut(tween(duration, easing = curve)) +
                                    slideOutHorizontally(tween(duration, easing = curve)) { -it / 4 * dirSign } +
                                    scaleOut(tween(duration, easing = curve), targetScale = 0.97f)
                                ContentTransform(enter, exit, targetContentZIndex = 1f, sizeTransform = null)
                            }
                        }
                        // Layer 1: Top-level 4-tab switching (Trang chủ ↔ Thực đơn ↔ Đi chợ ↔ Cá nhân).
                        else -> {
                            val duration = 210
                            val fromOrdinal = (initialState as? PlannerPage.ScreenPage)?.screen?.ordinal ?: 0
                            val toOrdinal = (targetState as? PlannerPage.ScreenPage)?.screen?.ordinal ?: 0
                            val forward = toOrdinal >= fromOrdinal
                            val offset = if (forward) tabShift else -tabShift
                            val enter = fadeIn(tween(duration, easing = KitchenFastEase)) +
                                slideInHorizontally(tween(duration, easing = KitchenFastEase)) { offset }
                            val exit = fadeOut(tween(150, easing = KitchenFastEase)) +
                                slideOutHorizontally(tween(150, easing = KitchenFastEase)) { -offset }
                            (enter togetherWith exit).using(null)
                        }
                    }
                }
            }
        },
    ) { destination ->
        val active = destination == page
        val key = when (destination) {
            PlannerPage.Chat -> "assistant"
            PlannerPage.Cooking -> "cook-along"
            is PlannerPage.ScreenPage -> destination.screen.name
        }
        val padding = if (active) contentPadding else previousPadding[destination] ?: contentPadding
        Box(Modifier.fillMaxSize().inactiveContent(!active).padding(padding).consumeWindowInsets(padding)) {
            screenStates.SaveableStateProvider(key) { content(destination, active) }
        }
    }

    LaunchedEffect(page, contentPadding, direction) {
        snapshotFlow {
            PaddingValues(
                start = contentPadding.calculateStartPadding(direction),
                top = contentPadding.calculateTopPadding(),
                end = contentPadding.calculateEndPadding(direction),
                bottom = contentPadding.calculateBottomPadding(),
            )
        }.collect { previousPadding[page] = it }
    }
}
