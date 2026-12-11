package vn.team03.bepnha

import kotlinx.coroutines.launch

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable fun TodayDashboard(vm: PlannerViewModel) {
    val query = vm.todayQuery
    val category = vm.todayCategory
    val catalog = remember(vm.engine) { vm.engine.recipes.values.toList() }
    var filters by remember { mutableStateOf(false) }
    val browsing = vm.todayBrowsing
    val diet = vm.state.diet
    val mealKey = vm.state.key
    val favorites = vm.state.favorites
    val plans = vm.state.plans
    val done = vm.state.done
    val currentMeal = vm.currentTimeMeal
    // Saved, recently cooked and in-season dishes get a small boost, also when nothing is typed yet.
    val personal = remember(favorites, plans, done, currentMeal, vm.today) {
        SearchPersonalization(favorites, vm.engine.cookCounts(vm.state, vm.today), currentMeal)
    }
    val results = remember(catalog, query, category, diet, mealKey, personal) {
        val inCategory = catalog.filter { category == null || it.kind.name == category }
        // Best text match first; among equal text matches, dishes fitting the family's diet come before personal boosts.
        vm.engine.search.search(query, inCategory, personal = personal)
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
    val scroll = androidx.compose.foundation.lazy.rememberLazyListState()
    val scope = rememberCoroutineScope()
    val columns = if (LocalDensity.current.fontScale > 1.3f) 1 else 2
    val motion = rememberMotionEnabled()
    val selectCategory: (String?) -> Unit = { value -> vm.selectTodayCategory(value); keyboard?.hide(); scope.launch { scroll.scrollToItem(0) } }
    val browseAll = { vm.browseAllRecipes(); keyboard?.hide(); scope.launch { scroll.scrollToItem(0) }; Unit }
    var wasBrowsing by remember { mutableStateOf(browsing) }
    LaunchedEffect(browsing) {
        if (wasBrowsing && !browsing) {
            keyboard?.hide()
            // Drop focus so tapping the search bar again re-enters search mode.
            focusManager.clearFocus()
            scroll.scrollToItem(0)
        }
        wasBrowsing = browsing
    }
    // The home header's green band shrinks away and the card settles a little lower as search opens.
    val bandHeight by animateDpAsState(if (browsing) 0.dp else 32.dp, tween(240, easing = KitchenFastEase), label = "search band")
    val cardTop by animateDpAsState(if (browsing) 8.dp else 0.dp, tween(240, easing = KitchenFastEase), label = "search top")
    LazyColumn(Modifier.fillMaxSize().testTag("today-list"), state = scroll, contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item("intro") {
            // The green header continues behind the top half of the search card, so the card straddles its rounded edge.
            Box(Modifier.fillMaxWidth().padding(top = cardTop)) {
                if (bandHeight > 0.dp) Box(Modifier.fillMaxWidth().height(bandHeight)
                    .background(KitchenGreen, RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp)))
                Surface(shape = RoundedCornerShape(16.dp), color = Color.White, shadowElevation = 6.dp,
                    modifier = Modifier.padding(horizontal = 20.dp).fillMaxWidth()) {
                    Row(Modifier.heightIn(min = 60.dp).padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Search, null, Modifier.size(26.dp), tint = SearchHint)
                        Spacer(Modifier.width(12.dp))
                        BasicTextField(value = query, onValueChange = { vm.updateTodayQuery(it) },
                            modifier = Modifier.weight(1f).focusRequester(searchFocus)
                                .onFocusChanged { if (it.isFocused) vm.startTodaySearch() }
                                .testTag("today-search"), singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = KitchenInk), cursorBrush = SolidColor(KitchenGreen),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                            decorationBox = { field ->
                                Box(contentAlignment = Alignment.CenterStart) {
                                    if (query.isEmpty()) Text("Tìm món hoặc nguyên liệu", style = MaterialTheme.typography.bodyLarge,
                                        color = SearchHint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    field()
                                }
                            })
                        if (query.isNotEmpty()) IconButton(onClick = { vm.updateTodayQuery(""); searchFocus.requestFocus() }) { Icon(Icons.Outlined.Close, "Xóa tìm kiếm", tint = KitchenMuted) }
                        Box {
                            Surface(onClick = { filters = true }, shape = RoundedCornerShape(12.dp), color = SearchFilter,
                                modifier = Modifier.size(48.dp).testTag("today-filters").semantics { contentDescription = "Lọc nhóm món" }) {
                                Box(contentAlignment = Alignment.Center) { KitchenIcon(KitchenGlyph.SLIDERS, Modifier.size(26.dp), Color.White) }
                            }
                            DropdownMenu(expanded = filters, onDismissRequest = { filters = false }) {
                                DropdownMenuItem(text = { Text("Tất cả công thức") }, onClick = { browseAll(); filters = false })
                                RecipeKind.entries.forEach { kind ->
                                    DropdownMenuItem(text = { Text(kind.label) }, onClick = { selectCategory(kind.name); filters = false })
                                }
                            }
                        }
                    }
                }
            }
        }
        // Every block fades and slides into place, so switching between home and search results is animated.
        if (browsing) {
            item("categories") { Box(searchSwapItem(motion)) { TodayCategories(catalog, category, selectCategory) } }
            item("results-heading") {
                Column(Modifier.then(searchSwapItem(motion)).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${results.size} công thức", style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.semantics { heading() })
                    if (results.isEmpty()) Text("Chưa tìm thấy món phù hợp. Bạn thử tên món hoặc nguyên liệu khác nhé.", color = KitchenMuted)
                    TextButton(onClick = { vm.exitTodayBrowse(); keyboard?.hide(); scope.launch { scroll.scrollToItem(0) } }) { Text("Về trang chủ") }
                }
            }
            items(results, key = { "result-${it.id}" }) { recipe ->
                Box(Modifier.padding(horizontal = 20.dp).then(searchSwapItem(motion))) { RecipeCard(vm, recipe) }
            }
        } else {
            item("explore-heading") {
                Box(Modifier.then(searchSwapItem(motion)).padding(horizontal = 20.dp)) { KitchenSection("Khám phá nhóm món", "Tất cả") { browseAll() } }
            }
            item("categories") { Box(searchSwapItem(motion)) { TodayCategories(catalog, category, selectCategory) } }
            item("fridge") { Box(Modifier.then(searchSwapItem(motion)).padding(horizontal = 20.dp)) { FridgePromo(vm) } }
            val recommendations = catalog.filterNot { recipe ->
                vm.assessRecipe(recipe).blocked
            }.take(6)
            if (recommendations.isNotEmpty()) {
                item("recipes-heading") {
                    Box(Modifier.then(searchSwapItem(motion)).padding(horizontal = 20.dp)) { KitchenSection("Khám phá công thức", "Tất cả") { browseAll() } }
                }
                items(recommendations.chunked(columns), key = { "discover-${it.first().id}" }) { row ->
                    Row(Modifier.then(searchSwapItem(motion)).padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { recipe -> Box(Modifier.weight(1f)) { TodayDiscoveryCard(vm, recipe) } }
                        if (row.size < columns) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/**
 * Item motion for the home ↔ search swap: outgoing blocks fade first and incoming ones fade in just after,
 * so the two layouts do not show on top of each other mid-transition.
 */
private fun LazyItemScope.searchSwapItem(motion: Boolean): Modifier =
    if (motion) Modifier.animateItem(
        fadeInSpec = tween(200, delayMillis = 110, easing = KitchenFastEase),
        fadeOutSpec = tween(110, easing = KitchenFastEase),
        placementSpec = placementSpring,
    ) else Modifier

private val SearchHint = Color(0xFF9A9A9A)
/** Light-green filter key; dark enough that its white glyph keeps 3:1 contrast. */
private val SearchFilter = Color(0xFF689F38)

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
                        androidx.compose.animation.AnimatedVisibility(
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
            Text(recipe.name, style = MaterialTheme.typography.titleSmall, color = KitchenInk)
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
