@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package vn.team03.bepnha

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@Composable fun BepNhaApp(vm: PlannerViewModel, actions: NativeActions) {
    if (vm.appLocked) {
        AppLockScreen(
            errorMessage = vm.appLockError,
            onUnlockClick = {
                actions.authenticate(
                    "Mở khóa Bếp Nhà",
                    "Xác thực bằng vân tay, khuôn mặt hoặc mã khóa máy để tiếp tục",
                    vm::unlockApp,
                    vm::reportAppLockError,
                )
            },
        )
        return
    }
    if (vm.showWelcome) { WelcomeFlow(vm, actions); return }
    if (vm.showOnboardingIntro) {
        OnboardingIntroScreen(
            simpleMode = vm.state.simpleMode,
            onToggleSimpleMode = vm::setSimpleMode,
            onStartSpotlight = { vm.finishOnboardingIntro(startSpotlight = true) },
            onSkip = { vm.finishOnboardingIntro(startSpotlight = false) },
        )
        return
    }
    SyncChoiceDialog(vm)
    key(vm.localDataVersion) { UnlockedPlannerApp(vm, actions) }
}

@Composable private fun UnlockedPlannerApp(vm: PlannerViewModel, actions: NativeActions) {
    val snackbar = remember { SnackbarHostState() }
    val owner = LocalLifecycleOwner.current
    val screenStates = rememberSaveableStateHolder()
    val imeOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    LaunchedEffect(owner, vm, vm.state.timers.size) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) { vm.visibleTick(); delay(if (vm.state.timers.isNotEmpty()) 1000L else 30_000L) }
        }
    }
    LaunchedEffect(vm.message) {
        vm.message?.let { message -> snackbar.showSnackbar(message); vm.clearMessage(message) }
    }
    val cooking = vm.cookAlong != null
    val todayBrowsing = !cooking && !vm.assistantVisible && vm.screen == Screen.TODAY && vm.todayBrowsing
    val bannerlessHome = !cooking && !vm.assistantVisible && vm.screen == Screen.TODAY && !todayBrowsing
    val spotlight = vm.activeHomeSpotlight
    val showBottomBar = !cooking && !vm.assistantVisible && !todayBrowsing && vm.screen.isTopLevel && !imeOpen &&
        (spotlight == null || spotlight == SpotlightStep.BOTTOM_NAV)
    LaunchedEffect(vm.effect, spotlight) {
        val effect = vm.effect ?: return@LaunchedEffect
        if (spotlight != null && (effect is PlannerEffect.Notifications || effect is PlannerEffect.ExactAlarms)) {
            return@LaunchedEffect
        }
        vm.consumeEffect(effect)
        when (effect) {
            is PlannerEffect.Share -> actions.share(effect.text)
            is PlannerEffect.Calendar -> actions.calendar(effect.tasks)
            PlannerEffect.Notifications -> actions.notifications()
            PlannerEffect.ExactAlarms -> actions.exactAlarms()
        }
    }
    val page = when {
        cooking -> PlannerPage.Cooking
        vm.assistantVisible -> PlannerPage.Chat
        else -> PlannerPage.ScreenPage(vm.screen)
    }
    val activeSheet = vm.sheet?.let { SheetPresentation(vm.sheetSessionId, it) }
    var closingSheet by remember(page, vm.notificationVersion) {
        mutableStateOf<SheetPresentation?>(null)
    }
    if (activeSheet != null) SideEffect { closingSheet = activeSheet }
    val shownSheet = activeSheet ?: closingSheet
    val keyboard = LocalSoftwareKeyboardController.current
    val hideTimersForBottomDock = spotlight != null && spotlight != SpotlightStep.BOTTOM_NAV
    val timer = if (vm.assistantVisible || cooking || hideTimersForBottomDock) null else vm.timerUi()

    BackHandler(enabled = todayBrowsing && shownSheet == null && !imeOpen) {
        keyboard?.hide()
        vm.back()
    }
    BackHandler(enabled = spotlight != null && vm.sheet == null && !imeOpen) {
        if (spotlight == SpotlightStep.ASK_MEAL) vm.skipSpotlight() else vm.previousSpotlight()
    }

    val topBarAction: (@Composable () -> Unit)? = when {
        !cooking && !vm.assistantVisible && vm.screen == Screen.PLAN -> ({
            FilledTonalButton(
                onClick = vm::openAssistant,
                shape = CircleShape,
                colors = ButtonDefaults.filledTonalButtonColors(containerColor = KitchenSoft, contentColor = KitchenGreen),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.padding(end = 8.dp).heightIn(min = 38.dp).testTag("plan-ask-assistant"),
            ) {
                KitchenIcon(KitchenGlyph.SPARKLE, Modifier.size(16.dp), KitchenGreen)
                Spacer(Modifier.width(5.dp))
                Text("Hỏi bếp", style = MaterialTheme.typography.labelLarge)
            }
        })
        else -> null
    }

    KitchenFrame(
        title = when {
            cooking -> "Nấu cùng tôi"
            vm.assistantVisible -> "Hỏi Bếp Nhà"
            todayBrowsing -> vm.todayBrowseTitle
            else -> vm.screen.title
        },
        subtitle = if (vm.assistantVisible) "Trợ lý cho bữa cơm nhà"
            else if (!cooking && vm.screen == Screen.COOK) "Hướng dẫn từng bước rảnh tay"
            else null,
        selected = vm.screen,
        hideTopBar = bannerlessHome,
        assistant = vm.assistantVisible || cooking,
        showBack = cooking || vm.assistantVisible || todayBrowsing || vm.screen.isDetail,
        showBottomBar = showBottomBar,
        bottomBarResetKey = listOf(vm.screen, vm.planWeekMode, vm.state.plans.size, vm.state.date, vm.state.meal, spotlight),
        topBarAction = topBarAction,
        padContent = false,
        timer = timer,
        extraTimers = if (!vm.assistantVisible && !cooking && !hideTimersForBottomDock && vm.state.timers.size > 1) ({ TimerBar(vm) }) else null,
        onBack = { keyboard?.hide(); vm.back() },
        onTab = vm::selectTab,
        onCancelTimer = { timer?.let { vm.cancelTimer(it.id) } },
        spotlight = spotlight,
        onSpotlightPrev = vm::previousSpotlight,
        onSpotlightNext = vm::advanceSpotlight,
        onSpotlightSkip = vm::skipSpotlight,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        PlannerMotionHost(
            page = page,
            backDestination = vm.backDestination(),
            backEnabled = shownSheet == null && !imeOpen,
            returning = vm.navReturning,
            onBack = { keyboard?.hide(); vm.back() },
            screenStates = screenStates,
            contentPadding = padding,
        ) { destination, active ->
            when (destination) {
                PlannerPage.Cooking -> CookAlongScreen(vm, active)
                PlannerPage.Chat -> AssistantScreen(vm, actions, active)
                is PlannerPage.ScreenPage -> when (destination.screen) {
                    Screen.TODAY -> TodayDashboard(vm)
                    Screen.PLAN -> WeekScreen(vm)
                    Screen.SHOPPING -> ShoppingScreen(vm, actions)
                    Screen.PROFILE -> ProfileHubScreen(vm, actions)
                    Screen.COOK -> CookHubScreen(vm, actions)
                    Screen.COOK_PLAN -> CookScreen(vm, actions)
                    Screen.ACCOUNT -> AccountSettingsScreen(vm, actions)
                    Screen.FAMILY -> FamilyInfoScreen(vm, actions)
                    Screen.DIET -> DietSettingsScreen(vm)
                    Screen.FAVORITES -> FavoritesScreen(vm)
                    Screen.VOICE -> VoiceSettingsScreen(vm)
                    Screen.REMINDERS -> ReminderSettingsScreen(vm, actions)
                    Screen.SECURITY -> SecuritySettingsScreen(vm, actions)
                    Screen.DATA -> DataManagementScreen(vm, actions)
                    Screen.ABOUT -> AboutNutritionScreen(vm)
                }
            }
        }
    }
    if (shownSheet != null) key(shownSheet.sessionId) {
        val open = activeSheet != null && activeSheet.sessionId == shownSheet.sessionId
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val motion = rememberMotionEnabled()
        LaunchedEffect(open) {
            if (!open) {
                try {
                    sheetState.hide()
                } finally {
                    if (closingSheet?.sessionId == shownSheet.sessionId && vm.sheet == null) closingSheet = null
                }
            }
        }
        ModalBottomSheet(onDismissRequest = {
            if (vm.sheetSessionId == shownSheet.sessionId && vm.sheet != null) vm.dismissSheet(closeAll = true)
        }, containerColor = KitchenSurface, sheetMaxWidth = 680.dp, sheetState = sheetState) {
            Box(
                Modifier.inactiveContent(!open)
                    .let { if (motion) it.animateContentSize(layoutSpring) else it },
            ) {
                KitchenContentTransition(
                    target = shownSheet.content,
                    label = "sheet content",
                    horizontal = true,
                    animateSize = false,
                    direction = { from, to ->
                        when {
                            from is PlannerSheet.ConflictReview && to is PlannerSheet.Swap -> 1
                            from is PlannerSheet.Swap && to is PlannerSheet.ConflictReview -> -1
                            from is PlannerSheet.RecipeDetail && to is PlannerSheet.PickMealForRecipe -> 1
                            from is PlannerSheet.PickMealForRecipe && to is PlannerSheet.RecipeDetail -> -1
                            else -> 0
                        }
                    },
                ) { sheet ->
                    when (sheet) {
                        is PlannerSheet.RecipeDetail -> RecipeSheet(vm, sheet.id, actions)
                        is PlannerSheet.Swap -> SwapSheet(vm, sheet.index)
                        is PlannerSheet.AddDish -> AddDishSheet(vm, sheet.date, sheet.meal)
                        is PlannerSheet.PickMealForRecipe -> PickMealForRecipeSheet(vm, sheet.recipeId)
                        PlannerSheet.Reminder -> ReminderSheet(vm, actions)
                        PlannerSheet.ConflictReview -> WeekConflictReviewSheet(
                            conflicts = vm.weekConflicts(),
                            today = vm.today,
                            onSwapDish = { date, meal, index -> vm.openMealSwap(date, meal, index, fromConflictReview = true) },
                            onDismiss = { vm.dismissSheet() },
                            onAutoResolve = vm::autoResolveWeekConflicts,
                        )
                    }
                }
            }
        }
    }
}

