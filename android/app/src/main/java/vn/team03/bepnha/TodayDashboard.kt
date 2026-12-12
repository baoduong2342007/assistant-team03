package vn.team03.bepnha

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle

@Composable fun TodayDashboard(vm: PlannerViewModel) {
    val query = vm.todayQuery
    val category = vm.todayCategory
    val favOnly = vm.todayFavoritesOnly
    val catalog = remember(vm.engine) { vm.engine.recipes.values.toList() }
    val browsing = vm.todayBrowsing
    val diet = vm.state.diet
    val mealKey = vm.state.key
    val favorites = vm.state.favorites
    val plans = vm.state.plans
    val done = vm.state.done
    val currentMeal = vm.currentTimeMeal
    val simpleMode = vm.state.simpleMode

    LaunchedEffect(vm.today, vm.state.profile, vm.state.diet, vm.state.plans, currentMeal, simpleMode, vm.state.security.cloudAiEnabled) {
        vm.ensureHomeSearchPrompts()
    }

    val personal = remember(favorites, plans, done, currentMeal, vm.today) {
        SearchPersonalization(favorites, vm.engine.cookCounts(vm.state, vm.today), currentMeal)
    }
    val results = remember(catalog, query, category, favOnly, diet, mealKey, personal, favorites) {
        val filtered = catalog.filter { recipe ->
            (category == null || recipe.kind.name == category) &&
                (!favOnly || recipe.id in favorites)
        }
        vm.engine.search.search(query, filtered, personal = personal)
            .map { it to vm.assessRecipe(it.recipe).blocked }
            .sortedWith(
                compareByDescending<Pair<RecipeMatch, Boolean>> { it.first.relevance }
                    .thenBy { it.second }
                    .thenByDescending { it.first.personalBonus },
            )
            .map { it.first.recipe }
    }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val searchFocus = remember { FocusRequester() }
    var searchFocused by remember { mutableStateOf(false) }
    val scroll = androidx.compose.foundation.lazy.rememberLazyListState()
    val scope = rememberCoroutineScope()
    val fontScale = LocalDensity.current.fontScale
    val columns = if (fontScale > 1.3f) 1 else 2
    val motion = rememberMotionEnabled()
    val selectCategory: (String?) -> Unit = { value -> vm.selectTodayCategory(value); keyboard?.hide(); scope.launch { scroll.scrollToItem(0) } }
    val browseAll = { vm.browseAllRecipes(); keyboard?.hide(); scope.launch { scroll.scrollToItem(0) }; Unit }

    var wasBrowsing by remember { mutableStateOf(browsing) }
    LaunchedEffect(browsing) {
        if (wasBrowsing && !browsing) {
            keyboard?.hide()
            focusManager.clearFocus()
            searchFocused = false
            scroll.scrollToItem(0)
        }
        wasBrowsing = browsing
    }

    val nextMenu = remember(plans, vm.today, currentMeal) { vm.engine.menu(vm.state, vm.today, currentMeal) }
    val spotlight = vm.activeHomeSpotlight
    val askSpotlightOnNudge = spotlight == SpotlightStep.ASK_MEAL && nextMenu.isEmpty()
    val askSpotlightOnBento = spotlight == SpotlightStep.ASK_MEAL && nextMenu.isNotEmpty()
    val cookSpotlightActive = spotlight == SpotlightStep.COOK_ALONG
    val density = LocalDensity.current
    val statusBarTopPx = WindowInsets.statusBars.getTop(density)
    val spotlightScrollOffsetPx = -(statusBarTopPx + with(density) { 16.dp.roundToPx() })

    LaunchedEffect(spotlight, browsing, askSpotlightOnNudge, askSpotlightOnBento, spotlightScrollOffsetPx) {
        if (browsing) return@LaunchedEffect
        when {
            askSpotlightOnNudge -> scroll.animateScrollToItem(1, scrollOffset = spotlightScrollOffsetPx)
            askSpotlightOnBento || cookSpotlightActive -> scroll.animateScrollToItem(2, scrollOffset = spotlightScrollOffsetPx)
            spotlight == SpotlightStep.BOTTOM_NAV -> scroll.animateScrollToItem(0)
        }
    }

    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(
                0f to Color(0xFFF6EFE1),
                0.28f to KitchenPaper,
                1f to KitchenPaper,
            ),
        ),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag("today-list"),
            state = scroll,
            contentPadding = PaddingValues(
                top = if (browsing) 8.dp else 0.dp,
                bottom = if (spotlight == SpotlightStep.ASK_MEAL || spotlight == SpotlightStep.COOK_ALONG) 260.dp else 112.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item("top-search-row") {
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .spotlightDim(spotlight != null)
                        .then(if (!browsing) Modifier.statusBarsPadding().padding(top = 12.dp) else Modifier)
                        .padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = Color.White,
                        shadowElevation = 4.dp,
                        border = BorderStroke(1.dp, KitchenCardBorder),
                        modifier = Modifier.weight(1f),
                    ) {
                        Row(
                            Modifier.heightIn(min = 52.dp).padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Outlined.Search, null, Modifier.size(22.dp), tint = KitchenMuted)
                            Spacer(Modifier.width(10.dp))
                            BasicTextField(
                                value = query,
                                onValueChange = { vm.updateTodayQuery(it) },
                                modifier = Modifier.weight(1f)
                                    .focusProperties { canFocus = spotlight == null }
                                    .focusRequester(searchFocus)
                                    .onFocusChanged {
                                        searchFocused = it.isFocused
                                        if (it.isFocused && spotlight == null) vm.startTodaySearch()
                                    }
                                    .testTag("today-search"),
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(color = KitchenInk),
                                cursorBrush = SolidColor(KitchenGreen),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                                decorationBox = { field ->
                                    Box(contentAlignment = Alignment.CenterStart) {
                                        if (query.isEmpty()) {
                                            TypewriterPlaceholder(
                                                prompts = vm.homeSearchPrompts,
                                                paused = searchFocused || browsing,
                                            )
                                        }
                                        field()
                                    }
                                },
                            )
                            if (query.isNotEmpty()) {
                                IconButton(
                                    onClick = { vm.updateTodayQuery(""); searchFocus.requestFocus() },
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    Icon(Icons.Outlined.Close, "Xóa tìm kiếm", tint = KitchenMuted)
                                }
                            }
                        }
                    }
                }
            }

            if (browsing) {
                item("browse-filters") {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChip(
                            selected = favOnly,
                            onClick = vm::toggleTodayFavoritesFilter,
                            label = { Text("Đã lưu (${favorites.size})") },
                            leadingIcon = {
                                Icon(
                                    if (favOnly) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
                                    null,
                                    Modifier.size(16.dp),
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = KitchenPeach,
                                selectedLabelColor = KitchenTerracotta,
                                selectedLeadingIconColor = KitchenTerracotta,
                                containerColor = Color.White,
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = favOnly,
                                borderColor = KitchenCardBorder,
                                selectedBorderColor = KitchenTerracotta.copy(alpha = 0.35f),
                            ),
                            modifier = Modifier.testTag("today-filter-favorites"),
                        )
                        Spacer(Modifier.weight(1f))
                        TextButton(
                            onClick = { vm.exitTodayBrowse(); keyboard?.hide(); scope.launch { scroll.scrollToItem(0) } },
                            modifier = Modifier.testTag("today-exit-browse"),
                        ) { Text("Về trang chủ") }
                    }
                }
                item("categories") { Box(searchSwapItem(motion)) { TodayCategories(catalog, category, selectCategory) } }
                item("results-heading") {
                    Column(Modifier.then(searchSwapItem(motion)).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${results.size} công thức", style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.semantics { heading() })
                        if (results.isEmpty()) {
                            Text(
                                if (favOnly) "Bạn chưa lưu món nào khớp với từ khóa này."
                                else "Chưa tìm thấy món phù hợp. Bạn thử tên món hoặc nguyên liệu khác nhé.",
                                color = KitchenMuted,
                            )
                        }
                    }
                }
                items(results, key = { "result-${it.id}" }) { recipe ->
                    Box(Modifier.padding(horizontal = 20.dp).then(searchSwapItem(motion))) { RecipeCard(vm, recipe) }
                }
            } else {
                // Contextual Next-Meal Smart Nudge Card (Empty vs Planned)
                item("next-meal-nudge") {
                    Column(
                        Modifier.then(searchSwapItem(motion))
                            .spotlightDim(spotlight != null && !askSpotlightOnNudge)
                            .padding(horizontal = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (askSpotlightOnNudge) {
                            SpotlightBadge("👆 Bấm trực tiếp nút bên dưới để thử", KitchenGreen)
                        }
                        NextMealNudgeCard(
                            vm = vm,
                            nextMeal = currentMeal,
                            nextMenu = nextMenu,
                            highlighted = askSpotlightOnNudge,
                            onAskAction = {
                                if (askSpotlightOnNudge) vm.onSpotlightTargetActivated(SpotlightStep.ASK_MEAL)
                            },
                        )
                    }
                }

                // Dual Core Hero Bento Cards: "Hỏi bếp" & "Nấu cùng tôi"
                item("core-hero-bento") {
                    Box(Modifier.then(searchSwapItem(motion)).padding(horizontal = 20.dp)) {
                        CoreHeroBentoRow(
                            onAskKitchen = {
                                if (askSpotlightOnBento) vm.onSpotlightTargetActivated(SpotlightStep.ASK_MEAL)
                                vm.openAssistant()
                            },
                            onCookAlong = {
                                if (cookSpotlightActive) vm.onSpotlightTargetActivated(SpotlightStep.COOK_ALONG)
                                vm.navigate(Screen.COOK)
                            },
                            stackVertically = fontScale > 1.45f,
                            highlightAsk = askSpotlightOnBento,
                            dimAsk = spotlight != null && !askSpotlightOnBento,
                            highlightCook = cookSpotlightActive,
                            dimCook = spotlight != null && !cookSpotlightActive,
                        )
                    }
                }

                // Discovery section (hidden in elder-friendly Simple Mode for maximum clarity)
                if (!simpleMode) {
                    item("explore-heading") {
                        Box(Modifier.then(searchSwapItem(motion)).spotlightDim(spotlight != null).padding(horizontal = 20.dp)) {
                            KitchenSection("Khám phá món ngon", "Tất cả") { browseAll() }
                        }
                    }
                    item("categories") { Box(searchSwapItem(motion).spotlightDim(spotlight != null)) { TodayCategories(catalog, category, selectCategory) } }
                    val recommendations = catalog.filterNot { recipe -> vm.assessRecipe(recipe).blocked }.take(6)
                    if (recommendations.isNotEmpty()) {
                        items(recommendations.chunked(columns), key = { "discover-${it.first().id}" }) { row ->
                            Row(
                                Modifier.then(searchSwapItem(motion)).spotlightDim(spotlight != null).padding(horizontal = 20.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                row.forEach { recipe -> Box(Modifier.weight(1f)) { TodayDiscoveryCard(vm, recipe) } }
                                if (row.size < columns) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Rotating contextual search bar placeholder with smooth typewriter cadence (12s hold) and Calm/Reduce-Motion fade fallback. */
@Composable
private fun TypewriterPlaceholder(prompts: List<String>, paused: Boolean) {
    val list = prompts.ifEmpty { listOf("Tìm món hoặc nguyên liệu...") }
    val level = rememberMotionLevel()
    val owner = LocalLifecycleOwner.current
    var index by remember { mutableIntStateOf(0) }
    var visibleChars by remember { mutableIntStateOf(0) }
    var cursorOn by remember { mutableStateOf(true) }

    val safeIndex = index % list.size
    val currentText = list[safeIndex]

    if (level != MotionLevel.FULL || paused) {
        LaunchedEffect(owner, list, paused, level) {
            visibleChars = 0
            cursorOn = false
            if (paused || list.size <= 1) return@LaunchedEffect
            owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    delay(12_000L)
                    index = (index + 1) % list.size
                }
            }
        }
        AnimatedContent(
            targetState = if (paused) "Tìm món hoặc nguyên liệu..." else currentText,
            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(180)) },
            label = "calm placeholder",
        ) { text ->
            Text(text, style = MaterialTheme.typography.bodyMedium, color = SearchHint, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        return
    }

    LaunchedEffect(owner, list, paused) {
        visibleChars = 0
        if (paused) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var idx = index % list.size
            while (true) {
                val target = list[idx]
                for (len in 1..target.length) {
                    visibleChars = len
                    delay(38L)
                }
                delay(12_000L)
                for (len in target.length downTo 0 step 2) {
                    visibleChars = len
                    delay(16L)
                }
                visibleChars = 0
                delay(140L)
                idx = (idx + 1) % list.size
                index = idx
            }
        }
    }

    LaunchedEffect(owner, paused) {
        if (paused) { cursorOn = false; return@LaunchedEffect }
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                cursorOn = true
                delay(530L)
                cursorOn = false
                delay(530L)
            }
        }
    }

    val shown = currentText.take(visibleChars.coerceIn(0, currentText.length))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = shown,
            style = MaterialTheme.typography.bodyMedium,
            color = SearchHint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (cursorOn) {
            Text(
                text = "|",
                style = MaterialTheme.typography.bodyMedium,
                color = KitchenGreen,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun NextMealNudgeCard(
    vm: PlannerViewModel,
    nextMeal: Meal,
    nextMenu: List<Recipe>,
    highlighted: Boolean = false,
    onAskAction: () -> Unit = {},
) {
    val mealLower = nextMeal.title.lowercase(PlannerEngine.locale)
    val serveTime = vm.state.profile.time(nextMeal)
    KitchenContentTransition(
        target = nextMenu,
        label = "next meal nudge",
        animateSize = true,
    ) { shownMenu ->
        val hasPlan = shownMenu.isNotEmpty()
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                KitchenIcon(KitchenGlyph.SPARKLE, Modifier.size(16.dp), KitchenTerracotta)
                Text(
                    text = if (!hasPlan) "${nextMeal.title} hôm nay chưa có thực đơn."
                    else "${nextMeal.title} hôm nay · dọn cơm $serveTime",
                    style = MaterialTheme.typography.titleSmall,
                    color = KitchenInk,
                )
            }
            Surface(
                shape = KitchenCardShape,
                color = Color.White,
                border = BorderStroke(1.dp, KitchenCardBorder),
                modifier = Modifier.fillMaxWidth()
                    .spotlightTarget(highlighted, KitchenGreen, KitchenCardShape)
                    .testTag(if (hasPlan) "home-meal-planned" else "home-meal-empty"),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!hasPlan) {
                        Text(
                            "Để Bếp Nhà gợi ý mâm cơm hợp khẩu vị ${vm.state.profile.people} người.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = KitchenMuted,
                        )
                        KitchenActions(
                            first = { mod ->
                                Button(
                                    onClick = {
                                        onAskAction()
                                        vm.openAssistantForPrompt(
                                            "Gợi ý thực đơn cho $mealLower hôm nay cho ${vm.state.profile.people} người",
                                            vm.today,
                                            nextMeal,
                                        )
                                    },
                                    shape = CircleShape,
                                    colors = ButtonDefaults.buttonColors(containerColor = KitchenGreen, contentColor = Color.White),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                    modifier = mod.heightIn(min = 46.dp).testTag("home-ai-plan-next"),
                                ) {
                                    KitchenIcon(KitchenGlyph.SPARKLE, Modifier.size(16.dp), KitchenGold)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Nhờ Bếp soạn", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            },
                            second = { mod ->
                                OutlinedButton(
                                    onClick = { vm.openAddDish(vm.today, nextMeal) },
                                    shape = CircleShape,
                                    border = BorderStroke(1.dp, KitchenCardBorder),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                    modifier = mod.heightIn(min = 46.dp).testTag("home-manual-pick-next"),
                                ) {
                                    Icon(Icons.Outlined.Add, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text("Tự chọn món", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            },
                        )
                    } else {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            shownMenu.take(3).forEach { recipe ->
                                RecipePhoto(recipe, Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)))
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    shownMenu.joinToString(" · ") { it.name },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = KitchenInk,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${vm.engine.minutes(shownMenu)} phút · ${vm.state.profile.people} người",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = KitchenMuted,
                                )
                            }
                        }
                        KitchenActions(
                            first = { mod ->
                                Button(
                                    onClick = { vm.startCookAlong(vm.today, nextMeal) },
                                    shape = CircleShape,
                                    colors = ButtonDefaults.buttonColors(containerColor = KitchenGreen, contentColor = Color.White),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                    modifier = mod.heightIn(min = 46.dp).testTag("home-cook-next"),
                                ) {
                                    Icon(Icons.Outlined.PlayArrow, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text("Nấu ngay", maxLines = 1)
                                }
                            },
                            second = { mod ->
                                OutlinedButton(
                                    onClick = { vm.openShoppingForMeal(vm.today, nextMeal) },
                                    shape = CircleShape,
                                    border = BorderStroke(1.dp, KitchenCardBorder),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                    modifier = mod.heightIn(min = 46.dp).testTag("home-shop-next"),
                                ) {
                                    Icon(Icons.Outlined.ShoppingCart, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text("Đi chợ", maxLines = 1)
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CoreHeroBentoRow(
    onAskKitchen: () -> Unit,
    onCookAlong: () -> Unit,
    stackVertically: Boolean,
    highlightAsk: Boolean = false,
    dimAsk: Boolean = false,
    highlightCook: Boolean = false,
    dimCook: Boolean = false,
) {
    val askCard: @Composable (Modifier) -> Unit = { mod ->
        HeroBentoCard(
            title = "Hỏi bếp",
            subtitle = "Lên thực đơn, gợi ý món từ tủ lạnh",
            titleColor = KitchenGreen,
            gradient = listOf(Color(0xFFECF4E4), Color(0xFFF6FAF2)),
            borderColor = Color(0xFFD4E5C7),
            badgeBg = KitchenGreen,
            badgeTint = KitchenGold,
            glyph = KitchenGlyph.ASSISTANT,
            testTag = "hero-ask-kitchen",
            modifier = mod.spotlightDim(dimAsk).spotlightTarget(highlightAsk, KitchenGreen, KitchenCardShape),
            onClick = onAskKitchen,
        )
    }
    val cookCard: @Composable (Modifier) -> Unit = { mod ->
        HeroBentoCard(
            title = "Nấu cùng tôi",
            subtitle = "Đọc bước rảnh tay & hẹn giờ",
            titleColor = KitchenTerracotta,
            gradient = listOf(Color(0xFFFCEEE2), Color(0xFFFFF8F2)),
            borderColor = Color(0xFFF0D8C6),
            badgeBg = KitchenTerracotta,
            badgeTint = Color.White,
            glyph = KitchenGlyph.POT,
            testTag = "hero-cook-along",
            modifier = mod.spotlightDim(dimCook).spotlightTarget(highlightCook, KitchenTerracotta, KitchenCardShape),
            onClick = onCookAlong,
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (highlightAsk) {
            SpotlightBadge("👆 Bấm để hỏi Bếp", KitchenGreen)
        } else if (highlightCook) {
            Box(Modifier.fillMaxWidth()) {
                SpotlightBadge(
                    "👆 Đứng bếp bấm đây",
                    KitchenTerracotta,
                    modifier = Modifier.align(if (stackVertically) Alignment.CenterStart else Alignment.CenterEnd),
                )
            }
        }
        if (stackVertically) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                askCard(Modifier.fillMaxWidth())
                cookCard(Modifier.fillMaxWidth())
            }
        } else {
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                askCard(Modifier.weight(1f).fillMaxHeight())
                cookCard(Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
}

@Composable
private fun HeroBentoCard(
    title: String,
    subtitle: String,
    titleColor: Color,
    gradient: List<Color>,
    borderColor: Color,
    badgeBg: Color,
    badgeTint: Color,
    glyph: KitchenGlyph,
    testTag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = interaction,
        shape = KitchenCardShape,
        color = Color.Transparent,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier.pressCompression(interaction).testTag(testTag),
    ) {
        Box(
            Modifier.fillMaxSize()
                .background(Brush.linearGradient(gradient))
                .padding(14.dp)
                .heightIn(min = 122.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(bottom = 36.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = titleColor)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = KitchenMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Box(
                Modifier.align(Alignment.BottomEnd)
                    .size(40.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(badgeBg),
                contentAlignment = Alignment.Center,
            ) {
                KitchenIcon(glyph, Modifier.size(22.dp), tint = badgeTint)
            }
        }
    }
}

private fun LazyItemScope.searchSwapItem(motion: Boolean): Modifier =
    if (motion) Modifier.animateItem(
        fadeInSpec = tween(200, delayMillis = 90, easing = KitchenFastEase),
        fadeOutSpec = tween(110, easing = KitchenFastEase),
        placementSpec = placementSpring,
    ) else Modifier

private val SearchHint = Color(0xFF7D7B73)

@Composable fun KitchenDateStrip(vm: PlannerViewModel, mealFilter: Meal? = vm.state.meal) {
    val motion = rememberMotionEnabled()
    val scroll = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(vm.state.date) {
        val index = vm.days.indexOf(vm.state.date)
        if (index >= 0) scroll.animateScrollToItem(index)
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val large = LocalDensity.current.fontScale > 1.3f
        val width = ((maxWidth - 76.dp) / 7).coerceAtLeast(if (large) 64.dp else 40.dp)
        LazyRow(state = scroll, contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(vm.days, key = { it.toString() }) { day ->
                val active = vm.state.date == day
                val conflicts = remember(day, mealFilter, vm.state.plans, vm.state.diet, vm.state.profile.people) {
                    vm.dayConflictCount(day, mealFilter)
                }
                val interaction = remember { MutableInteractionSource() }
                val bg by animateColorAsState(if (active) KitchenGreen else Color(0xFFD7EAB7), tween(200, easing = KitchenFastEase), label = "date bg")
                val fg by animateColorAsState(if (active) Color.White else KitchenGreen, tween(200, easing = KitchenFastEase), label = "date fg")
                val activeScale by animateFloatAsState(if (active && motion) 1.03f else 1f, selectionSpring, label = "date scale")
                val dotColor by animateColorAsState(if (active) KitchenGold else DietConflictInk, tween(180, easing = KitchenFastEase), label = "dot color")
                Surface(
                    onClick = { vm.selectDate(day) },
                    interactionSource = interaction,
                    shape = RoundedCornerShape(12.dp),
                    color = bg,
                    contentColor = fg,
                    modifier = Modifier.width(width).heightIn(min = 64.dp)
                        .graphicsLayer { scaleX = activeScale; scaleY = activeScale }
                        .pressCompression(interaction)
                        .testTag("date-$day")
                        .semantics { selected = active },
                ) {
                    Column(Modifier.padding(horizontal = 4.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(PlannerEngine.weekdayShort(day), style = MaterialTheme.typography.labelSmall)
                        Text(day.dayOfMonth.toString(), style = MaterialTheme.typography.titleSmall)
                        AnimatedVisibility(
                            visible = conflicts > 0,
                            enter = if (motion) scaleIn(tactileSpring) + fadeIn(tween(180, easing = KitchenFastEase)) else EnterTransition.None,
                            exit = if (motion) scaleOut(tween(140, easing = KitchenFastEase)) + fadeOut(tween(140, easing = KitchenFastEase)) else ExitTransition.None,
                        ) {
                            Box(Modifier.size(6.dp).clip(CircleShape).background(dotColor))
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun TodayCategories(catalog: List<Recipe>, category: String?, onCategory: (String?) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val kinds = listOf<RecipeKind?>(null) + RecipeKind.entries
        items(kinds, key = { it?.name ?: "all" }) { kind ->
            val active = category == kind?.name
            val interaction = remember { MutableInteractionSource() }
            val borderColor by animateColorAsState(if (active) KitchenGreen else KitchenCardBorder, tween(180, easing = KitchenFastEase), label = "cat border")
            Surface(onClick = { onCategory(kind?.name) }, interactionSource = interaction, shape = RoundedCornerShape(14.dp),
                color = Color.White, border = BorderStroke(if (active) 1.5.dp else 1.dp, borderColor),
                modifier = Modifier.width(if (LocalDensity.current.fontScale > 1.3f) 110.dp else 82.dp)
                    .pressCompression(interaction)
                    .testTag("today-category-${kind?.name ?: "all"}").semantics { selected = active }) {
                Column(Modifier.padding(5.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    catalog.firstOrNull { kind == null || it.kind == kind }?.let { RecipePhoto(it, Modifier.fillMaxWidth().height(74.dp).clip(RoundedCornerShape(10.dp))) }
                    Text(kind?.label ?: "Tất cả", style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, color = KitchenGreen)
                }
            }
        }
    }
}

@Composable private fun TodayDiscoveryCard(vm: PlannerViewModel, recipe: Recipe) {
    val saved = recipe.id in vm.state.favorites
    val cardInteraction = remember { MutableInteractionSource() }
    val favInteraction = remember { MutableInteractionSource() }
    val favTint by animateColorAsState(if (saved) KitchenTerracotta else KitchenMuted, tween(180, easing = KitchenFastEase), label = "disc fav tint")
    Surface(onClick = { vm.openRecipe(recipe.id) }, interactionSource = cardInteraction, color = Color.White, shape = KitchenCardShape,
        border = BorderStroke(1.dp, KitchenCardBorder),
        modifier = Modifier.fillMaxWidth().pressCompression(cardInteraction, favInteraction).testTag("discover-${recipe.id}")) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box {
                RecipePhoto(recipe, Modifier.fillMaxWidth().aspectRatio(1.05f).clip(RoundedCornerShape(12.dp)))
                FilledIconButton(onClick = { vm.toggleFavorite(recipe.id) }, interactionSource = favInteraction,
                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(40.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.White, contentColor = favTint)) {
                    KitchenContentTransition(saved, "disc fav", animateSize = false) { isSaved ->
                        Icon(if (isSaved) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
                            if (isSaved) "Bỏ lưu ${recipe.name}" else "Lưu ${recipe.name}", Modifier.size(20.dp))
                    }
                }
            }
            Text(recipe.name, style = MaterialTheme.typography.titleSmall, color = KitchenInk, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Surface(color = Color(0xFFEBF4DC), shape = RoundedCornerShape(5.dp)) {
                Text(recipe.kind.label, Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium, color = KitchenGreen)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                KitchenIcon(KitchenGlyph.CLOCK, Modifier.size(14.dp), KitchenMuted)
                Text("${recipe.minutes} phút · ${PlannerEngine.caloriesLabel(recipe.calories)}", style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
            }
        }
    }
}
