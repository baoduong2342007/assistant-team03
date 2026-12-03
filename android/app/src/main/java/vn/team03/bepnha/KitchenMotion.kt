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
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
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

internal val KitchenFastEase = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
internal val tabSpring = spring<Float>(dampingRatio = 0.92f, stiffness = 460f, visibilityThreshold = 0.001f)
internal val routeSpring = spring<Float>(dampingRatio = 0.88f, stiffness = 400f, visibilityThreshold = 0.001f)
internal val tactileSpring = spring<Float>(dampingRatio = 0.72f, stiffness = 520f, visibilityThreshold = 0.001f)
internal val selectionSpring = spring<Float>(dampingRatio = 0.84f, stiffness = 560f)
internal val progressSpring = spring<Float>(dampingRatio = 0.88f, stiffness = 420f)
internal val layoutSpring = spring<IntSize>(dampingRatio = 0.9f, stiffness = 420f)
internal val placementSpring = spring<IntOffset>(dampingRatio = 0.9f, stiffness = 420f)
internal const val ComponentMotionMillis = 200

internal fun LazyItemScope.kitchenItemModifier(motion: Boolean): Modifier =
    if (motion) Modifier.animateItem(
        fadeInSpec = tween(220, easing = KitchenFastEase),
        fadeOutSpec = tween(140, easing = KitchenFastEase),
        placementSpec = placementSpring,
    ) else Modifier

@Composable
internal fun rememberMotionEnabled(): Boolean =
    rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor != 0f

@Composable
internal fun Modifier.pressCompression(vararg interactions: MutableInteractionSource): Modifier {
    val motion = rememberMotionEnabled()
    val pressed = interactions.map { it.collectIsPressedAsState() }.any { it.value }
    val scale by animateFloatAsState(
        targetValue = if (pressed && motion) 0.965f else 1f,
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
    val motion = rememberMotionEnabled()
    val layoutDirection = LocalLayoutDirection.current
    val shift = with(LocalDensity.current) { 12.dp.roundToPx() }
    AnimatedContent(
        targetState = target,
        modifier = modifier.clipToBounds(),
        transitionSpec = {
            if (!motion) (EnterTransition.None togetherWith ExitTransition.None).using(null)
            else {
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
    val motion = rememberMotionEnabled()
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = if (motion) expandVertically(layoutSpring) + fadeIn(tween(220, easing = KitchenFastEase)) else EnterTransition.None,
        exit = if (motion) shrinkVertically(layoutSpring) + fadeOut(tween(140, easing = KitchenFastEase)) else ExitTransition.None,
        label = label,
        content = content,
    )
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
    val motion = rememberMotionEnabled()
    val latestPage by rememberUpdatedState(page)
    val latestDestination by rememberUpdatedState(backDestination)
    val latestBackEnabled by rememberUpdatedState(backEnabled)
    val latestBack by rememberUpdatedState(onBack)
    var seekingFrom by remember { mutableStateOf<PlannerPage?>(null) }
    val previousPadding = remember { mutableStateMapOf<PlannerPage, PaddingValues>() }
    val direction = LocalLayoutDirection.current
    val dirSign = if (direction == LayoutDirection.Ltr) 1 else -1
    val tabShift = with(LocalDensity.current) { 18.dp.roundToPx() } * dirSign
    val detailShift = with(LocalDensity.current) { 36.dp.roundToPx() } * dirSign

    PredictiveBackHandler(enabled = backEnabled && backDestination != null) { events ->
        val from = latestPage
        val target = latestDestination
        try {
            events.collect { event ->
                if (target != null && motion && latestBackEnabled && latestPage == from && latestDestination == target) {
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
                // Both tab switches and detail routes use springs along the SeekableTransitionState timeline.
                val detail = state.currentState.isDetail || page.isDetail
                state.animateTo(page, if (detail) routeSpring else tabSpring)
            }
            state.targetState != page -> {
                // A cancelled Back gesture leaves the logical page untouched.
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
            if (!motion) (EnterTransition.None togetherWith ExitTransition.None).using(null)
            else {
                val detail = initialState.isDetail || targetState.isDetail
                val isReturning = returning || seekingFrom != null || (initialState.isDetail && !targetState.isDetail)
                if (detail) {
                    val duration = 260
                    if (isReturning) {
                        val enter = fadeIn(tween(duration, easing = LinearEasing), initialAlpha = 0.85f) +
                            scaleIn(tween(duration, easing = LinearEasing), initialScale = 0.97f)
                        val exit = fadeOut(tween(duration, easing = LinearEasing)) +
                            slideOutHorizontally(tween(duration, easing = LinearEasing)) { detailShift }
                        ContentTransform(enter, exit, targetContentZIndex = -1f, sizeTransform = null)
                    } else {
                        val enter = fadeIn(tween(duration, easing = LinearEasing)) +
                            slideInHorizontally(tween(duration, easing = LinearEasing)) { detailShift }
                        val exit = fadeOut(tween(duration, easing = LinearEasing)) +
                            scaleOut(tween(duration, easing = LinearEasing), targetScale = 0.97f)
                        ContentTransform(enter, exit, targetContentZIndex = 1f, sizeTransform = null)
                    }
                } else {
                    val duration = 220
                    val fromOrdinal = (initialState as? PlannerPage.ScreenPage)?.screen?.ordinal ?: 0
                    val toOrdinal = (targetState as? PlannerPage.ScreenPage)?.screen?.ordinal ?: 0
                    val forward = toOrdinal >= fromOrdinal
                    val offset = if (forward) tabShift else -tabShift
                    val enter = fadeIn(tween(duration, easing = LinearEasing)) +
                        slideInHorizontally(tween(duration, easing = LinearEasing)) { offset } +
                        scaleIn(tween(duration, easing = LinearEasing), initialScale = 0.985f)
                    val exit = fadeOut(tween(duration, easing = LinearEasing)) +
                        slideOutHorizontally(tween(duration, easing = LinearEasing)) { -offset } +
                        scaleOut(tween(duration, easing = LinearEasing), targetScale = 0.985f)
                    (enter togetherWith exit).using(null)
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
        // Preserve the measured viewport of an outgoing list when the next page hides the footer.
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