private data class SheetPresentation(val sessionId: Int, val content: PlannerSheet)
private data class TopBarContent(val showBack: Boolean, val title: String, val subtitle: String?)

/** Shared application scaffold with overlay floating 4-tab Bottom Bar supporting smooth hide-on-scroll. */
@Composable fun KitchenFrame(
    title: String,
    subtitle: String? = null,
    selected: Screen = Screen.TODAY,
    hideTopBar: Boolean = false,
    assistant: Boolean = false,
    showBack: Boolean = false,
    showBottomBar: Boolean = !assistant,
    bottomBarResetKey: Any? = selected,
    topBarAction: (@Composable () -> Unit)? = null,
    timer: KitchenTimerUi? = null,
    onBack: () -> Unit = {},
    onTab: (Screen) -> Unit = {},
    onCancelTimer: () -> Unit = {},
    extraTimers: (@Composable () -> Unit)? = null,
    spotlight: SpotlightStep? = null,
    onSpotlightPrev: () -> Unit = {},
    onSpotlightNext: () -> Unit = {},
    onSpotlightSkip: () -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
    padContent: Boolean = true,
    content: @Composable (PaddingValues) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compactKeyboard = assistant && maxHeight < 480.dp && WindowInsets.ime.getBottom(LocalDensity.current) > 0
        val level = rememberMotionLevel()
        val motion = level != MotionLevel.NONE
        val simpleMode = LocalSimpleMode.current
        val bottomBarScroll = rememberBottomBarScrollState(resetKey = Pair(bottomBarResetKey, showBottomBar))
        val headerColorTarget = if (assistant) KitchenSurface else KitchenPaper
        val headerColor by animateColorAsState(headerColorTarget, tween(220, easing = KitchenFastEase), label = "header color")
        val pageColor by animateColorAsState(if (assistant) KitchenSurface else KitchenPaper, tween(220, easing = KitchenFastEase), label = "page color")

        // In Simple Mode (elder-friendly) or during Spotlight, keep the 4-tab bar visible so navigation never disappears unexpectedly.
        val barVisible = showBottomBar && (simpleMode || spotlight != null || bottomBarScroll.visible)
        val barHideFraction by animateFloatAsState(
            targetValue = if (barVisible) 0f else 1f,
            animationSpec = if (motion) tabSpring else snap(),
            label = "bottom bar hide-on-scroll",
        )
        val density = LocalDensity.current
        val navBarInsetPx = WindowInsets.navigationBars.getBottom(density)
        val extraHidePx = with(density) { 40.dp.toPx() } + navBarInsetPx
        var barHeightPx by remember { mutableIntStateOf(0) }
        var timerHeightPx by remember { mutableIntStateOf(0) }
        var spotlightDockHeightPx by remember { mutableIntStateOf(0) }
        val bottomDockActive = spotlight != null && spotlight != SpotlightStep.BOTTOM_NAV
        val bottomDockHeightDp = with(density) { if (bottomDockActive) spotlightDockHeightPx.toDp() else 0.dp }
        LaunchedEffect(bottomDockActive) { if (!bottomDockActive) spotlightDockHeightPx = 0 }
        val showTopBar = !hideTopBar && !compactKeyboard
        val currentTopBar = TopBarContent(showBack, title, subtitle)
        var frozenTopBar by remember { mutableStateOf(currentTopBar) }
        if (showTopBar) SideEffect { frozenTopBar = currentTopBar }
        val displayedTopBar = if (showTopBar) currentTopBar else frozenTopBar
        val hasTimer = !assistant && (extraTimers != null || timer != null)
        val timerHeightDp = with(density) { if (hasTimer) timerHeightPx.toDp() else 0.dp }
        LaunchedEffect(hasTimer) { if (!hasTimer) timerHeightPx = 0 }
        LaunchedEffect(showBottomBar) { if (!showBottomBar) barHeightPx = 0 }

        Box(Modifier.fillMaxSize().testTag("native-root")) {
            SubcomposeLayout(Modifier.fillMaxSize()) { constraints ->
                val looseConstraints = constraints.copy(minHeight = 0)
                val topBarPlaceables = subcompose("overlay-top-bar") {
                    AnimatedVisibility(
                        visible = showTopBar,
                        enter = if (motion) fadeIn(tween(180, easing = KitchenFastEase)) else EnterTransition.None,
                        exit = if (motion) fadeOut(tween(130, easing = KitchenFastEase)) else ExitTransition.None,
                        modifier = Modifier.fillMaxWidth(),
                        label = "overlay top bar",
                    ) {
                        Surface(
                            color = headerColor,
                            contentColor = contentColorFor(headerColorTarget),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AnimatedContent(
                                    targetState = displayedTopBar,
                                    contentKey = { it.showBack to (it.subtitle != null) },
                                    modifier = Modifier.weight(1f),
                                    transitionSpec = {
                                        if (!motion) (EnterTransition.None togetherWith ExitTransition.None).using(null)
                                        else (fadeIn(tween(200, easing = KitchenFastEase)) togetherWith
                                            fadeOut(tween(120, easing = KitchenFastEase)))
                                            .using(SizeTransform(clip = false) { _, _ -> layoutSpring })
                                    },
                                    contentAlignment = Alignment.CenterStart,
                                    label = "top bar",
                                ) { bar ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (bar.showBack) {
                                            IconButton(
                                                onClick = onBack,
                                                colors = IconButtonDefaults.iconButtonColors(
                                                    containerColor = if (assistant) KitchenSoft.copy(alpha = 0.6f) else Color.Transparent,
                                                ),
                                            ) {
                                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Quay lại", Modifier.size(20.dp))
                                            }
                                        }
                                        Column(Modifier.weight(1f).padding(horizontal = if (bar.showBack) 4.dp else 12.dp)) {
                                            Text(
                                                bar.title,
                                                style = if (assistant) MaterialTheme.typography.titleLarge else KitchenHeroTitle,
                                                modifier = Modifier.semantics { heading() },
                                                color = KitchenGreen,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            bar.subtitle?.let {
                                                Text(it, style = MaterialTheme.typography.bodySmall, color = KitchenMuted, maxLines = 1)
                                            }
                                        }
                                    }
                                }
                                topBarAction?.invoke()
                            }
                        }
                    }
                }.map { it.measure(looseConstraints) }

                val measuredTopPx = if (showTopBar) (topBarPlaceables.maxOfOrNull { it.height } ?: 0) else 0
                val measuredTopDp = measuredTopPx.toDp()

                val bodyPlaceables = subcompose("scaffold-body") {
                    Scaffold(
                        modifier = Modifier.fillMaxSize()
                            .then(if (showBottomBar && !simpleMode) Modifier.nestedScroll(bottomBarScroll.connection) else Modifier),
                        containerColor = pageColor,
                        snackbarHost = {
                            val bottomClearance = maxOf(
                                (if (barVisible) 88.dp else 12.dp) + timerHeightDp,
                                if (bottomDockActive) bottomDockHeightDp + 8.dp else 0.dp,
                            )
                            Box(Modifier.padding(bottom = bottomClearance)) { snackbarHost() }
                        },
                    ) { padding ->
                        val adjustedPadding = PaddingValues(
                            start = padding.calculateStartPadding(androidx.compose.ui.platform.LocalLayoutDirection.current),
                            top = when {
                                showTopBar -> measuredTopDp
                                compactKeyboard -> padding.calculateTopPadding()
                                else -> 0.dp
                            },
                            end = padding.calculateEndPadding(androidx.compose.ui.platform.LocalLayoutDirection.current),
                            bottom = padding.calculateBottomPadding() + timerHeightDp,
                        )
                        if (padContent) {
                            Box(Modifier.fillMaxSize().padding(adjustedPadding).consumeWindowInsets(adjustedPadding)) { content(adjustedPadding) }
                        } else {
                            content(adjustedPadding)
                        }
                    }
                }.map { it.measure(constraints) }

                layout(constraints.maxWidth, constraints.maxHeight) {
                    bodyPlaceables.forEach { it.placeRelative(0, 0) }
                    topBarPlaceables.forEach { it.placeRelative(0, 0) }
                }
            }

            // Floating overlay Bottom Bar + active Timer summary so hide-on-scroll never relayouts lists.
            if (!assistant && (showBottomBar || extraTimers != null || timer != null)) {
                Column(
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding(),
                ) {
                    if (extraTimers != null || timer != null) {
                        Box(
                            Modifier.fillMaxWidth()
                                .onSizeChanged { timerHeightPx = it.height }
                                .graphicsLayer {
                                    translationY = if (showBottomBar) barHideFraction * barHeightPx else 0f
                                },
                        ) {
                            if (extraTimers != null) extraTimers() else timer?.let { KitchenTimerSummary(it, onCancelTimer) }
                        }
                    }
                    if (showBottomBar) {
                        val navHighlighted = spotlight == SpotlightStep.BOTTOM_NAV
                        Column(
                            Modifier.fillMaxWidth()
                                .onSizeChanged { barHeightPx = it.height }
                                .graphicsLayer {
                                    translationY = barHideFraction * (size.height + extraHidePx)
                                    alpha = (1f - barHideFraction).coerceIn(0f, 1f)
                                }
                                .inactiveContent(!barVisible),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (navHighlighted) {
                                SpotlightBadge("👇 4 mục chính ở đây", KitchenGreen)
                            }
                            Box(
                                Modifier.fillMaxWidth()
                                    .then(
                                        if (navHighlighted) Modifier.padding(horizontal = 8.dp)
                                            .spotlightTarget(true, KitchenGreen, RoundedCornerShape(32.dp))
                                        else Modifier,
                                    ),
                            ) {
                                KitchenNavigation(selected = selected, onSelect = onTab)
                            }
                        }
                    }
                }
            }

            if (spotlight != null) {
                val atTop = spotlight == SpotlightStep.BOTTOM_NAV
                SpotlightDock(
                    step = spotlight,
                    atTop = atTop,
                    onPrev = onSpotlightPrev,
                    onNext = onSpotlightNext,
                    onSkip = onSpotlightSkip,
                    modifier = Modifier.align(if (atTop) Alignment.TopCenter else Alignment.BottomCenter)
                        .onSizeChanged { if (!atTop) spotlightDockHeightPx = it.height },
                )
            }
        }
    }
}

@Composable fun KitchenCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    OutlinedCard(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, border = BorderStroke(1.dp, KitchenLine),
        colors = CardDefaults.outlinedCardColors(containerColor = KitchenSurface)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable fun SectionHeading(title: String, subtitle: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
        subtitle?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = KitchenMuted) }
    }
}

@Composable fun MealSelector(vm: PlannerViewModel) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 300.dp || LocalDensity.current.fontScale > 1.25f) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                MealTabs(vm, Modifier.fillMaxWidth())
                Box(Modifier.align(Alignment.End)) { PeopleCount(vm) }
            }
        } else Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            MealTabs(vm, Modifier.weight(1f))
            PeopleCount(vm)
        }
    }
}

@Composable private fun MealTabs(vm: PlannerViewModel, modifier: Modifier) {
    KitchenSegmented(Meal.entries.map { it.title }, vm.state.meal.ordinal, { vm.selectMeal(Meal.entries[it]) }, modifier,
        tag = { "meal-${Meal.entries[it].value}" })
}

@Composable private fun PeopleCount(vm: PlannerViewModel) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        KitchenIcon(KitchenGlyph.PEOPLE, Modifier.size(17.dp), KitchenMuted)
        Text("${vm.state.profile.people} người", style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
    }
}

@Composable fun WeekStrip(vm: PlannerViewModel) {
    val scroll = rememberLazyListState()
    val fontScale = LocalDensity.current.fontScale.coerceIn(1f, 1.5f)
    LaunchedEffect(vm.state.date, vm.days) {
        val index = vm.days.indexOf(vm.state.date)
        val layout = scroll.layoutInfo
        val fullyVisible = layout.visibleItemsInfo.any {
            it.index == index && it.offset >= layout.viewportStartOffset &&
                it.offset + it.size <= layout.viewportEndOffset
        }
        if (index >= 0 && !fullyVisible) scroll.animateScrollToItem(index)
    }
    LazyRow(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        state = scroll,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 20.dp),
    ) {
        items(vm.days, key = { it.toString() }) { day ->
            val selected = day == vm.state.date
            val dishes = vm.engine.menu(vm.state, day)
            val label = if (day == vm.today) "Hôm nay" else "${PlannerEngine.weekdayShort(day)} · ${PlannerEngine.shortDate(day)}"
            Column(
                modifier = Modifier.width((116 * fontScale).dp).clip(MaterialTheme.shapes.medium)
                    .background(if (selected) KitchenGreen else KitchenSurface)
                    .border(1.dp, if (selected) KitchenGreen else KitchenLine, MaterialTheme.shapes.medium)
                    .selectable(selected = selected, role = Role.Tab, onClick = { vm.selectDate(day) })
                    .testTag("date-$day")
                    .semantics { contentDescription = "${PlannerEngine.fullDate(day)}: ${dishes.joinToString { it.name }}" }
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1,
                    color = if (selected) KitchenGold else KitchenMuted)
                Text(dishes.joinToString(" ") { it.emoji }, fontSize = 18.sp, lineHeight = 26.sp, maxLines = 1, softWrap = false)
                Text(dishes.firstOrNull()?.name ?: "Chưa có thực đơn", style = MaterialTheme.typography.labelLarge, minLines = 2, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, color = if (selected) Color.White else KitchenInk)
            }
        }
    }
}

@Composable fun RecipeCard(vm: PlannerViewModel, recipe: Recipe, index: Int? = null) {
    val openInteraction = remember { MutableInteractionSource() }
    val swapInteraction = remember { MutableInteractionSource() }
    val saveInteraction = remember { MutableInteractionSource() }
    val assessment = remember(recipe.id, vm.state.diet, vm.state.key) { vm.assessRecipe(recipe) }
    KitchenCard(Modifier.testTag("recipe-${recipe.id}").pressCompression(openInteraction, swapInteraction, saveInteraction)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RecipePortrait(recipe, 76.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                RecipeKindLabel(recipe.kind)
                Text(recipe.name, style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    KitchenIcon(KitchenGlyph.CLOCK, Modifier.size(14.dp), KitchenMuted)
                    Text("${recipe.minutes} phút · ${PlannerEngine.caloriesLabel(recipe.calories)}", style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
                }
            }
            val saved = recipe.id in vm.state.favorites
            val favBg by animateColorAsState(if (saved) KitchenPeach else KitchenPaper, tween(180, easing = KitchenFastEase), label = "fav bg")
            val favTint by animateColorAsState(if (saved) KitchenTerracotta else KitchenMuted, tween(180, easing = KitchenFastEase), label = "fav tint")
            FilledTonalIconButton(
                onClick = { vm.toggleFavorite(recipe.id) },
                interactionSource = saveInteraction,
                colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = favBg, contentColor = favTint),
            ) {
                KitchenContentTransition(saved, "favorite icon", animateSize = false) { selected ->
                    Icon(if (selected) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
                        if (selected) "Bỏ lưu ${recipe.name}" else "Lưu ${recipe.name}", modifier = Modifier.size(20.dp))
                }
            }
        }
        if (assessment.hasAnyNotice) {
            DishAssessmentBadges(assessment, compact = true)
        }
        HorizontalDivider(color = KitchenLine)
        val openRecipe: @Composable (Modifier) -> Unit = { modifier ->
            TextButton(onClick = { vm.openRecipe(recipe.id) },
                interactionSource = openInteraction,
                modifier = modifier.heightIn(min = 48.dp).testTag("open-${recipe.id}")) {
                Text("Xem công thức")
            }
        }
        if (index == null) {
            KitchenActions(
                first = openRecipe,
                second = { modifier ->
                    OutlinedButton(
                        onClick = { vm.openPickMealForRecipe(recipe.id) },
                        interactionSource = swapInteraction,
                        modifier = modifier.heightIn(min = 48.dp),
                        border = BorderStroke(1.dp, KitchenLine),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    ) {
                        Icon(Icons.Outlined.Add, null, Modifier.size(17.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Thêm thực đơn", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
            )
        } else {
            KitchenActions(first = openRecipe, second = { modifier ->
                OutlinedButton(
                    onClick = { vm.openSwap(index) },
                    interactionSource = swapInteraction,
                    modifier = modifier.heightIn(min = 48.dp).testTag("swap-${recipe.id}")
                        .semantics { contentDescription = "Đổi món ${recipe.name}" },
                    border = BorderStroke(1.dp, KitchenLine),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                ) {
                    Icon(Icons.Outlined.Refresh, null, Modifier.size(17.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Đổi món")
                }
            })
        }
    }
}

/** The whole week for one meal; the "Cả tuần" tab of [WeekScreen]. */
@Composable fun WeekOverview(vm: PlannerViewModel, modifier: Modifier = Modifier) {
    val hasAnyPlanThisWeek = remember(vm.state.plans, vm.days) {
        vm.days.any { d -> vm.engine.meals.any { m -> vm.engine.menu(vm.state, d, m).isNotEmpty() } }
    }
    LazyColumn(modifier.fillMaxSize().testTag("week-list"), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 112.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (!hasAnyPlanThisWeek) {
            item("empty-week") { EmptyWeekPlanCard(vm) }
        }
        item { MealSelector(vm) }
        items(vm.days, key = { it.toString() }) { day ->
            val menu = vm.engine.menu(vm.state, day)
            val isToday = day == vm.today
            val mealAssessment = remember(menu, vm.state.diet, vm.state.profile.people, day, vm.state.meal) {
                vm.assessMeal(day, vm.state.meal)
            }
            KitchenCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(
                        color = if (isToday) KitchenTerracotta else KitchenSoft,
                        contentColor = if (isToday) Color.White else KitchenGreen,
                        shape = MaterialTheme.shapes.small,
                    ) {
                        Icon(Icons.Outlined.DateRange, null, Modifier.padding(11.dp).size(20.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(PlannerEngine.fullDate(day), style = MaterialTheme.typography.titleMedium)
                        if (isToday) Text("Hôm nay", style = MaterialTheme.typography.labelMedium, color = KitchenTerracotta)
                    }
                }
                if (mealAssessment.mealIssues.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        mealAssessment.mealIssues.forEach { issue -> DietIssueChip(issue, compact = true) }
                    }
                }
                HorizontalDivider(color = KitchenLine)
                if (menu.isEmpty()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Chưa có món cho bữa này.", style = MaterialTheme.typography.bodyMedium, color = KitchenMuted)
                        TextButton(onClick = { vm.openAddDish(day, vm.state.meal) }) {
                            Icon(Icons.Outlined.Add, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Thêm món")
                        }
                    }
                } else {
                    KitchenContentTransition(menu, "weekly dishes", Modifier.fillMaxWidth()) { dishes ->
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            dishes.forEachIndexed { index, recipe ->
                                val assessment = remember(recipe.id, vm.state.diet, day, vm.state.meal) {
                                    vm.assessRecipe(recipe, day, vm.state.meal)
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(
                                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                                            .clickable(role = Role.Button) { vm.openRecipe(recipe.id) }.heightIn(min = 52.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        RecipePortrait(recipe, 46.dp)
                                        Column(Modifier.weight(1f)) {
                                            Text(recipe.name, style = MaterialTheme.typography.labelLarge)
                                            Text(recipe.kind.label, style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
                                        }
                                        if (assessment.blocked) {
                                            TextButton(
                                                onClick = { vm.openMealSwap(day, vm.state.meal, index) },
                                                contentPadding = PaddingValues(horizontal = 8.dp),
                                            ) { Text("Đổi món", color = DietConflictInk) }
                                        } else {
                                            Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, Modifier.size(16.dp), tint = KitchenMuted)
                                        }
                                    }
                                    if (assessment.hasAnyNotice) {
                                        DishAssessmentBadges(assessment, compact = true)
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = KitchenLine)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("Năng lượng / người", style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
                            Text(PlannerEngine.caloriesLabel(vm.engine.calories(menu)), style = MaterialTheme.typography.titleMedium, color = KitchenGreen)
                        }
                        TextButton(
                            onClick = { vm.selectDate(day); vm.setPlanWeek(false) },
                            contentPadding = PaddingValues(horizontal = 6.dp),
                        ) { Text("Xem & chỉnh") }
                    }
                }
            }
        }
    }
}

@Composable fun FavoritesScreen(vm: PlannerViewModel) {
    val favorites = vm.state.favorites.mapNotNull(vm.engine.recipes::get)
    LazyColumn(
        Modifier.fillMaxSize().background(KitchenPaper),
        contentPadding = PaddingValues(start = 20.dp, top = 20.dp, end = 20.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (favorites.isEmpty()) item(key = "empty-favorites") {
            KitchenCard(Modifier.animateItem(fadeInSpec = tween(ComponentMotionMillis), fadeOutSpec = null)) {
                Icon(Icons.Outlined.FavoriteBorder, null, modifier = Modifier.size(40.dp), tint = KitchenGreen)
                Text("Chưa có món đã lưu", style = MaterialTheme.typography.titleMedium)
                Text("Chạm vào trái tim bên cạnh món bạn thích. Món đã lưu cũng sẽ hiện ở bộ lọc ❤️ khi tìm kiếm và chọn nấu.", color = KitchenMuted)
                Button(onClick = { vm.selectTab(Screen.TODAY) }) { Text("Khám phá món ngon") }
            }
        }
        items(favorites, key = { it.id }) { recipe ->
            Box(Modifier.animateItem(fadeInSpec = tween(ComponentMotionMillis), fadeOutSpec = null)) {
                RecipeCard(vm, recipe)
            }
        }
    }
}

/** Every running timer stays visible, so two dishes can be watched while doing something else. */
@Composable fun TimerBar(vm: PlannerViewModel) {
    val timers = vm.state.timers.sortedBy { it.end }
    if (timers.isEmpty()) return
    Surface(color = KitchenGreen, contentColor = Color.White) {
        if (timers.size == 1) TimerChip(vm, timers[0], Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), first = true)
        else LazyRow(Modifier.fillMaxWidth().testTag("timer-bar"), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(timers, key = { _, timer -> timer.id }) { index, timer ->
                TimerChip(vm, timer,
                    Modifier.animateItem(fadeInSpec = tween(ComponentMotionMillis), fadeOutSpec = null)
                        .width(184.dp).clip(MaterialTheme.shapes.small).background(Color.White.copy(alpha = 0.1f)),
                    first = index == 0,
                )
            }
        }
    }
}

@Composable private fun TimerChip(vm: PlannerViewModel, timer: CookingTimer, modifier: Modifier, first: Boolean) {
    val seconds = ((timer.end - vm.now + 999) / 1000).coerceAtLeast(0)
    val formatted = "%02d:%02d".format(seconds / 60, seconds % 60)
    Row(modifier.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(timer.label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, color = KitchenOnGreen)
            RollingDigitsText(
                text = formatted,
                style = MaterialTheme.typography.titleLarge.copy(fontSize = 22.sp, fontWeight = FontWeight.SemiBold),
                color = Color.White,
                modifier = if (first) Modifier.testTag("timer-countdown") else Modifier,
            )
        }
        IconButton(onClick = { vm.cancelTimer(timer.id) }) { Icon(Icons.Outlined.Close, "Dừng hẹn giờ ${timer.label}") }
    }
}
