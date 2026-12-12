package vn.team03.bepnha

import android.app.Application
import android.content.Intent
import android.media.AudioManager
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.SavedStateHandle
import vn.team03.bepnha.voice.CookCommand
import vn.team03.bepnha.voice.LiveCall
import vn.team03.bepnha.voice.LiveCookController
import vn.team03.bepnha.voice.LiveCookEngine
import vn.team03.bepnha.voice.LiveCookSetup
import vn.team03.bepnha.voice.LiveCookState
import vn.team03.bepnha.voice.SpeechState
import vn.team03.bepnha.voice.VoiceCommand
import vn.team03.bepnha.voice.VoiceController
import vn.team03.bepnha.voice.VoiceState
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import org.json.JSONObject
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

private const val CookMediaMuted = "Âm lượng đa phương tiện đang tắt. Hãy tăng âm lượng để nghe hướng dẫn."
private const val CookTtsUnsupportedBase = "Máy chưa có giọng đọc tiếng Việt. Vào Cài đặt > Chuyển văn bản thành giọng nói để tải tiếng Việt"

class PlannerViewModel(application: Application, private val savedState: SavedStateHandle) : AndroidViewModel(application) {
    val engine = RecipeRepository(application) { cloudAiEnabled }.engine
    private val storage = PlannerStorage(application, engine)
    var today by mutableStateOf(PlannerEngine.today()); private set
    var state by mutableStateOf(storage.load(today)); private set
    private val cloudAiEnabled: Boolean get() = state.security.cloudAiEnabled
    private val appLockPolicy = AppLockPolicy()
    var appLocked by mutableStateOf(state.security.appLockEnabled); private set
    var appLockError by mutableStateOf<String?>(null); private set
    internal var localDataVersion by mutableIntStateOf(0); private set
    @Volatile private var dataVersionCounter = 0
    var showWelcome by mutableStateOf(!storage.welcomeSeen()); private set
    var onboarding by mutableStateOf(storage.loadOnboarding()); private set
    val showOnboardingIntro: Boolean get() = !showWelcome && onboarding.introPending
    val activeHomeSpotlight: SpotlightStep?
        get() = if (
            !showWelcome &&
            !onboarding.introPending &&
            !syncNeedsChoice &&
            screen == Screen.TODAY &&
            !todayBrowsing &&
            !assistantVisible &&
            cookAlong == null &&
            sheet == null
        ) onboarding.spotlightStep else null
    fun shouldShowHint(hint: FeatureHint): Boolean = onboarding.shouldShowHint(hint)
    var authBusy by mutableStateOf(false); private set
    var authSigningOut by mutableStateOf(false); private set
    var wipeInProgress by mutableStateOf(false); private set
    @Volatile private var wipeInProgressFlag = false
    var authError by mutableStateOf<String?>(null); private set
    var passwordResetBusy by mutableStateOf(false); private set
    var passwordResetError by mutableStateOf<String?>(null); private set
    var passwordResetSentTo by mutableStateOf<String?>(null); private set
    var passwordResetSentCount by mutableIntStateOf(0); private set
    private var resetSeq = 0
    var pendingWelcomeAccount by mutableStateOf<AccountProfile?>(null); private set
    private var authEpoch = 0
    @Volatile private var authEpochCounter = 0
    private var activeSignInEpoch: Int? = null
    private var authStateDetach: (() -> Unit)? = null
    private fun bumpAuthEpoch(): Int {
        authEpoch++
        authEpochCounter = authEpoch
        resetSeq++
        passwordResetBusy = false
        passwordResetError = null
        passwordResetSentTo = null
        return authEpoch
    }
    fun currentAuthEpoch(): Int = authEpochCounter
    fun isAuthEpochActive(epoch: Int): Boolean = epoch == authEpochCounter && !wipeInProgressFlag
    private var nav by mutableStateOf(NavigationState())
    val screen: Screen get() = nav.current
    internal val navReturning: Boolean get() = nav.returning
    var sheet by mutableStateOf<PlannerSheet?>(null); private set
    internal var sheetVersion by mutableIntStateOf(0); private set
    internal var sheetSessionId by mutableIntStateOf(0); private set
    private var returnToConflictReview = false
    internal var notificationVersion by mutableIntStateOf(0); private set
    internal var clockMillis: () -> Long = { System.currentTimeMillis() }
    var now by mutableLongStateOf(clockMillis()); private set
    internal var clockTime: () -> LocalTime = { Instant.ofEpochMilli(now).atZone(PlannerEngine.zone).toLocalTime() }
    private var cookServeOverrides by mutableStateOf<Map<String, Long>>(emptyMap())
    val cookServeOverrideMillis: Long? get() = cookServeOverrides[state.key]
    val currentTimeMeal: Meal get() = PlannerEngine.currentMeal(clockTime(), state.profile)
    var message by mutableStateOf<String?>(null); private set
    var notifications by mutableStateOf(ReminderStore.canNotify(application)); private set
    var exactAlarms by mutableStateOf(ReminderStore.canScheduleExact(application)); private set

    private var todayQueryState by mutableStateOf(savedState.get<String>("today-query").orEmpty())
    var todayQuery: String
        get() = todayQueryState
        private set(value) { todayQueryState = value.take(100); savedState["today-query"] = todayQueryState }
    private var todayCategoryState by mutableStateOf(savedState.get<String?>("today-category"))
    val todayCategory: String? get() = todayCategoryState
    private var todayShowAllState by mutableStateOf(savedState.get<Boolean>("today-show-all") ?: false)
    val todayShowAll: Boolean get() = todayShowAllState
    /** Set when the user focuses or types in the home search bar; clearing the text keeps the search page open. */
    private var todaySearchingState by mutableStateOf(savedState.get<Boolean>("today-searching") ?: false)
    private var todayFavoritesOnlyState by mutableStateOf(savedState.get<Boolean>("today-fav-only") ?: false)
    val todayFavoritesOnly: Boolean get() = todayFavoritesOnlyState
    val todayBrowsing: Boolean get() = todayShowAllState || todaySearchingState || todayQueryState.isNotBlank() || todayCategoryState != null || todayFavoritesOnlyState
    val todayBrowseTitle: String
        get() = when {
            todayFavoritesOnlyState -> "Món đã lưu"
            todayCategoryState != null -> RecipeKind.entries.firstOrNull { it.name == todayCategoryState }?.label ?: "Tìm công thức"
            todayShowAllState -> "Tất cả công thức"
            else -> "Tìm công thức"
        }
    var planWeekMode by mutableStateOf(savedState.get<Boolean>("plan-week-mode") ?: false); private set

    // Home Search Bar rotating typewriter hints (local immediately, optional Gemini batch cached per meal period).
    private var homePromptCacheKey: HomePromptProvider.CacheKey? = null
    private var homePromptJob: Job? = null
    var homeSearchPrompts by mutableStateOf<List<String>>(emptyList()); private set

    // Fridge quick-picker draft inside "Hỏi bếp" sheet.
    var fridgeItems by mutableStateOf(listOf<String>()); private set
    var fridgeDraft by mutableStateOf("")
    var fridgeMeal by mutableStateOf(if (state.meal.tray) state.meal else Meal.DINNER); private set
    var assistantVisible by mutableStateOf(false); private set
    private val chatStore = ChatStore(application)
    private var historyState by mutableStateOf(chatStore.load(engine.recipes.keys))
    /** Restored from the device on start (text only); every change is saved in the background. */
    var assistantHistory: List<AssistantChatMessage>
        get() = historyState
        private set(value) {
            historyState = value
            writes.trySend(LocalWrite.SaveChat(ChatStore.keep(value, unansweredMessageIds.toSet()), chatVersion))
            sync?.onLocalChange()
        }
    private var questionState by mutableStateOf(savedState.get<String>("assistant-draft").orEmpty())
    var assistantQuestion: String
        get() = questionState
        set(value) { questionState = value.take(1000); savedState["assistant-draft"] = questionState }
    var assistantBusy by mutableStateOf(false); private set
    var assistantStatus by mutableStateOf<String?>(null); private set
    var assistantStreamingText by mutableStateOf(""); private set
    var assistantError by mutableStateOf<String?>(null); private set
    var assistantProposal by mutableStateOf<AssistantProposal?>(null); private set
    var assistantRecipeId by mutableStateOf<String?>(null); private set
    private data class MealSuggestions(val base: PlannerState, val options: List<AssistantMealSuggestion>, val messageId: String, val requestId: String, val constraints: PantryConstraints?)
    private var offeredMeals by mutableStateOf<MealSuggestions?>(null)
    val assistantMealSuggestions get() = offeredMeals?.options.orEmpty()
    val assistantMealMessageId get() = offeredMeals?.messageId
    private var revisingProposal by mutableStateOf<AssistantProposal?>(null)
    val assistantRevisionTarget: String?
        get() = revisingProposal?.actions?.firstOrNull()?.let { action ->
            "${action.meal.title} · ${PlannerEngine.fullDate(action.date)}"
        }
    private var lastMenuChanges = emptyList<AssistantAction>()
    private var assistantOrigin = Screen.TODAY
    private var returnRecipeId: String? = null
    private data class Turn(
        val prompt: String,
        val history: List<AssistantChatMessage>,
        val base: PlannerState,
        val today: LocalDate,
        val origin: Screen,
        val recipeId: String?,
        val pendingChanges: List<AssistantAction>,
        val lastChanges: List<AssistantAction>,
        val suggestions: MealSuggestions?,
        val comparing: Boolean,
        val messageId: String,
    )
    private var generation = 0L
    private var activeJob: Job? = null
    private var activeTurn: Turn? = null
    private var failedTurn: Turn? = null
    private val unansweredMessageIds = mutableSetOf<String>()
    var failedMessageId by mutableStateOf<String?>(null); private set
    val assistantConfigured get() = BuildConfig.DEBUG && BuildConfig.FIREBASE_CONFIGURED
    val canRetryAssistant get() = failedMessageId != null && !assistantBusy && assistantProposal == null
    private val firebaseAssistantProvider = if (assistantConfigured) FirebaseAssistantProvider(application, AgentTools.compactCatalog(engine)) else null
    private val assistantService = AssistantService(engine, firebaseAssistantProvider)
    private val aiRateLimiter = AiRateLimiter(clock = SystemClock::elapsedRealtime)
    internal var assistantTransport: (suspend (String, List<AssistantChatMessage>, org.json.JSONObject) -> AssistantReply)? = null
    private val commands = AssistantCommands(engine)
    private sealed interface LocalWrite {
        data class SavePlanner(
            val snapshot: PlannerState,
            val outcome: String?,
            val chatVersion: Int,
        ) : LocalWrite
        data class SaveChat(val messages: List<AssistantChatMessage>, val version: Int) : LocalWrite
        data class ClearChat(val version: Int) : LocalWrite
        data class MarkWelcomeSeen(val dataVersion: Int) : LocalWrite
        data class MarkWelcomeSeenAndOnboarding(val snapshot: OnboardingState, val dataVersion: Int) : LocalWrite
        data class SaveOnboarding(val snapshot: OnboardingState, val dataVersion: Int) : LocalWrite
        data class SignOutStaleAuth(val expectedUid: String, val requiredEpoch: Int) : LocalWrite
        data class SignOutUnauthenticated(val requiredEpoch: Int) : LocalWrite
        data class SignOutClean(val dataVersion: Int) : LocalWrite
        data class Wipe(val dataVersion: Int) : LocalWrite
    }
    // Serialize writes and deletion so pending saves cannot restore erased data.
    private val writes = Channel<LocalWrite>(Channel.UNLIMITED)
    @Volatile private var chatVersion = 0
    private val undo = AssistantUndo()
    /** Reads [state], so it recomposes whenever the data the last change left behind is edited. */
    val canUndoAssistant get() = undo.canUndo(state)
    /** One pending Activity-side effect (share sheet, calendar, permission screen); see [consumeEffect]. */
    var effect by mutableStateOf<PlannerEffect?>(null); private set
    fun consumeEffect(shown: PlannerEffect) { if (effect == shown) effect = null }

    // ---- Voice: speak to the assistant and hear its replies ----
    internal var voiceFactory: (Application) -> VoiceController = { VoiceController.create(it) }
    private var voiceController: VoiceController? = null
    /** Created on first use (assistant opened); the main thread owns it. */
    val voice: VoiceController
        get() = voiceController ?: voiceFactory(getApplication()).also { created ->
            voiceController = created
            created.setRate(state.voice.rate)
            viewModelScope.launch { created.state.collect(::onVoice) }
            viewModelScope.launch {
                created.speech.collect { speech ->
                    if (speech == SpeechState.Unsupported && voiceNotice == CookMediaMuted) voiceNotice = null
                }
            }
            // Read new replies and pending proposals aloud while the assistant is open.
            viewModelScope.launch {
                snapshotFlow { assistantHistory.lastOrNull() to assistantProposal }.collect { (last, proposal) -> speakNew(last, proposal) }
            }
        }
    /** Shown under the microphone: what went wrong while listening, or what to say next. */
    var voiceNotice by mutableStateOf<String?>(null); private set
    private var spokenMessageId: String? = null
    private var spokenProposal: AssistantProposal? = null

    fun startListening() {
        if (!assistantVisible || assistantBusy) return
        voiceNotice = null
        voice.start()
    }
    fun stopListening() { voiceController?.stop() }
    fun stopSpeaking() { voiceController?.stopSpeaking() }
    /** "Đọc lại": reads the latest reply even when automatic reading is off. */
    fun readAgain() {
        val last = assistantHistory.lastOrNull { it.role == "assistant" } ?: return
        voice.speak(AssistantVoice.spoken(last.text))
    }

    private fun onVoice(heard: VoiceState) {
        val address = state.voice.addressAs
        if (cookAlong != null && !assistantVisible) { onCookVoice(heard); return }
        when (heard) {
            is VoiceState.Result -> {
                voice.reset()
                when (val intent = AssistantVoice.route(heard.text, assistantProposal != null)) {
                    HeardIntent.Confirm -> { assistantHistory = assistantHistory + AssistantChatMessage("user", heard.text); confirmAssistantProposal() }
                    HeardIntent.Cancel -> { assistantHistory = assistantHistory + AssistantChatMessage("user", heard.text); cancelAssistantProposal() }
                    HeardIntent.AskAgain -> { voiceNotice = AssistantVoice.askAgain(address); say(voiceNotice.orEmpty()) }
                    is HeardIntent.Send -> if (intent.text.isNotBlank()) askAssistant(intent.text)
                }
            }
            is VoiceState.Error -> {
                voice.reset()
                voiceNotice = AssistantVoice.error(heard.kind, address)
                say(voiceNotice.orEmpty())
            }
            else -> Unit
        }
    }

    private fun speakNew(last: AssistantChatMessage?, proposal: AssistantProposal?) {
        val parts = mutableListOf<String>()
        if (last != null && last.role == "assistant" && last.id != spokenMessageId) { spokenMessageId = last.id; parts += last.text }
        if (proposal != null && proposal !== spokenProposal) {
            spokenProposal = proposal
            val meals = proposal.actions.filter { it.type == AssistantActionType.swap_recipe }.map { it.date to it.meal }.distinct().size
            parts += AssistantVoice.proposalPrompt(proposal.descriptions, meals, state.voice.addressAs)
        }
        if (parts.isNotEmpty()) say(parts.joinToString(". "))
    }

    private fun say(text: String) {
        if (!appLocked && assistantVisible && state.voice.readAloud && text.isNotBlank()) voiceController?.speak(AssistantVoice.spoken(text))
    }

    fun saveDiet(diet: DietProfile) {
        val known = engine.recipes.values.flatMap { it.ingredients }.map { it.name }.toSet()
        val cleaned = diet.copy(
            tags = diet.tags intersect Recipe.TAGS,
            allergens = diet.allergens intersect Recipe.ALLERGENS,
            avoid = diet.avoid intersect known,
            tagSeverities = diet.tagSeverities.filterKeys { it in Recipe.TAGS },
            customRequirements = diet.customRequirements.mapNotNull { req ->
                val raw = req.rawText.trim().take(80)
                if (raw.isEmpty()) null else req.copy(rawText = raw)
            }.distinctBy { "${it.scope}:${it.mealKey}:${MealPlanning.normalize(it.rawText)}" }.take(20),
        )
        val nextBase = state.copy(diet = cleaned)
        val result = if (weekConflicts(cleaned).any { it.hasHardConflict }) {
            MealPlanner(engine).reconcileWeek(nextBase, days, cleaned)
        } else ReconcileResult(nextBase, 0, 0, 0)
        val normalized = engine.normalizeDate(result.state, today)
        update(normalized)
        message = "Đã lưu hồ sơ ăn uống. " + reconciliationMessage(result.copy(state = normalized))
    }

    fun autoResolveWeekConflicts() {
        val result = MealPlanner(engine).reconcileWeek(state, days)
        update(result.state)
        dismissSheet()
        message = if (result.replacedDishes == 0 && result.remainingConflicts == 0) {
            "Không có bữa xung đột cần tự động đổi. " + reconciliationMessage(result)
        } else reconciliationMessage(result)
    }

    private fun reconciliationMessage(result: ReconcileResult): String = buildString {
        if (result.replacedDishes > 0) {
            append("Đã tự động đổi ${result.replacedDishes} món xung đột trong ${result.replacedMeals} bữa.")
        }
        if (result.remainingConflicts > 0) {
            if (isNotEmpty()) append(' ')
            append("Còn ${result.remainingConflicts} bữa chưa tìm được món thay thế phù hợp.")
        }
        val softCount = weekConflicts(result.state).count { meal ->
            meal.hasWarnings || meal.mealIssues.any { it.severity == IssueSeverity.UNVERIFIED } ||
                meal.dishes.any { it.assessment.unverified.isNotEmpty() }
        }
        if (softCount > 0) {
            if (isNotEmpty()) append(' ')
            append("Có $softCount bữa có lưu ý cần kiểm tra.")
        }
        val hasAnyPlan = days.any { day -> engine.meals.any { meal -> PlannerEngine.key(day, meal) in result.state.plans } }
        if (isEmpty()) {
            append(if (hasAnyPlan) "Tất cả các bữa đã lên đều phù hợp." else "Bếp Nhà sẽ áp dụng hồ sơ này khi bạn soạn thực đơn.")
        }
    }
    /** A typed term as an allergen code ("tôm" → shrimp) or canonical ingredient names; null when unknown. */
    fun resolveDietTerm(term: String): Pair<String?, Set<String>>? = runCatching { commands.resolveAvoid(term.trim()) }.getOrNull()
    /** Evaluates one dish against the family's diet profile (and meal-scoped custom rules). */
    fun assessRecipe(
        recipe: Recipe,
        date: LocalDate = state.date,
        meal: Meal = state.meal,
        diet: DietProfile = state.diet,
    ): RecipeAssessment = engine.evaluator.assessRecipe(recipe, diet, PlannerEngine.key(date, meal))
    fun assessMeal(
        date: LocalDate = state.date,
        meal: Meal = state.meal,
        diet: DietProfile = state.diet,
    ): MealAssessment {
        val key = PlannerEngine.key(date, meal)
        if (!engine.validPlan(state.plans[key].orEmpty(), meal)) return MealAssessment(emptyList(), emptyList())
        return engine.evaluator.assessMeal(engine.menu(state, date, meal), diet, state.profile.people, engine, key)
    }
    fun recipeNutrition(recipe: Recipe): RecipeNutrition = engine.evaluator.recipeNutrition(recipe)
    /** Detailed conflict audit across the 7-day plan for [diet]. */
    fun weekConflicts(diet: DietProfile = state.diet): List<MealConflictSummary> =
        weekConflicts(state, diet)
    private fun weekConflicts(snapshot: PlannerState, diet: DietProfile = snapshot.diet): List<MealConflictSummary> =
        engine.evaluator.auditWeek(snapshot, days, engine, diet)
    /** How many planned meals this week contain a dish that conflicts with [diet]. */
    fun mealsOutsideDiet(diet: DietProfile = state.diet): Int = weekConflicts(diet).count { it.hasHardConflict }
    fun dayConflictCount(date: LocalDate, meal: Meal? = state.meal): Int {
        val mealsToCheck = if (meal != null) listOf(meal) else engine.meals
        return mealsToCheck.sumOf { targetMeal ->
            val key = PlannerEngine.key(date, targetMeal)
            if (!engine.validPlan(state.plans[key].orEmpty(), targetMeal)) 0
            else {
                val assessment = engine.evaluator.assessMeal(
                    engine.menu(state, date, targetMeal),
                    state.diet,
                    state.profile.people,
                    engine,
                    key,
                )
                assessment.dishAssessments.count { it.blocked } +
                    assessment.mealIssues.count { it.severity == IssueSeverity.BLOCK }
            }
        }
    }
    fun openConflictReview() {
        returnToConflictReview = false
        presentSheet(PlannerSheet.ConflictReview)
    }
    fun openMealSwap(date: LocalDate, meal: Meal, index: Int, fromConflictReview: Boolean = false) {
        returnToConflictReview = fromConflictReview
        if (date in days) update(state.copy(date = date, meal = meal))
        presentSheet(PlannerSheet.Swap(index))
    }

    fun saveVoiceSettings(
        addressAs: String,
        readAloud: Boolean,
        rate: Float,
        liveVoice: String = state.voice.liveVoice,
        silent: Boolean = false,
    ) {
        val settings = VoiceSettings(VoiceSettings.clean(addressAs), readAloud, rate.coerceIn(VoiceController.MIN_RATE, VoiceController.MAX_RATE),
            VoiceSettings.liveVoice(liveVoice))
        if (settings == state.voice) return
        update(state.copy(voice = settings))
        voiceController?.setRate(settings.rate)
        if (!readAloud) stopSpeaking()
        if (!silent) message = "Đã lưu cách trợ lý nói chuyện."
    }
    /** "Nghe thử" on the Family screen, at the chosen speed. */
    fun previewVoice(addressAs: String, rate: Float) {
        voice.setRate(rate)
        voice.speak("Chào ${VoiceSettings.clean(addressAs)}, mình là trợ lý Bếp Nhà. Hôm nay mình nấu gì nhé?")
    }

    // ---- Multi-device sync (Firestore, only while signed in with Google) ----
    internal var syncStatus by mutableStateOf<SyncStatus>(SyncStatus.Off); private set
    /** The phone and the account both hold data on first sign-in: the family picks which one to keep. */
    var syncNeedsChoice by mutableStateOf(false); private set
    var syncDeleting by mutableStateOf(false); private set
    private val syncHost = object : SyncController.Host {
        override val state: PlannerState get() = this@PlannerViewModel.state
        override val chat: List<AssistantChatMessage> get() = assistantHistory
        override val localUnreadable: Boolean get() = storage.unreadableEncryptedState
        override fun applyRemoteState(next: PlannerState) { if (next != this@PlannerViewModel.state) update(next) }
        override fun applyRemoteChat(messages: List<AssistantChatMessage>) { if (messages != assistantHistory) assistantHistory = messages }
        override fun onStatus(status: SyncStatus) { syncStatus = status }
        override fun onFirstSync(outcome: FirstSyncOutcome) {
            when (outcome) {
                FirstSyncOutcome.NEEDS_CHOICE -> syncNeedsChoice = true
                FirstSyncOutcome.TOOK_CLOUD -> {
                    if (showWelcome) finishWelcome(bindSync = false)
                    message = "Đã tải thực đơn và cài đặt từ tài khoản của bạn."
                }
                FirstSyncOutcome.UPLOADED -> message = "Đã bật đồng bộ: dữ liệu trên máy này được lưu vào tài khoản."
            }
        }
    }
    private val sync: SyncController? by lazy {
        if (!FirestoreSyncBackend.available(application)) null
        else SyncController(viewModelScope, FirestoreSyncBackend(), PrefsSyncBaseStore(application), engine, syncHost, today = { today })
    }

    /** Starts syncing when Firebase has a signed-in user that matches the account shown in the app. */
    private fun bindSyncIfSignedIn() {
        val signedIn = state.account.takeIf { it.isSignedIn }
        val pending = if (showWelcome) pendingWelcomeAccount?.takeIf { it.isSignedIn } else null
        val target = signedIn ?: pending ?: return
        val live = GoogleAuthManager.currentSignedInAccount(getApplication()) ?: return
        if (live.uid == target.uid && target.uid.isNotBlank()) {
            sync?.bind(target.uid, deferEmptyUpload = (signedIn == null))
        }
    }

    fun resolveSyncChoice(useCloud: Boolean) {
        syncNeedsChoice = false
        if (showWelcome) finishWelcome(bindSync = false)
        sync?.resolveChoice(useCloud)
        message = if (useCloud) "Đã dùng dữ liệu trên tài khoản cho máy này." else "Đã đưa dữ liệu máy này lên tài khoản."
    }

    /** Stop syncing before Firebase signs out, so pending changes are sent with the user's credentials. */
    fun stopSync() {
        syncNeedsChoice = false
        sync?.stop()
    }

    /** Deletes the account's cloud copy; [onDeleted] then signs out so nothing is uploaded again. */
    fun deleteCloudData(onDeleted: () -> Unit) {
        if (syncDeleting || authBusy || wipeInProgress) return
        val uid = state.account.uid.takeIf { state.account.isSignedIn && it.isNotBlank() } ?: return
        val controller = sync ?: return
        val capturedEpoch = authEpoch
        syncDeleting = true
        viewModelScope.launch {
            val result = runCatching { controller.deleteCloud(uid) }
            syncDeleting = false
            if (capturedEpoch != authEpoch || wipeInProgress) return@launch
            if (result.isSuccess) {
                message = "Đã xóa dữ liệu đồng bộ trên tài khoản. Dữ liệu trên máy này vẫn giữ nguyên."
                onDeleted()
            } else {
                message = "Chưa xóa được dữ liệu trên tài khoản. Bạn hãy kiểm tra mạng rồi thử lại."
                bindSyncIfSignedIn()
            }
        }
    }

    val syncStatusText: String?
        get() = when (val status = syncStatus) {
            SyncStatus.Off -> null
            SyncStatus.Connecting -> "Đang kết nối đồng bộ…"
            SyncStatus.Waiting -> "Đang chờ có mạng để đồng bộ"
            SyncStatus.Pending -> "Đang lưu lên tài khoản…"
            SyncStatus.NeedsChoice -> "Chờ bạn chọn dữ liệu để đồng bộ"
            is SyncStatus.Synced -> "Đã đồng bộ lúc ${PlannerEngine.time(status.at)}"
            is SyncStatus.Failed -> "Chưa đồng bộ được. Bạn hãy thử lại sau."
        }

    val hasUnsyncedChanges: Boolean
        get() = syncStatus is SyncStatus.Pending || syncStatus is SyncStatus.Waiting ||
            syncStatus is SyncStatus.Failed || syncStatus is SyncStatus.NeedsChoice || syncStatus is SyncStatus.Connecting

    fun syncNow() {
        val account = state.account
        if (!account.isSignedIn || account.uid.isBlank() || syncDeleting || wipeInProgress) return
        val active = sync
        if (active == null) {
            bindSyncIfSignedIn()
        } else {
            active.syncNow(account.uid)
        }
    }

    override fun onCleared() {
        sync?.stop()
        authStateDetach?.invoke()
        authStateDetach = null
        liveController?.stop()
        liveController = null
        voiceController?.release()
        voiceController = null
        super.onCleared()
    }

    private data class FridgeQuery(
        val items: List<String>,
        val meal: Meal,
        val date: LocalDate,
        val diet: DietProfile,
        val people: Int,
    )
    var fridgeTrays by mutableStateOf<List<TraySuggestion>>(emptyList()); private set
    var fridgeHiddenCount by mutableIntStateOf(0); private set
    var fridgeHiddenReasons by mutableStateOf<List<String>>(emptyList()); private set
    var fridgeLoading by mutableStateOf(false); private set

    init {
        viewModelScope.launch(Dispatchers.IO) {
            for (write in writes) {
                when (write) {
                    is LocalWrite.SavePlanner -> {
                        val (snapshot, outcome, version) = write
                        val result = runCatching {
                            storage.save(snapshot)
                            ReminderStore.synchronize(application, PlannerStorage.alarmJson(engine.alarms(snapshot, System.currentTimeMillis())))
                        }
                        if (outcome != null || result.isFailure) withContext(Dispatchers.Main) {
                            if (version != chatVersion) return@withContext
                            if (result.isFailure) {
                                message = "Chưa lưu được dữ liệu hoặc lịch nhắc. Bạn hãy mở lại ứng dụng để kiểm tra."
                                if (outcome != null) assistantError = message
                            } else if (outcome != null) {
                                assistantHistory = assistantHistory + AssistantChatMessage("assistant", outcome, source = AssistantSource.SYSTEM)
                            }
                        }
                    }
                    is LocalWrite.SaveChat -> {
                        if (write.version == chatVersion) runCatching { chatStore.save(write.messages) }
                    }
                    is LocalWrite.ClearChat -> {
                        if (write.version != chatVersion) continue
                        val result = runCatching { chatStore.clearAll() }
                        withContext(Dispatchers.Main) {
                            if (write.version != chatVersion) return@withContext
                            if (result.isSuccess) {
                                finishClearingAssistantHistory()
                            } else {
                                message = "Chưa thể xóa lịch sử trò chuyện lúc này."
                            }
                        }
                    }
                    is LocalWrite.MarkWelcomeSeen -> {
                        if (write.dataVersion == dataVersionCounter) {
                            val saved = runCatching { storage.markWelcomeSeen() }.getOrDefault(false)
                            if (!saved) withContext(Dispatchers.Main) {
                                if (write.dataVersion == localDataVersion) {
                                    message = "Chưa lưu được trạng thái chào mừng. Bạn hãy thử lại nếu màn hình chào mừng xuất hiện lại."
                                }
                            }
                        }
                    }
                    is LocalWrite.MarkWelcomeSeenAndOnboarding -> {
                        if (write.dataVersion == dataVersionCounter) {
                            val saved = runCatching { storage.markWelcomeSeenAndSaveOnboarding(write.snapshot) }.getOrDefault(false)
                            if (!saved) withContext(Dispatchers.Main) {
                                if (write.dataVersion == localDataVersion) {
                                    message = "Chưa lưu được trạng thái chào mừng. Bạn hãy thử lại nếu màn hình chào mừng xuất hiện lại."
                                }
                            }
                        }
                    }
                    is LocalWrite.SaveOnboarding -> {
                        if (write.dataVersion == dataVersionCounter) {
                            runCatching { storage.saveOnboarding(write.snapshot) }
                        }
                    }
                    is LocalWrite.SignOutStaleAuth -> {
                        runCatching {
                            GoogleAuthManager.signOutIfStale(application, write.expectedUid) {
                                write.requiredEpoch == authEpochCounter
                            }
                        }
                    }
                    is LocalWrite.SignOutUnauthenticated -> {
                        runCatching {
                            GoogleAuthManager.signOutIfUnauthenticated(application) {
                                write.requiredEpoch == authEpochCounter
                            }
                        }
                    }
                    is LocalWrite.SignOutClean -> {
                        val reminders = runCatching { ReminderStore.clearAll(application) }
                        val chat = runCatching { chatStore.clearAll() }
                        val planner = runCatching { storage.clearAll() }
                        val welcome = runCatching { storage.resetWelcome() }
                        withContext(Dispatchers.Main) {
                            if (write.dataVersion == localDataVersion) {
                                wipeInProgress = false
                                wipeInProgressFlag = false
                            }
                            if (reminders.isFailure || chat.isFailure || planner.isFailure || welcome.isFailure) {
                                message = "Đã đăng xuất, nhưng chưa dọn sạch được toàn bộ dữ liệu tạm trên máy."
                            }
                        }
                    }
                    is LocalWrite.Wipe -> {
                        val signOut = runCatching { GoogleAuthManager.signOut(application) }
                        val reminders = runCatching { ReminderStore.clearAll(application) }
                        val chat = runCatching { chatStore.clearAll() }
                        val planner = runCatching { storage.clearAll() }
                        val welcome = runCatching { storage.resetWelcome() }
                        withContext(Dispatchers.Main) {
                            if (write.dataVersion == localDataVersion) {
                                wipeInProgress = false
                                wipeInProgressFlag = false
                            }
                            message = if (signOut.isSuccess && reminders.isSuccess && chat.isSuccess && planner.isSuccess && welcome.isSuccess) {
                                "Đã xóa toàn bộ dữ liệu trên máy."
                            } else {
                                "Chưa xóa được hết dữ liệu trên máy. Bạn hãy thử lại."
                            }
                        }
                    }
                }
            }
        }
        if (storage.unreadableEncryptedState) {
            message = "Không thể giải mã dữ liệu đã lưu lúc này. Chế độ chỉ dùng trên máy đã được bật để bảo vệ dữ liệu cũ."
        } else {
            val welcomeSeen = storage.welcomeSeen()
            GoogleAuthManager.currentSignedInAccount(application)?.let { liveAccount ->
                val reconciled = AccountSessionLogic.reconcileLiveAccount(
                    state,
                    liveAccount,
                    welcomeSeen = welcomeSeen,
                    firebaseAvailable = true,
                )
                if (reconciled != state) state = reconciled
                if (!welcomeSeen && liveAccount.isSignedIn) {
                    pendingWelcomeAccount = liveAccount
                }
            }
            authStateDetach = GoogleAuthManager.observeAuthState(application) { liveAccount ->
                viewModelScope.launch(Dispatchers.Main.immediate) {
                    onFirebaseAuthStateChanged(liveAccount)
                }
            }
            writes.trySend(LocalWrite.SavePlanner(state, null, chatVersion))
        }
        bindSyncIfSignedIn()
        // Compute fridge tray suggestions off the Main thread; only recompute when relevant inputs change.
        viewModelScope.launch {
            snapshotFlow { FridgeQuery(fridgeItems, fridgeMeal, state.date, state.diet, state.profile.people) }
                .distinctUntilChanged()
                .collectLatest { query ->
                    if (query.items.isEmpty()) {
                        fridgeTrays = emptyList()
                        fridgeHiddenCount = 0
                        fridgeHiddenReasons = emptyList()
                        fridgeLoading = false
                    } else {
                        fridgeLoading = true
                        val started = System.nanoTime()
                        val mealKey = PlannerEngine.key(query.date, query.meal)
                        val result = withContext(Dispatchers.Default) {
                            engine.suggestTraysDetailed(query.items, query.meal, diet = query.diet, people = query.people, mealKey = mealKey)
                        }
                        if (BuildConfig.DEBUG) runCatching {
                            val elapsedMs = (System.nanoTime() - started) / 1_000_000.0
                            android.util.Log.d("BepNhaPerf", "fridge_suggest items=${query.items.size} meal=${query.meal.value} trays=${result.trays.size} elapsed_ms=${"%.2f".format(elapsedMs)}")
                        }
                        fridgeTrays = result.trays
                        fridgeHiddenCount = result.hiddenCount
                        fridgeHiddenReasons = result.hiddenReasons
                        fridgeLoading = false
                    }
                }
        }
    }

    /** "Xóa lịch sử trò chuyện": clears the chat on screen and on the device. Saved meal data is untouched. */
    fun clearAssistantHistory() {
        if (assistantBusy || assistantProposal != null) return
        writes.trySend(LocalWrite.ClearChat(chatVersion))
    }

    private fun finishClearingAssistantHistory() {
        chatVersion++
        if (assistantBusy || assistantProposal != null) invalidateTurn("")
        assistantStatus = null
        assistantStreamingText = ""
        assistantProposal = null
        revisingProposal = null
        offeredMeals = null
        failedTurn = null
        failedMessageId = null
        assistantError = null
        unansweredMessageIds.clear()
        lastMenuChanges = emptyList()
        greetedFor = null
        historyState = emptyList()
        sync?.onChatCleared()
        voiceController?.stopSpeaking()
        message = "Đã xóa lịch sử trò chuyện."
    }

    val menu by derivedStateOf { engine.menu(state) }
    val tasks by derivedStateOf { engine.timeline(state, serveAtMillis = cookServeOverrides[state.key]) }
    val days by derivedStateOf { (0L..6L).map(today::plusDays) }
    val shoppingMenu by derivedStateOf { engine.shoppingMenu(state) }
    val reminderEnabled get() = state.key in state.reminders

    private fun update(next: PlannerState, outcome: String? = null) {
        if (next != state) {
            if (cookServeOverrides.isNotEmpty()) {
                val staleKeys = cookServeOverrides.keys.filter { key -> next.plans[key] != state.plans[key] }
                if (staleKeys.isNotEmpty()) cookServeOverrides = cookServeOverrides - staleKeys.toSet()
            }
            if (assistantBusy || assistantProposal != null || revisingProposal != null || failedTurn != null) {
                val reason = if (cloudAiEnabled && !next.security.cloudAiEnabled) {
                    "Đã tắt trợ lý AI trực tuyến. Bạn có thể gửi lại câu hỏi để tra cứu trên máy."
                } else {
                    "Bữa ăn đã thay đổi. Hãy gửi lại câu hỏi cho bữa đang chọn."
                }
                invalidateTurn(reason)
            }
            assistantProposal = null
            revisingProposal = null
            offeredMeals = null
            lastMenuChanges = emptyList()
        }
        state = next
        writes.trySend(LocalWrite.SavePlanner(next, outcome, chatVersion))
        sync?.onLocalChange()
    }

    fun onAppBackgrounded() {
        appLockPolicy.onBackgrounded()
    }

    fun onAppForegrounded() {
        if (!appLockPolicy.shouldLockOnForeground(state.security.appLockEnabled) || appLocked) return
        appLocked = true
        appLockError = null
        stopCookLive()
        cancelFinishing()
        voiceController?.reset()
        stopSpeaking()
    }

    fun unlockApp() {
        appLockPolicy.onUnlocked()
        appLocked = false
        appLockError = null
    }

    fun reportAppLockError(message: String) {
        appLockError = message
    }

    fun saveSecuritySettings(security: SecuritySettings) {
        if (state.security == security) return
        if (cloudAiEnabled && !security.cloudAiEnabled) {
            stopCookLive()
            cancelFinishing()
            homePromptJob?.cancel()
            homePromptCacheKey = null
        }
        update(state.copy(security = security))
        if (!security.appLockEnabled) {
            appLocked = false
            appLockError = null
            appLockPolicy.reset()
        }
        message = "Đã cập nhật cài đặt bảo mật."
    }

    fun wipeAllLocalData() {
        syncNeedsChoice = false
        sync?.forget()
        exitCookAlong()
        invalidateTurn("")
        finishAssistant(restoreRecipe = false)
        voiceController?.setRate(VoiceSettings().rate)
        assistantQuestion = ""
        assistantError = null
        assistantRecipeId = null
        assistantOrigin = Screen.TODAY
        greetedFor = null
        lastMenuChanges = emptyList()
        unansweredMessageIds.clear()
        historyState = emptyList()
        spokenMessageId = null
        spokenProposal = null
        undo.clear()
        chatVersion++

        today = PlannerEngine.today()
        now = clockMillis()
        cookServeOverrides = emptyMap()
        state = engine.normalizeDate(PlannerState(date = today), today)
        fridgeItems = emptyList()
        fridgeDraft = ""
        fridgeMeal = state.meal
        fridgeTrays = emptyList()
        fridgeHiddenCount = 0
        fridgeHiddenReasons = emptyList()
        fridgeLoading = false
        homePromptCacheKey = null
        homePromptJob?.cancel()
        homeSearchPrompts = emptyList()
        exitTodayBrowse()
        setPlanWeek(false)
        nav = NavigationState()
        sheet = null
        returnToConflictReview = false
        effect = null
        appLocked = false
        appLockError = null
        appLockPolicy.reset()
        bumpAuthEpoch()
        activeSignInEpoch = null
        authBusy = false
        authSigningOut = false
        wipeInProgress = true
        wipeInProgressFlag = true
        authError = null
        passwordResetBusy = false
        passwordResetError = null
        passwordResetSentTo = null
        pendingWelcomeAccount = null
        showWelcome = true
        onboarding = OnboardingState()
        message = null
        localDataVersion++
        dataVersionCounter = localDataVersion
        writes.trySend(LocalWrite.Wipe(dataVersionCounter))
    }
    fun selectTab(next: Screen) {
        if (activeHomeSpotlight == SpotlightStep.BOTTOM_NAV) {
            updateOnboarding(onboarding.onSpotlightTargetTapped(SpotlightStep.BOTTOM_NAV))
        }
        if (assistantVisible) finishAssistant(restoreRecipe = false)
        sheet = null
        if (next == Screen.TODAY) exitTodayBrowse()
        if ((next == Screen.COOK || next == Screen.COOK_PLAN) && screen != next) syncCookToToday()
        nav = nav.selectTab(next)
    }

    private fun updateOnboarding(next: OnboardingState) {
        if (next == onboarding) return
        onboarding = next
        writes.trySend(LocalWrite.SaveOnboarding(next, dataVersionCounter))
    }

    fun finishOnboardingIntro(startSpotlight: Boolean) {
        if (startSpotlight) {
            if (assistantVisible) finishAssistant(restoreRecipe = false)
            if (cookAlong != null) exitCookAlong()
            sheet = null
            exitTodayBrowse()
            nav = nav.selectTab(Screen.TODAY)
        }
        updateOnboarding(onboarding.finishIntro(startSpotlight))
    }

    fun advanceSpotlight() {
        updateOnboarding(onboarding.nextSpotlight())
    }

    fun previousSpotlight() {
        updateOnboarding(onboarding.previousSpotlight())
    }

    fun skipSpotlight() {
        updateOnboarding(onboarding.skipSpotlight())
    }

    fun onSpotlightTargetActivated(step: SpotlightStep) {
        updateOnboarding(onboarding.onSpotlightTargetTapped(step))
    }

    fun dismissFeatureHint(hint: FeatureHint) {
        updateOnboarding(onboarding.dismissHint(hint))
    }

    /** Stage 4: jumps back to Home, restarts the 3-step spotlight, and re-enables all Stage 3 hints. */
    fun replayTutorialFromProfile() {
        if (assistantVisible) finishAssistant(restoreRecipe = false)
        if (cookAlong != null) exitCookAlong()
        sheet = null
        exitTodayBrowse()
        nav = nav.selectTab(Screen.TODAY)
        updateOnboarding(onboarding.replayTutorial())
    }
    private fun rollOverDayIfNeeded(current: PlannerState): PlannerState {
        val currentDay = PlannerEngine.today()
        if (currentDay == today) return current
        val previousToday = today
        today = currentDay
        val normalized = engine.normalizeDate(current, today)
        return if (normalized.date == previousToday) normalized.copy(date = today) else normalized
    }
    private fun syncCookToToday() {
        now = clockMillis()
        var nextState = rollOverDayIfNeeded(state)
        val targetMeal = PlannerEngine.currentMeal(clockTime(), nextState.profile)
        if (nextState.date != today || nextState.meal != targetMeal) {
            nextState = nextState.copy(date = today, meal = targetMeal)
        }
        if (nextState != state) update(nextState)
    }
    fun selectCookMeal(meal: Meal) {
        now = clockMillis()
        var nextState = rollOverDayIfNeeded(state)
        if (nextState.meal != meal) {
            nextState = nextState.copy(meal = meal)
        }
        if (nextState != state) update(nextState)
    }
    fun resetCookToToday() {
        syncCookToToday()
    }
    fun startCookingNow() {
        val currentMenu = menu
        if (currentMenu.isEmpty()) return
        val clock = clockMillis()
        now = clock
        val serveMillis = clock + engine.minutes(currentMenu) * 60_000L
        cookServeOverrides = cookServeOverrides + (state.key to serveMillis)
        message = "Đã tính lại lịch nấu từ ${PlannerEngine.time(clock)}, dự kiến dọn cơm lúc ${PlannerEngine.time(serveMillis)}."
    }
    fun clearCookTimeOverride() {
        if (state.key !in cookServeOverrides) return
        cookServeOverrides = cookServeOverrides - state.key
        message = "Đã quay về giờ ăn mặc định (${state.profile.time(state.meal)})."
    }
    fun navigate(next: Screen) {
        if (assistantVisible) finishAssistant(restoreRecipe = false)
        sheet = null
        if (next == Screen.TODAY) exitTodayBrowse()
        if ((next == Screen.COOK || next == Screen.COOK_PLAN) && screen != next) syncCookToToday()
        nav = nav.navigate(next)
    }
    fun updateTodayQuery(value: String) {
        todayQuery = value
        if (value.isNotBlank()) startTodaySearch()
    }
    fun startTodaySearch() {
        todaySearchingState = true
        savedState["today-searching"] = true
    }
    fun selectTodayCategory(kind: String?) {
        if (kind == null) {
            browseAllRecipes()
        } else {
            todayCategoryState = kind
            savedState["today-category"] = kind
        }
    }
    fun toggleTodayFavoritesFilter() {
        val next = !todayFavoritesOnlyState
        todayFavoritesOnlyState = next
        savedState["today-fav-only"] = next
        if (next) startTodaySearch()
    }
    fun browseAllRecipes() {
        todayShowAllState = true
        savedState["today-show-all"] = true
        todayCategoryState = null
        savedState["today-category"] = null
        todayFavoritesOnlyState = false
        savedState["today-fav-only"] = false
    }
    fun exitTodayBrowse() {
        todayQuery = ""
        todayCategoryState = null
        savedState["today-category"] = null
        todayShowAllState = false
        savedState["today-show-all"] = false
        todaySearchingState = false
        savedState["today-searching"] = false
        todayFavoritesOnlyState = false
        savedState["today-fav-only"] = false
    }
    fun setSimpleMode(enabled: Boolean) {
        if (state.simpleMode == enabled) return
        if (enabled) {
            homePromptJob?.cancel()
            homePromptCacheKey = null
        }
        update(state.copy(simpleMode = enabled))
    }
    /** Ensures Home Search Bar typewriter prompts are populated locally right away and optionally refreshed once per period via Gemini. */
    fun ensureHomeSearchPrompts() {
        val currentTime = clockTime()
        val period = HomePromptProvider.periodOf(currentTime)
        val nextMeal = currentTimeMeal
        val nextMenu = engine.menu(state, today, nextMeal)
        val key = HomePromptProvider.CacheKey(
            date = today,
            period = period,
            nextMeal = nextMeal,
            name = state.profile.name,
            people = state.profile.people,
            hasNextPlan = nextMenu.isNotEmpty(),
            nextDishId = nextMenu.firstOrNull()?.id,
            dietSummary = state.diet.describe(),
            cloudAiEnabled = cloudAiEnabled,
            simpleMode = state.simpleMode,
        )
        if (key == homePromptCacheKey && homeSearchPrompts.isNotEmpty()) return
        homePromptCacheKey = key
        homePromptJob?.cancel()
        homeSearchPrompts = HomePromptProvider.localPrompts(
            now = currentTime,
            name = state.profile.name,
            people = state.profile.people,
            nextMeal = nextMeal,
            hasNextPlan = nextMenu.isNotEmpty(),
            nextDishName = nextMenu.firstOrNull()?.name,
        )
        val provider = firebaseAssistantProvider
        if (provider != null && cloudAiEnabled && !state.simpleMode) {
            homePromptJob?.cancel()
            homePromptJob = viewModelScope.launch {
                val prompt = HomePromptProvider.buildGeminiPrompt(
                    now = currentTime,
                    name = state.profile.name,
                    people = state.profile.people,
                    nextMeal = nextMeal,
                    hasNextPlan = nextMenu.isNotEmpty(),
                    dietSummary = state.diet.describe(),
                )
                val generated = runCatching { withContext(Dispatchers.IO) { provider.generateHomeHints(prompt) } }
                    .getOrElse { if (it is CancellationException) throw it; emptyList() }
                if (generated.size >= 3 && homePromptCacheKey == key) {
                    homeSearchPrompts = generated
                }
            }
        }
    }
    fun setPlanWeek(week: Boolean) {
        planWeekMode = week
        savedState["plan-week-mode"] = week
    }
    fun openWeekPlan() {
        setPlanWeek(true)
        navigate(Screen.PLAN)
    }
    fun selectDate(date: LocalDate) { if (date in days) update(state.copy(date = date)) }
    fun selectMeal(meal: Meal) { update(state.copy(meal = meal)) }
    fun openRecipe(id: String) { if (id in engine.recipes) { returnToConflictReview = false; presentSheet(PlannerSheet.RecipeDetail(id)) } }
    fun openSwap(index: Int) { returnToConflictReview = false; presentSheet(PlannerSheet.Swap(index)) }
    fun openAddDish(date: LocalDate = state.date, meal: Meal = state.meal) {
        if (date !in days) return
        returnToConflictReview = false
        update(state.copy(date = date, meal = meal))
        presentSheet(PlannerSheet.AddDish(date, meal))
    }
    fun openPickMealForRecipe(recipeId: String) {
        if (recipeId !in engine.recipes) return
        returnToConflictReview = false
        presentSheet(PlannerSheet.PickMealForRecipe(recipeId))
    }
    fun addDishToMeal(date: LocalDate, meal: Meal, recipeId: String, allowConflictOverride: Boolean = false) {
        if (date !in days) return
        val recipe = engine.recipes[recipeId] ?: return
        if (meal.tray != (recipe.kind in RecipeKind.trayKinds)) return
        val assessment = assessRecipe(recipe, date, meal)
        if (assessment.blocked && !allowConflictOverride) {
            message = "Không thể thêm ngay: ${assessment.hardConflicts.first().message}."
            return
        }
        val next = engine.addOrReplaceDish(state, date, meal, recipeId).copy(date = date, meal = meal)
        update(next)
        sheet = null
        message = "Đã thêm ${recipe.name} vào ${meal.title.lowercase(PlannerEngine.locale)} ${PlannerEngine.dayLabel(date, today)}."
    }
    fun removeDishFromMeal(date: LocalDate, meal: Meal, recipeId: String) {
        if (date !in days) return
        val recipe = engine.recipes[recipeId] ?: return
        update(engine.removeDish(state, date, meal, recipeId))
        message = "Đã bỏ ${recipe.name} khỏi ${meal.title.lowercase(PlannerEngine.locale)}."
    }
    fun clearMeal(date: LocalDate, meal: Meal) {
        if (date !in days) return
        update(engine.clearMeal(state, date, meal))
        message = "Đã xóa thực đơn ${meal.title.lowercase(PlannerEngine.locale)} ${PlannerEngine.dayLabel(date, today)}."
    }
    fun openReminders() { navigate(Screen.REMINDERS) }
    private fun presentSheet(content: PlannerSheet) {
        if (sheet == null) sheetSessionId++
        sheetVersion++
        sheet = content
    }
    /** Opens "Hỏi bếp" focused on an optional target meal and immediately sends [prompt] (or keeps it in draft if busy). */
    fun openAssistantForPrompt(prompt: String, targetDate: LocalDate? = null, targetMeal: Meal? = null) {
        if (targetDate != null && targetMeal != null) {
            if (targetDate !in days) return
            if (state.date != targetDate || state.meal != targetMeal) {
                update(state.copy(date = targetDate, meal = targetMeal))
            }
        }
        openAssistant()
        if (prompt.isNotBlank()) {
            if (!assistantBusy && assistantProposal == null) askAssistant(prompt)
            else assistantQuestion = prompt
        }
    }
    /** Opens the Shopping tab focused specifically on [date] and [meal], resetting ticks whose required quantity increased. */
    fun openShoppingForMeal(date: LocalDate, meal: Meal) {
        if (date in days) {
            if (state.date != date || state.meal != meal) update(state.copy(date = date, meal = meal))
            selectShoppingMeals(setOf(meal))
        }
        selectTab(Screen.SHOPPING)
    }
    fun openAssistant() {
        if (cookAlong != null) stopCookLive()
        if (assistantVisible) {
            (sheet as? PlannerSheet.RecipeDetail)?.let { recipe ->
                if (assistantRecipeId != recipe.id) {
                    if (assistantBusy || assistantProposal != null || revisingProposal != null || failedTurn != null) {
                        invalidateTurn("Món đang hỏi đã thay đổi. Hãy gửi lại câu hỏi.")
                    }
                    assistantProposal = null
                    revisingProposal = null
                    offeredMeals = null
                }
                assistantRecipeId = recipe.id
                returnRecipeId = recipe.id
                returnToConflictReview = false
                sheet = null
            }
            return
        }
        returnRecipeId = (sheet as? PlannerSheet.RecipeDetail)?.id
        assistantRecipeId = returnRecipeId
        assistantOrigin = screen
        returnToConflictReview = false
        sheet = null
        assistantVisible = true
        if (firebaseAssistantProvider != null && cloudAiEnabled) {
            viewModelScope.launch(Dispatchers.IO) { firebaseAssistantProvider.warmUp() }
        }
        voiceNotice = null
        // Earlier replies were heard (or skipped) already; only read what arrives from now on.
        spokenMessageId = assistantHistory.lastOrNull()?.id
        spokenProposal = assistantProposal
        greet()
        if (state.voice.readAloud) voice.setRate(state.voice.rate)
    }

    private var greetedFor: String? = null
    /** A local summary of the next meal, once per meal, while no turn is open. Read aloud like any reply. */
    private fun greet() {
        if (assistantBusy || assistantProposal != null) return
        val next = AssistantGreeting.upcoming(state, today, System.currentTimeMillis())
        val key = next?.let { PlannerEngine.key(it.date, it.meal) } ?: "none"
        if (greetedFor == key) return
        greetedFor = key
        assistantHistory = assistantHistory + AssistantChatMessage("assistant",
            AssistantGreeting.text(engine, state, today, System.currentTimeMillis()),
            next?.let { engine.menu(state, it.date, it.meal).map { recipe -> recipe.id } }.orEmpty(),
            id = "greeting-${java.util.UUID.randomUUID()}", source = AssistantSource.SYSTEM)
    }

    // ---- "Nấu cùng tôi": one step per screen, read aloud, voice commands ----
    var cookAlong by mutableStateOf<CookAlong?>(null); private set

    fun startCookAlong(date: LocalDate = state.date, meal: Meal = state.meal) {
        if (date !in days) return
        if (assistantVisible) finishAssistant(restoreRecipe = false)
        returnToConflictReview = false
        sheet = null
        if (state.date != date || state.meal != meal) update(state.copy(date = date, meal = meal))
        val steps = CookAlongPlan.steps(engine, state, date, meal)
        if (steps.isEmpty()) return
        // Resume at the first step of the first task not done yet.
        val done = state.done[PlannerEngine.key(date, meal)].orEmpty()
        val start = steps.indexOfFirst { it.taskKey !in done }.takeIf { it >= 0 } ?: 0
        cookAlong = CookAlong(date, meal, steps, start)
        voiceNotice = null
        liveUnavailable = false
        cancelFinishing()
        readStep()
    }

    fun startCookAlongRecipe(recipeId: String) {
        val recipe = engine.recipes[recipeId] ?: return
        if (assistantVisible) finishAssistant(restoreRecipe = false)
        returnToConflictReview = false
        sheet = null
        val taskKey = engine.timeline(state, state.date, state.meal)
            .firstOrNull { it.recipeId == recipeId }?.key ?: "recipe:$recipeId"
        val steps = CookAlongPlan.stepsForRecipe(recipe, taskKey)
        if (steps.isEmpty()) return
        cookAlong = CookAlong(state.date, state.meal, steps, index = 0, recipeId = recipeId)
        voiceNotice = null
        liveUnavailable = false
        cancelFinishing()
        readStep()
    }

    fun cookNext() = advance(announce = true)
    fun cookBack() = goBack(announce = true)
    private fun cookTtsUnsupportedNotice(): String =
        if (cookUsesLive) "$CookTtsUnsupportedBase, hoặc bấm “Bấm để trò chuyện”." else "$CookTtsUnsupportedBase."

    fun readStep() {
        val session = cookAlong ?: return
        val spoken = AssistantVoice.spoken(CookAlongPlan.spoken(session))
        if (liveCookOpen) {
            liveCook.say(CookLivePrompt.readStep(spoken))
            return
        }
        if (voice.speech.value == SpeechState.Unsupported) {
            voiceNotice = cookTtsUnsupportedNotice()
            return
        }
        val audioManager = getApplication<Application>().getSystemService(AudioManager::class.java)
        if (audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) {
            voiceNotice = CookMediaMuted
        } else if (voiceNotice == CookMediaMuted || voiceNotice?.startsWith(CookTtsUnsupportedBase) == true) {
            voiceNotice = null
        }
        voice.speak(spoken)
    }
    fun cookTimer(minutes: Int) { setCookTimer(minutes, announce = true) }
    fun exitCookAlong() {
        cookAlong = null
        cancelFinishing()
        liveController?.stop()
        voiceController?.reset()
        voiceController?.stopSpeaking()
        voiceNotice = null
    }
    /** The microphone button: opens or closes a Gemini Live conversation, or listens for one short command. */
    fun startCookListening() {
        if (cookAlong == null) return
        voiceNotice = null
        if (!cookUsesLive) { voice.start(); return }
        if (liveCookOpen) { stopCookLive(); return }
        voiceController?.reset()
        voiceController?.stopSpeaking()
        liveCook.start(::liveSetup, CookLivePrompt.greeting())
    }
    fun stopCookLive() { liveController?.stop() }

    private fun advance(announce: Boolean) {
        val session = cookAlong ?: return
        if (session.finishesTask) markTaskDone(session)
        if (session.isLast) {
            exitCookAlong()
            message = session.completionMessage
            voice.speak(session.completionMessage)
            return
        }
        cookAlong = session.copy(index = session.index + 1)
        if (announce) readStep()
    }
    private fun goBack(announce: Boolean) {
        val session = cookAlong ?: return
        // Going back undoes a voice "finished": the cook-along stays open and Gemini keeps working.
        cancelFinishing()
        if (session.index > 0) cookAlong = session.copy(index = session.index - 1)
        if (announce) readStep()
    }
    /** Starts a timer for the current step; returns whether it started and what to tell the user. */
    private fun setCookTimer(minutes: Int, announce: Boolean): Pair<Boolean, String>? {
        val session = cookAlong ?: return null
        if (minutes !in 1..180) return null
        val before = state.timers
        startTimer(minutes, "${session.step.title}: bước ${session.index + 1}")
        val said = message.orEmpty()
        if (announce && said.isNotEmpty()) { if (liveCookOpen) liveCook.say(CookLivePrompt.announce(said)) else voice.speak(said) }
        return (state.timers != before) to said
    }

    private fun onCookVoice(heard: VoiceState) {
        when (heard) {
            is VoiceState.Result -> {
                voice.reset()
                when (val command = VoiceCommand.parse(heard.text)) {
                    CookCommand.Next -> cookNext()
                    CookCommand.Back, CookCommand.Undo -> cookBack()
                    CookCommand.Repeat -> readStep()
                    is CookCommand.Timer -> cookTimer(command.minutes)
                    CookCommand.Unknown -> {
                        voiceNotice = "Nói “tiếp”, “đọc lại”, “quay lại” hoặc “hẹn giờ 10 phút” nhé."
                        voice.speak(voiceNotice.orEmpty())
                    }
                }
            }
            is VoiceState.Error -> {
                voice.reset()
                voiceNotice = AssistantVoice.cookError(heard.kind, state.voice.addressAs)
                voice.speak(voiceNotice.orEmpty())
            }
            else -> Unit
        }
    }

    // ---- Gemini Live inside "Nấu cùng tôi" (the chat assistant keeps its own model) ----
    internal var liveCookFactory: (Application) -> LiveCookEngine = { FirebaseLiveCookEngine(it) }
    private var liveController: LiveCookController? = null
    private val liveCook: LiveCookController
        get() = liveController ?: LiveCookController(liveCookFactory(getApplication()), viewModelScope).also { created ->
            liveController = created
            created.onCall = ::onLiveCall
            viewModelScope.launch { created.state.collect(::onLiveState) }
        }
    var liveCookState by mutableStateOf<LiveCookState>(LiveCookState.Off); private set
    val liveCookOpen get() = liveCookState.let { it is LiveCookState.Connecting || it is LiveCookState.Active }
    /** Set after a lasting Live failure (quota, configuration); the rest of this cook-along uses on-device commands. */
    private var liveUnavailable by mutableStateOf(false)
    /** Same rule as the chat assistant; tests may turn it on to drive a fake engine. */
    internal var cookLiveAllowed by mutableStateOf(assistantConfigured)
    /** Whether the microphone talks to Gemini Live rather than parsing short commands on the device. */
    val cookUsesLive get() = cloudAiEnabled && cookLiveAllowed && !liveUnavailable
    /** The cook-along Gemini just finished by voice; the screen closes once Gemini has said goodbye. */
    private var finishing: CookAlong? = null
    private var finishJob: Job? = null

    private fun cancelFinishing() {
        finishJob?.cancel()
        finishJob = null
        finishing = null
    }

    private fun liveSetup(): LiveCookSetup? = cookAlong?.let { session ->
        LiveCookSetup(CookLivePrompt.instruction(engine, state, session), state.voice.liveVoice)
    }

    private fun onLiveState(live: LiveCookState) {
        liveCookState = live
        if (live !is LiveCookState.Failed || cookAlong == null) return
        if (BuildConfig.DEBUG) android.util.Log.w("BepNhaLive", "Live failed: ${live.kind}")
        // A dropped connection may be retried with the next tap; quota or configuration problems will not clear up.
        val retry = CookLivePrompt.retryable(live.kind)
        if (!retry) liveUnavailable = true
        // Say why, and let the user decide: no automatic listening (it would beep and fail again offline).
        voiceNotice = CookLivePrompt.failure(live.kind, retry, state.voice.addressAs)
        voice.speak(voiceNotice.orEmpty())
    }

    /** Runs Gemini's function calls on the main thread; the result is what Gemini reads next. */
    private fun onLiveCall(call: LiveCall): JSONObject {
        val session = cookAlong ?: return JSONObject().put("ok", false).put("error", "Đã thoát chế độ nấu.")
        if (finishing != null) {
            return JSONObject().put("ok", false).put("error", if (session.recipeId == null) "Bữa này đã nấu xong." else session.completionMessage)
        }
        fun step() = AssistantVoice.spoken(CookAlongPlan.spoken(cookAlong ?: session))
        return when (val command = CookLiveTools.parse(call)) {
            CookLiveTools.Command.Next -> if (session.isLast) {
                finishing = session
                markTaskDone(session)
                // Let Gemini say goodbye before the cook screen closes; going back cancels this.
                finishJob = viewModelScope.launch {
                    delay(FINISH_DELAY_MS)
                    if (cookAlong == session && finishing == session) {
                        exitCookAlong()
                        message = session.completionMessage
                    }
                }
                JSONObject().put("ok", true).put("done", true).put("say", session.completionMessage)
            } else {
                advance(announce = false)
                JSONObject().put("ok", true).put("step", step())
            }
            CookLiveTools.Command.Back -> if (session.index == 0) {
                JSONObject().put("ok", false).put("say", "Đây là bước đầu tiên rồi.")
            } else {
                goBack(announce = false)
                JSONObject().put("ok", true).put("step", step())
            }
            CookLiveTools.Command.Repeat -> JSONObject().put("ok", true).put("step", step())
            is CookLiveTools.Command.Timer -> {
                val (started, said) = setCookTimer(command.minutes, announce = false) ?: (false to "Chỉ hẹn được từ 1 đến 180 phút.")
                JSONObject().put("ok", started).put("say", said)
            }
            CookLiveTools.Command.CancelTimer -> {
                val timer = state.timers.filter { it.date == session.date && it.meal == session.meal }.maxByOrNull { it.id }
                if (timer == null) JSONObject().put("ok", false).put("say", "Chưa có đồng hồ hẹn giờ nào đang chạy.")
                else { cancelTimer(timer.id); JSONObject().put("ok", true).put("say", message.orEmpty()) }
            }
            is CookLiveTools.Command.Invalid -> JSONObject().put("ok", false).put("error", command.reason)
        }
    }

    private companion object {
        /** Long enough for Gemini to say its closing sentence. */
        const val FINISH_DELAY_MS = 6_000L
    }

    private fun markTaskDone(session: CookAlong) {
        val key = PlannerEngine.key(session.date, session.meal)
        val task = session.step.taskKey
        val done = state.done[key].orEmpty()
        if (task !in done && engine.timeline(state, session.date, session.meal).any {
                it.key == task && (session.recipeId == null || it.recipeId == session.recipeId)
            }) {
            update(state.copy(done = state.done + (key to done + task)))
        }
    }
    fun closeAssistant() = finishAssistant(restoreRecipe = true)
    private fun finishAssistant(restoreRecipe: Boolean) {
        if (assistantBusy || (revisingProposal != null && failedTurn != null)) {
            invalidateTurn("Yêu cầu trước đã dừng. Bạn có thể gửi lại câu hỏi.")
        }
        assistantProposal = null
        revisingProposal = null
        offeredMeals = null
        assistantVisible = false
        voiceController?.reset()
        voiceController?.stopSpeaking()
        if (restoreRecipe) returnRecipeId?.let(::openRecipe)
        returnRecipeId = null
    }
    private fun invalidateTurn(reason: String) {
        val prompt = activeTurn?.prompt ?: failedTurn?.prompt ?: assistantProposal?.let { assistantHistory.lastOrNull { it.role == "user" }?.text }
        if (assistantQuestion.isBlank() && prompt != null) assistantQuestion = prompt
        generation++
        activeJob?.cancel()
        activeJob = null
        activeTurn = null
        failedTurn = null
        failedMessageId = null
        assistantBusy = false
        assistantStatus = null
        assistantStreamingText = ""
        assistantError = reason
    }
    fun cancelAssistantProposal() {
        if (assistantProposal == null && revisingProposal == null) return
        if (assistantBusy || failedTurn != null) invalidateTurn("Đã hủy đề xuất.")
        assistantProposal = null
        revisingProposal = null
        assistantError = null
        assistantHistory = assistantHistory + AssistantChatMessage("assistant", "Đã hủy đề xuất. Dữ liệu được giữ nguyên.", source = AssistantSource.SYSTEM)
    }

    fun editAssistantProposal() {
        val proposal = assistantProposal?.takeIf { it.canReviseMenu } ?: return
        revisingProposal = proposal
        assistantProposal = null
    }

    fun chooseAssistantMeal(id: Int) = chooseAssistantMeal(id, "Chọn mâm $id")

    private fun chooseAssistantMeal(id: Int, prompt: String) {
        if (!assistantVisible || assistantBusy || assistantProposal != null) return
        val suggestion = offeredMeals?.takeIf { it.base == state }?.options?.firstOrNull { it.id == id }
        val reply = if (suggestion == null) {
            "Bạn hãy yêu cầu gợi ý mâm cho bữa muốn nấu trước khi chọn."
        } else {
            val proposal = commands.proposal(state, commands.actionsFor(state, suggestion, today), today, now)
            offeredMeals = null
            revisingProposal = null
            assistantProposal = proposal.takeIf { it.actions.isNotEmpty() }
            if (assistantProposal == null) "Mâm này đang có trong thực đơn." else "Bạn xem lại các món sẽ đổi trong mâm $id."
        }
        assistantHistory = assistantHistory + AssistantChatMessage("user", prompt) +
            AssistantChatMessage("assistant", reply, source = AssistantSource.SYSTEM)
        assistantQuestion = ""
        failedTurn = null
        failedMessageId = null
        assistantError = null
    }

    fun submitAssistant() {
        askAssistant()
    }
    fun askAssistant(question: String = assistantQuestion) {
        if (question.isBlank() || assistantBusy || assistantProposal != null || !assistantVisible) return
        val prompt = question.trim().take(1000)
        if (undoPhrase.matches(PlannerEngine.normalize(prompt).trimEnd('.', '?', '!'))) {
            assistantHistory = assistantHistory + AssistantChatMessage("user", prompt)
            assistantQuestion = ""
            undoAssistant()
            return
        }
        val choice = mealChoice.matchEntire(PlannerEngine.normalize(prompt).trimEnd('.', '?', '!'))
        if (choice != null) {
            val option = choice.groupValues[1]
            chooseAssistantMeal(if (option in setOf("1", "mot", "thu nhat")) 1 else 2, prompt)
            return
        }
        // A failed message is not supplied as an already answered history turn.
        // Local greetings are not part of the conversation the model needs.
        val recent = System.currentTimeMillis() - ChatStore.MODEL_WINDOW_MS
        val history = assistantHistory.filterNot { it.id in unansweredMessageIds || it.id.startsWith("greeting-") || it.at < recent }
        val user = AssistantChatMessage("user", prompt)
        unansweredMessageIds += user.id
        assistantHistory = assistantHistory + user
        assistantQuestion = ""
        val comparing = MealPlanning.isComparison(prompt)
        val turn = Turn(prompt, history, state, today, assistantOrigin, assistantRecipeId,
            revisingProposal?.actions.orEmpty(), lastMenuChanges,
            offeredMeals?.takeIf { it.base == state }, comparing, user.id)
        if (!comparing) offeredMeals = null
        startTurn(turn)
    }

    private fun turnContext(turn: Turn): org.json.JSONObject {
        val context = AssistantGateway.snapshot(engine, turn.base, turn.today, turn.origin, turn.recipeId,
            pendingMenuChanges = turn.pendingChanges, lastMenuChanges = turn.lastChanges)
        val suggestions = turn.suggestions
        suggestions?.options?.firstOrNull()?.let {
            context.put("suggested_meal", org.json.JSONObject().put("date", it.date.toString()).put("meal", it.meal.value))
        }
        suggestions?.constraints?.let {
            context.put("suggestion_constraints", org.json.JSONObject()
                .put("pantry", org.json.JSONArray(it.pantry.toList())).put("excluded", org.json.JSONArray(it.excluded.toList())).put("only", it.only))
        }
        if (turn.comparing) {
            suggestions?.let { batch ->
                context.put("suggestion_turn_id", batch.requestId)
                context.put("active_suggestions", org.json.JSONArray(batch.options.map { option ->
                    org.json.JSONObject().put("id", option.id).put("date", option.date.toString()).put("meal", option.meal.value)
                        .put("recipe_ids", org.json.JSONArray(option.recipeIds))
                }))
            }
        }
        return context
    }
    fun retryAssistant() {
        val turn = failedTurn ?: return
        if (assistantBusy || assistantProposal != null || !assistantVisible) return
        if (turn.base != state) {
            invalidateTurn("Bữa ăn đã thay đổi. Hãy gửi lại câu hỏi cho bữa đang chọn.")
            return
        }
        startTurn(turn)
    }
    private fun startTurn(turn: Turn) {
        val token = ++generation
        activeTurn = turn
        failedTurn = null
        failedMessageId = null
        assistantBusy = true
        assistantStatus = "Bếp Nhà đang suy nghĩ…"
        assistantStreamingText = ""
        assistantError = null
        activeJob = viewModelScope.launch {
            try {
                val transport = assistantTransport
                val reply = withContext(Dispatchers.IO) {
                    val context = turnContext(turn)
                    if (transport == null) {
                        assistantService.ask(
                            turn.prompt, turn.history, context, turn.base,
                            rateLimiter = aiRateLimiter,
                            onProgress = { progress ->
                                viewModelScope.launch(Dispatchers.Main) {
                                    if (token != generation || !assistantVisible || !assistantBusy) return@launch
                                    when (progress) {
                                        is AssistantProgress.Status -> {
                                            assistantStatus = progress.text
                                            assistantStreamingText = ""
                                        }
                                        is AssistantProgress.StreamingText -> assistantStreamingText = progress.text
                                    }
                                }
                            },
                        )
                    } else transport(turn.prompt, turn.history, context)
                }
                if (token != generation || !assistantVisible) return@launch
                require(state == turn.base) { "Bữa ăn đã thay đổi. Hãy gửi lại câu hỏi cho bữa đang chọn." }
                val actions = revisingProposal?.let { commands.reviseMenu(it, reply.actions) } ?: reply.actions
                // Validation messages are written for the model; the user only needs to know the reply was unusable.
                val proposal = try { commands.proposal(state, actions, today, System.currentTimeMillis()) }
                    catch (_: IllegalArgumentException) { throw IllegalStateException(INVALID_REPLY) }
                val responseId = java.util.UUID.randomUUID().toString()
                if (reply.suggestions.isNotEmpty()) {
                    val first = reply.suggestions.first()
                    require(reply.actions.isEmpty() && reply.suggestions.size <= 2)
                    reply.suggestions.forEachIndexed { index, suggestion ->
                        require(suggestion.id == index + 1 && suggestion.date == first.date && suggestion.meal == first.meal)
                        commands.actionsFor(state, suggestion, today)
                    }
                    offeredMeals = MealSuggestions(state, reply.suggestions, responseId, turn.messageId, reply.suggestionConstraints)
                    revisingProposal = null
                }
                val replyText = if (actions.isNotEmpty() && proposal.actions.isEmpty()) {
                    revisingProposal = null
                    "Các món đã khớp với thực đơn đang dùng."
                } else reply.text
                // Screen changes the user did not ask for become buttons, so the reply stays on screen.
                val (offered, kept) = proposal.actions.zip(proposal.descriptions).partition { (action, _) ->
                    AssistantLinks.leavesChat(action) &&
                        !AssistantLinks.requested(turn.prompt, action, engine.recipes[action.recipeId]?.name)
                }
                val runnable = proposal.copy(actions = kept.map { it.first }, descriptions = kept.map { it.second })
                unansweredMessageIds -= turn.messageId
                assistantHistory = assistantHistory + AssistantChatMessage("assistant", replyText.take(8000),
                    (reply.recipeIds + proposal.actions.filter { it.type == AssistantActionType.open_recipe }.mapNotNull { it.recipeId }).distinct(),
                    id = responseId, source = reply.source, notice = reply.notice,
                    links = offered.map { it.first }.filter { AssistantLinks.label(it) != null }.distinct())
                if (runnable.needsConfirmation) {
                    offeredMeals = null
                    revisingProposal = null
                    assistantProposal = runnable
                } else {
                    // READ and LOW actions run now (LOW can be undone). The response is complete
                    // before navigation/actions can invalidate the turn.
                    activeTurn = null
                    assistantBusy = false
                    if (runnable.actions.any { it.mutates }) revisingProposal = null
                    executeAssistantActions(runnable, confirmed = false)
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                if (token == generation) {
                    failedTurn = turn
                    failedMessageId = turn.messageId
                    assistantError = exception.message?.takeUnless {
                        it in setOf("Failed requirement.", "Required value was null.", "Check failed.")
                    } ?: INVALID_REPLY
                }
            } finally {
                if (token == generation) {
                    assistantBusy = false
                    assistantStatus = null
                    assistantStreamingText = ""
                    activeTurn = null
                    activeJob = null
                }
            }
        }
    }
    fun lookupOffline() = lookupOnDevice(assistantQuestion)
    fun lookupFailedOffline() {
        val turn = failedTurn ?: return
        if (assistantBusy || assistantProposal != null) return
        val answer = localAnswer(turn.prompt)
        unansweredMessageIds -= turn.messageId
        assistantHistory = assistantHistory + AssistantChatMessage("assistant", answer.text, answer.recipes, source = AssistantSource.LOCAL)
        failedTurn = null
        failedMessageId = null
        assistantError = null
    }
    private fun lookupOnDevice(question: String) {
        if (question.isBlank() || assistantBusy || assistantProposal != null) return
        val prompt = question.trim().take(1000)
        val answer = localAnswer(prompt)
        assistantHistory = assistantHistory + AssistantChatMessage("user", prompt) +
            AssistantChatMessage("assistant", answer.text, answer.recipes, source = AssistantSource.LOCAL)
        assistantQuestion = ""
        failedTurn = null
        failedMessageId = null
        assistantError = null
    }
    private fun localAnswer(prompt: String): AssistantAnswer {
        val recipe = assistantRecipeId?.let(engine.recipes::get)
        val query = PlannerEngine.normalize(prompt)
        if (recipe != null && query.contains("mon nay")) {
            val text = if (query.contains("nguyen lieu")) {
                recipe.ingredients.joinToString("\n") {
                    "${it.name}: ${PlannerEngine.quantity(it.amount * state.profile.people / 4.0)} ${it.unit}"
                }
            } else {
                recipe.steps.mapIndexed { index, step -> "${index + 1}. $step" }.joinToString("\n\n")
            }
            return AssistantAnswer("${recipe.name}\n\n$text", listOf(recipe.id))
        }
        return engine.answer(prompt, state)
    }
    fun confirmAssistantProposal() {
        val proposal = assistantProposal ?: return
        assistantProposal = null
        try {
            require(state == proposal.base) { "Dữ liệu đã thay đổi. Hãy gửi lại câu hỏi để xem đề xuất mới." }
            executeAssistantActions(proposal, confirmed = true)
            if (proposal.canReviseMenu) lastMenuChanges = proposal.actions
        } catch (exception: Exception) {
            if (assistantQuestion.isBlank()) assistantQuestion = assistantHistory.lastOrNull { it.role == "user" }?.text.orEmpty()
            assistantError = exception.message ?: "Không thể thực hiện thao tác."
        }
    }

    /** Remove one meal's dish swaps from the open proposal (the user keeps that meal as it is). */
    fun dropProposalMeal(date: LocalDate, meal: Meal) {
        val proposal = assistantProposal ?: return
        val remaining = proposal.actions.filterNot { it.type == AssistantActionType.swap_recipe && it.date == date && it.meal == meal }
        if (remaining.isEmpty()) { cancelAssistantProposal(); return }
        assistantProposal = commands.proposal(proposal.base, remaining, today, System.currentTimeMillis())
    }

    /** Dish swaps of the open proposal grouped by meal, in day order, for a short visual preview. */
    fun proposalMeals(): List<ProposalMealUi> {
        val proposal = assistantProposal ?: return emptyList()
        return proposal.actions.filter { it.type == AssistantActionType.swap_recipe }
            .groupBy { it.date to it.meal }.toSortedMap(compareBy({ it.first }, { it.second.ordinal }))
            .map { (target, swaps) ->
                val sorted = swaps.sortedBy { it.index }
                val existingMenu = engine.menu(proposal.base, target.first, target.second)
                val dishes = sorted.mapNotNull { action ->
                    val recipe = engine.recipes[action.recipeId] ?: return@mapNotNull null
                    val replaced = existingMenu.firstOrNull { it.kind == recipe.kind }
                        ?.takeIf { it.id != recipe.id }?.name
                    ProposalDishUi(
                        recipeId = recipe.id,
                        name = recipe.name,
                        replacedName = replaced,
                        kindLabel = recipe.kind.label,
                        minutes = recipe.minutes,
                    )
                }
                ProposalMealUi(
                    date = target.first,
                    meal = target.second,
                    title = "${target.second.title} · ${PlannerEngine.fullDate(target.first)}",
                    lines = sorted.map { commands.swapLine(proposal.base, it) },
                    dishes = dishes,
                )
            }
    }
    /** True when every meal targeted by swap_recipe in the open proposal was previously empty (creating rather than swapping). */
    fun proposalIsNewMenu(): Boolean {
        val proposal = assistantProposal ?: return false
        val swaps = proposal.actions.filter { it.type == AssistantActionType.swap_recipe }
        if (swaps.isEmpty()) return false
        return swaps.all { action ->
            proposal.base.plans[PlannerEngine.key(action.date, action.meal)].isNullOrEmpty()
        }
    }
    /** Descriptions of the non-swap actions in the open proposal. */
    fun proposalOther(): List<String> {
        val proposal = assistantProposal ?: return emptyList()
        return proposal.actions.zip(proposal.descriptions).filter { it.first.type != AssistantActionType.swap_recipe }.map { it.second }
    }

    fun undoAssistant() {
        val change = undo.pop(state)
        if (change == null) {
            assistantHistory = assistantHistory + AssistantChatMessage("assistant",
                "Không còn thay đổi nào của trợ lý để hoàn tác, hoặc dữ liệu đã được chỉnh tay sau đó.", source = AssistantSource.SYSTEM)
            return
        }
        update(change.before, "Đã hoàn tác: ${change.label}")
    }

    private fun executeAssistantActions(proposal: AssistantProposal, confirmed: Boolean) {
        val actions = proposal.actions
        val base = proposal.base
        var next = base
        actions.forEach { next = commands.apply(next, it, today, System.currentTimeMillis()) }
        if (actions.any { it.mutates } && next != base) {
            val dietChanged = next.diet != base.diet
            val explicitSwaps = actions.filter { it.type == AssistantActionType.swap_recipe }
                .map { it.date to it.meal }.toSet()
            val reconciliation = if (dietChanged && weekConflicts(next).any { it.hasHardConflict }) {
                MealPlanner(engine).reconcileWeek(next, days, next.diet, skipMeals = explicitSwaps)
            } else null
            if (reconciliation != null) next = reconciliation.state
            if (dietChanged) next = engine.normalizeDate(next, today)
            val label = actions.zip(proposal.descriptions).filter { it.first.mutates }
                .joinToString("; ") { it.second.substringAfter('\n').trimEnd('.') }
            val permissions = if ((!notifications || !exactAlarms) && actions.any { it.type in setOf(AssistantActionType.set_reminder, AssistantActionType.start_timer) })
                " Hãy mở Nhắc nấu để kiểm tra quyền thông báo và nhắc đúng giờ." else ""
            val autoUpdated = reconciliation?.takeIf { it.replacedDishes > 0 || it.remainingConflicts > 0 }
                ?.let { " " + reconciliationMessage(it.copy(state = next)) }.orEmpty()
            val outcome = if (confirmed) "Đã lưu và áp dụng các thay đổi đã xác nhận.$autoUpdated$permissions Bạn có thể bấm Hoàn tác nếu muốn trả lại."
                else "Đã làm: $label.$autoUpdated$permissions Bấm Hoàn tác hoặc nói “hoàn tác” nếu muốn trả lại."
            undo.push(AssistantChange(base, next, label))
            update(next, outcome)
        }
        actions.forEach { action ->
            when (action.type) {
                AssistantActionType.navigate, AssistantActionType.open_recipe, AssistantActionType.open_sheet,
                AssistantActionType.close_assistant, AssistantActionType.start_cook_along -> openScreen(action)
                AssistantActionType.select_meal -> if (action.date in days) update(state.copy(date = action.date, meal = action.meal))
                AssistantActionType.share_shopping_list ->
                    effect = PlannerEffect.Share(shoppingText(action.date, if (action.option == "day") engine.meals.toSet() else setOf(action.meal)))
                AssistantActionType.add_to_calendar -> effect = PlannerEffect.Calendar(engine.timeline(state, action.date, action.meal))
                AssistantActionType.request_permission ->
                    effect = if (action.option == "exact_alarms") PlannerEffect.ExactAlarms else PlannerEffect.Notifications
                else -> Unit
            }
        }
    }

    /** A button under a chat reply ("Mở Đi chợ", "Nấu cùng tôi"); checked again because the week may have moved on. */
    fun openAssistantLink(action: AssistantAction) {
        if (!assistantVisible || assistantBusy || assistantProposal != null || !AssistantLinks.leavesChat(action)) return
        try {
            commands.apply(state, action, today, System.currentTimeMillis())
        } catch (exception: IllegalArgumentException) {
            assistantHistory = assistantHistory + AssistantChatMessage("assistant",
                "Không mở được: ${exception.message ?: "bữa này không còn trong thực đơn."}", source = AssistantSource.SYSTEM)
            return
        }
        openScreen(action)
    }

    private fun openScreen(action: AssistantAction) {
        fun selectTarget() { if (!action.global && action.date in days) update(state.copy(date = action.date, meal = action.meal)) }
        when (action.type) {
            AssistantActionType.navigate -> { selectTarget(); navigate(requireNotNull(action.screen)) }
            AssistantActionType.open_recipe -> { selectTarget(); openRecipe(requireNotNull(action.recipeId)) }
            AssistantActionType.open_sheet -> {
                selectTarget()
                if (action.option == "reminder") openReminders()
                else {
                    val slotIdx = requireNotNull(action.index)
                    val kind = engine.slotKind(state.meal, slotIdx)
                    val listIdx = menu.indexOfFirst { it.kind == kind }.takeIf { it >= 0 } ?: slotIdx
                    openSwap(listIdx)
                }
            }
            AssistantActionType.close_assistant -> closeAssistant()
            AssistantActionType.start_cook_along -> startCookAlong(action.date, action.meal)
            else -> Unit
        }
    }
    fun assistantSuggestions(): List<String> = when {
        assistantRecipeId != null -> listOf("Giải thích cách nấu món này", "Nguyên liệu món này gồm gì?")
        assistantOrigin == Screen.SHOPPING -> listOf("Còn thiếu nguyên liệu gì?", "Mở thực đơn bữa này")
        assistantOrigin == Screen.COOK || assistantOrigin == Screen.COOK_PLAN -> listOf("Nấu món nào trước?", "Nhắc mình chuẩn bị bữa này")
        state.plans.isEmpty() -> listOf("Lên thực đơn cả tuần cho nhà mình", "Gợi ý bữa tối nay nhanh gọn", "Tủ lạnh có trứng và cà chua, nấu gì?")
        assistantConfigured -> listOf("Lên thực đơn cả tuần, ăn nhẹ và nấu nhanh", "Tủ lạnh có thịt heo, trứng và rau muống. Tối mai nấu gì?", "Tối mai nấu canh chua cá nhé")
        else -> listOf("Lên thực đơn cả tuần cho nhà mình", "Món nấu nhanh", "Nấu món nào trước?")
    }
    fun dismissSheet(closeAll: Boolean = false) {
        if (!closeAll && sheet is PlannerSheet.Swap && returnToConflictReview) {
            returnToConflictReview = false
            if (weekConflicts().isNotEmpty()) {
                presentSheet(PlannerSheet.ConflictReview)
                return
            }
        }
        returnToConflictReview = false
        sheet = null
    }
    fun clearMessage(shown: String) { if (message == shown) message = null }
    fun showMessage(text: String) { message = text }

    fun swap(index: Int, id: String, allowConflictOverride: Boolean = false) {
        val recipe = engine.recipes[id] ?: return
        val assessment = assessRecipe(recipe)
        if (assessment.blocked && !allowConflictOverride) {
            message = "Không thể lưu ngay: ${assessment.hardConflicts.first().message}."
            return
        }
        val shouldReturn = returnToConflictReview
        returnToConflictReview = false
        update(engine.swap(state, index, id))
        if (shouldReturn && weekConflicts().isNotEmpty()) {
            presentSheet(PlannerSheet.ConflictReview)
        } else {
            sheet = null
        }
        message = when {
            assessment.blocked -> "Đã đổi sang ${recipe.name} (lưu ý: ${assessment.hardConflicts.first().message})."
            assessment.hasAnyNotice -> "Đã đổi món. Lưu ý: ${assessment.issues.first().message}."
            else -> "Đã đổi món. Nguyên liệu và lịch nấu đã cập nhật."
        }
    }
    fun toggleFavorite(id: String) {
        val favorites = if (id in state.favorites) state.favorites - id else state.favorites + id
        update(state.copy(favorites = favorites))
    }

    // ---- Shopping ----
    fun toggleShopMeal(meal: Meal) {
        val current = state.shoppingMeals
        val next = if (meal in current) current - meal else current + meal
        if (next.isEmpty()) { message = "Chọn ít nhất một bữa để đi chợ."; return }
        selectShoppingMeals(next)
    }
    fun shopWholeDay() = selectShoppingMeals(engine.meals.toSet())

    private fun selectShoppingMeals(selected: Set<Meal>) {
        if (selected == state.shoppingMeals) return
        val shop = PlannerEngine.shopKey(state.date)
        if (shop !in state.checked) {
            update(state.copy(shopMeals = selected))
            return
        }
        val previous = engine.shoppingIngredients(shoppingMenu, state.profile.people).associate { it.key to it.amount }
        val more = engine.shoppingIngredients(engine.shoppingMenu(state, meals = selected), state.profile.people)
            .filter { it.amount > (previous[it.key] ?: 0.0) }.map { it.key }.toSet()
        update(state.copy(shopMeals = selected, checked = state.checked + (shop to (checkedIngredients - more))))
    }
    fun checkIngredient(key: String) {
        val shop = PlannerEngine.shopKey(state.date)
        update(state.copy(checked = state.checked + (shop to checkedIngredients.toggle(key))))
    }
    val checkedIngredients: Set<String> get() = engine.checkedForShopping(state, state.date, state.shoppingMeals)

    /** The day's list: ingredients of the chosen meals plus items added by hand; equal items are summed. */
    fun shoppingItems(date: LocalDate = state.date, meals: Set<Meal> = state.shoppingMeals): List<Ingredient> {
        val merged = linkedMapOf<String, Ingredient>()
        (engine.shoppingIngredients(engine.shoppingMenu(state, date, meals), state.profile.people) +
            state.extras[PlannerEngine.shopKey(date)].orEmpty()).forEach { item ->
            merged[item.key] = merged[item.key]?.let { it.copy(amount = it.amount + item.amount) } ?: item
        }
        return merged.values.toList()
    }
    fun addShoppingItem(name: String, amount: Double, unit: String, group: String) {
        val clean = name.trim().take(60)
        if (clean.isEmpty() || amount <= 0.0 || amount > 100_000) { message = "Nhập tên và số lượng hợp lệ."; return }
        val shop = PlannerEngine.shopKey(state.date)
        val item = Ingredient(clean.replaceFirstChar { it.titlecase(PlannerEngine.locale) }, amount, unit.trim().take(20), group)
        update(state.copy(extras = state.extras + (shop to (state.extras[shop].orEmpty() + item)),
            checked = state.checked + (shop to (checkedIngredients - item.key))))
        message = "Đã thêm ${item.name} vào danh sách."
    }
    fun removeShoppingExtras(group: String) {
        val shop = PlannerEngine.shopKey(state.date)
        val left = state.extras[shop].orEmpty().filterNot { it.group == group }
        update(state.copy(extras = if (left.isEmpty()) state.extras - shop else state.extras + (shop to left)))
    }
    fun setIngredientsChecked(keys: Collection<String>, done: Boolean) {
        val shop = PlannerEngine.shopKey(state.date)
        update(state.copy(checked = state.checked + (shop to if (done) checkedIngredients + keys else checkedIngredients - keys.toSet())))
    }
    /** Unticks everything and drops hand-added items for the selected day. */
    fun clearShopping() {
        val shop = PlannerEngine.shopKey(state.date)
        update(state.copy(checked = state.checked + (shop to emptySet()), extras = state.extras - shop))
        message = "Đã làm mới danh sách đi chợ."
    }

    fun checkTask(key: String) {
        val done = state.done[state.key].orEmpty().toggle(key)
        update(state.copy(done = state.done + (state.key to done)))
    }
    fun saveFamily(
        name: String,
        people: Int,
        breakfast: LocalTime,
        lunch: LocalTime,
        dinner: LocalTime,
        silent: Boolean = false,
    ) {
        val nextProfile = FamilyProfile(name.trim().take(35).ifBlank { "Nhà mình" }, people.coerceIn(1, 12), lunch, dinner, breakfast)
        if (nextProfile == state.profile) return
        val changedPeople = nextProfile.people != state.profile.people
        val changedTimes = nextProfile.breakfast != state.profile.breakfast ||
            nextProfile.lunch != state.profile.lunch ||
            nextProfile.dinner != state.profile.dinner
        if (changedTimes) cookServeOverrides = emptyMap()
        update(state.copy(profile = nextProfile, checked = if (changedPeople) emptyMap() else state.checked))
        if (!silent) message = "Đã lưu thông tin gia đình và cập nhật định lượng."
    }
    private fun onFirebaseAuthStateChanged(liveAccount: AccountProfile?) {
        if (wipeInProgress || authBusy || syncDeleting || storage.unreadableEncryptedState) return
        val welcomeCompleted = !showWelcome
        val reconciled = AccountSessionLogic.reconcileLiveAccount(
            state,
            liveAccount,
            welcomeSeen = welcomeCompleted,
            firebaseAvailable = true,
        )
        if (reconciled != state) update(reconciled)
        if (showWelcome && pendingWelcomeAccount == null && liveAccount != null && liveAccount.isSignedIn) {
            pendingWelcomeAccount = liveAccount
        }
        if (state.account.isSignedIn || (showWelcome && pendingWelcomeAccount?.isSignedIn == true)) {
            bindSyncIfSignedIn()
        } else {
            stopSync()
        }
    }

    /**
     * Runs Google/Firebase sign-out in [viewModelScope] so Activity recreation (e.g. rotation)
     * never drops the completion callback and leaves auth state stuck.
     */
    fun runSignOut(signOutAction: suspend () -> Unit, onDone: () -> Unit) {
        val capturedEpoch = authEpoch
        viewModelScope.launch {
            val result = runCatching { signOutAction() }
            withContext(NonCancellable + Dispatchers.Main.immediate) {
                if (capturedEpoch != authEpoch) return@withContext
                if (result.isSuccess) {
                    onDone()
                } else {
                    authBusy = false
                    authSigningOut = false
                    message = "Chưa thể đăng xuất lúc này. Bạn hãy thử lại."
                }
            }
        }
    }

    fun onGoogleSignInStarted(): Int? {
        if (authBusy || wipeInProgress || syncDeleting) return null
        authBusy = true
        authSigningOut = false
        authError = null
        val token = bumpAuthEpoch()
        activeSignInEpoch = token
        return token
    }

    fun onGoogleSignOutStarted(): Int? {
        if (authBusy || wipeInProgress || syncDeleting) return null
        authBusy = true
        authSigningOut = true
        authError = null
        val token = bumpAuthEpoch()
        activeSignInEpoch = null
        return token
    }

    /** Runs Activity-independent auth work (email sign-in/up, reset, reload) in [viewModelScope] so rotation never drops it. */
    fun launchAuthTask(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    fun onGoogleSignInResult(result: AuthResult, fromWelcome: Boolean, token: Int? = null, inlineError: Boolean = fromWelcome) {
        val expected = activeSignInEpoch
        val stale = expected == null || expected != authEpoch || (token != null && token != expected)
        if (stale) {
            // Only clean up a stale Firebase session when no newer sign-in is active;
            // the IO worker also re-checks authEpochCounter before signing out.
            if (activeSignInEpoch == null && result is AuthResult.SignedIn && result.account.uid.isNotBlank() &&
                result.account.uid != state.account.uid && result.account.uid != pendingWelcomeAccount?.uid
            ) {
                writes.trySend(LocalWrite.SignOutStaleAuth(result.account.uid, authEpochCounter))
            }
            return
        }
        activeSignInEpoch = null
        authBusy = false
        authSigningOut = false
        val transition = AccountSessionLogic.applyAuthResult(state, result, fromWelcome, inlineError = inlineError)
        if (transition.state != state) update(transition.state)
        if (result !is AuthResult.SignedIn && !state.account.isSignedIn && pendingWelcomeAccount == null) {
            writes.trySend(LocalWrite.SignOutUnauthenticated(authEpochCounter))
        }
        if (fromWelcome) {
            if (transition.pendingWelcomeAccount != null) {
                pendingWelcomeAccount = transition.pendingWelcomeAccount
            }
            authError = transition.authError
        } else {
            authError = if (inlineError) transition.authError else null
            transition.message?.let { message = it }
        }
        if (result is AuthResult.SignedIn && (transition.state.account.isSignedIn || transition.pendingWelcomeAccount?.isSignedIn == true)) {
            bindSyncIfSignedIn()
        }
    }

    /** After a reload: picks up a verification the user finished in their mail app, or reports a network/auth error. */
    fun onAccountRefreshed(result: AccountRefreshResult, expectedEpoch: Int? = null) {
        if (expectedEpoch != null && expectedEpoch != authEpoch) return
        val current = state.account
        val (nextAccount, note) = AccountSessionLogic.applyAccountRefresh(current, result)
        if (nextAccount != current) update(state.copy(account = nextAccount))
        if (note != null) message = note
    }

    /** Sends a password reset link while keeping in-flight and completion state across configuration changes. */
    fun requestPasswordReset(email: String, send: (String, (String?) -> Unit) -> Unit) {
        if (passwordResetBusy) return
        val target = email.trim()
        val seq = ++resetSeq
        val capturedEpoch = authEpoch
        passwordResetBusy = true
        passwordResetError = null
        passwordResetSentTo = null
        send(target) { error ->
            if (seq != resetSeq) return@send
            passwordResetBusy = false
            if (capturedEpoch != authEpoch) return@send
            if (error == null) {
                passwordResetSentTo = target
                passwordResetSentCount++
            } else {
                passwordResetError = error
            }
        }
    }

    fun consumePasswordResetSent() {
        passwordResetSentTo = null
    }

    fun clearPasswordResetError() {
        if (!passwordResetBusy) passwordResetError = null
    }

    fun clearPasswordResetState() {
        if (!passwordResetBusy) {
            passwordResetError = null
            passwordResetSentTo = null
        }
    }

    /** Clears a sign-in error when the user moves to another welcome tab or step; kept while a sign-in runs. */
    fun clearAuthError() {
        if (!authBusy) authError = null
    }

    fun onVerificationEmailSent(error: String?) {
        message = error ?: "Đã gửi lại thư xác minh tới ${state.account.email}."
    }

    fun cancelWelcomeSignIn(token: Int? = null) {
        if (token != null && token != authEpoch) return
        stopSync()
        bumpAuthEpoch()
        activeSignInEpoch = null
        authBusy = false
        authSigningOut = false
        authError = null
        passwordResetBusy = false
        passwordResetError = null
        passwordResetSentTo = null
        pendingWelcomeAccount = null
        if (showWelcome && state.account.isSignedIn) {
            update(AccountSessionLogic.continueAsGuest(state))
        }
    }

    fun continueAsGuest(token: Int? = null) {
        if (token != null && token != authEpoch) return
        stopSync()
        bumpAuthEpoch()
        activeSignInEpoch = null
        authBusy = false
        authSigningOut = false
        authError = null
        passwordResetBusy = false
        passwordResetError = null
        passwordResetSentTo = null
        pendingWelcomeAccount = null
        val guestState = AccountSessionLogic.continueAsGuest(state)
        if (guestState != state) update(guestState)
        finishWelcome(bindSync = false)
    }

    fun signOutAccount(token: Int? = null, clearLocalData: Boolean = true) {
        if (token != null && token != authEpoch) return
        if (!clearLocalData) {
            syncNeedsChoice = false
            sync?.forget()
            stopSync()
            bumpAuthEpoch()
            activeSignInEpoch = null
            authBusy = false
            authSigningOut = false
            val transition = AccountSessionLogic.signOut(state)
            if (transition.state != state) update(transition.state)
            pendingWelcomeAccount = null
            authError = null
            message = transition.message
            return
        }
        syncNeedsChoice = false
        sync?.forget()
        exitCookAlong()
        invalidateTurn("")
        finishAssistant(restoreRecipe = false)
        voiceController?.setRate(VoiceSettings().rate)
        assistantQuestion = ""
        assistantError = null
        assistantRecipeId = null
        assistantOrigin = Screen.TODAY
        greetedFor = null
        lastMenuChanges = emptyList()
        unansweredMessageIds.clear()
        historyState = emptyList()
        spokenMessageId = null
        spokenProposal = null
        undo.clear()
        chatVersion++

        today = PlannerEngine.today()
        now = clockMillis()
        cookServeOverrides = emptyMap()
        state = engine.normalizeDate(PlannerState(date = today), today)
        fridgeItems = emptyList()
        fridgeDraft = ""
        fridgeMeal = state.meal
        fridgeTrays = emptyList()
        fridgeHiddenCount = 0
        fridgeHiddenReasons = emptyList()
        fridgeLoading = false
        homePromptCacheKey = null
        homePromptJob?.cancel()
        homeSearchPrompts = emptyList()
        exitTodayBrowse()
        setPlanWeek(false)
        nav = NavigationState()
        sheet = null
        returnToConflictReview = false
        effect = null
        appLocked = false
        appLockError = null
        appLockPolicy.reset()
        bumpAuthEpoch()
        activeSignInEpoch = null
        authBusy = false
        authSigningOut = false
        wipeInProgress = true
        wipeInProgressFlag = true
        authError = null
        passwordResetBusy = false
        passwordResetError = null
        passwordResetSentTo = null
        pendingWelcomeAccount = null
        showWelcome = true
        onboarding = OnboardingState()
        message = AccountSessionLogic.SIGNED_OUT_MESSAGE
        localDataVersion++
        dataVersionCounter = localDataVersion
        writes.trySend(LocalWrite.SignOutClean(dataVersionCounter))
    }

    /** Ends the first-run welcome; commits any pending Google account and family setup atomically. */
    fun finishWelcome(name: String? = null, people: Int? = null, bindSync: Boolean = true) {
        var next = state
        pendingWelcomeAccount?.takeIf { it.isSignedIn }?.let { pending ->
            next = next.copy(account = pending)
        }
        if (name != null || people != null) {
            val size = (people ?: next.profile.people).coerceIn(1, 12)
            next = next.copy(
                profile = next.profile.copy(
                    name = name?.trim()?.take(35)?.ifBlank { null } ?: next.profile.name,
                    people = size,
                ),
                checked = if (size != next.profile.people) emptyMap() else next.checked,
            )
        }
        if (next != state) update(next)
        val completingFirstWelcome = showWelcome
        pendingWelcomeAccount = null
        authError = null
        showWelcome = false
        if (completingFirstWelcome) {
            val nextOnboarding = onboarding.startForNewUser()
            onboarding = nextOnboarding
            writes.trySend(LocalWrite.MarkWelcomeSeenAndOnboarding(nextOnboarding, dataVersionCounter))
        } else {
            writes.trySend(LocalWrite.MarkWelcomeSeen(dataVersionCounter))
        }
        if (bindSync && state.account.isSignedIn) bindSyncIfSignedIn()
    }
    fun saveReminder(time: LocalTime, enabled: Boolean, meal: Meal = state.meal, date: LocalDate = state.date, silent: Boolean = false) {
        val key = PlannerEngine.key(date, meal)
        val nextProfile = state.profile.with(meal, time)
        val nextReminders = if (enabled) state.reminders + key else state.reminders - key
        if (nextProfile == state.profile && nextReminders == state.reminders) return
        if (nextProfile != state.profile) cookServeOverrides = cookServeOverrides - key
        update(state.copy(profile = nextProfile, reminders = nextReminders))
        if (!silent && sheet is PlannerSheet.Reminder) sheet = null
        if (!silent) {
            val mealTasks = engine.timeline(state, date, meal)
            message = when {
                !enabled -> "Đã tắt nhắc nấu cho bữa này."
                mealTasks.isEmpty() -> "Đã lưu giờ ăn. Bếp sẽ nhắc nấu khi có thực đơn cho bữa này."
                mealTasks.first().at <= now -> "Giờ bắt đầu đã qua. Bạn hãy chỉnh giờ ăn nếu nấu muộn hơn."
                !notifications -> "Đã lưu lịch. Hãy cho phép thông báo để nhận nhắc nấu."
                else -> "Đã đặt nhắc vào bếp lúc ${PlannerEngine.time(mealTasks.first().at)}."
            }
        }
    }
    fun saveShoppingReminder(enabled: Boolean, time: LocalTime, silent: Boolean = false) {
        val next = ShoppingReminder(enabled, time)
        if (next == state.shopping) return
        update(state.copy(shopping = next))
        if (!silent) {
            message = if (!enabled) "Đã tắt nhắc đi chợ." else if (!notifications) "Đã lưu. Hãy cho phép thông báo để nhận nhắc đi chợ."
                else "Mỗi sáng lúc $time sẽ nhắc những đồ còn thiếu."
        }
    }
    fun startTimer(minutes: Int, label: String) {
        val clock = System.currentTimeMillis()
        val next = try {
            engine.startTimer(state, clock, minutes, label, state.date, state.meal)
        } catch (e: IllegalArgumentException) {
            message = e.message
            return
        }
        update(next)
        now = clock
        sheet = null
        message = "Đã hẹn $minutes phút. Đang chạy ${next.timers.size} đồng hồ."
    }

    fun cancelTimer(id: Long) {
        val timer = state.timers.firstOrNull { it.id == id } ?: return
        update(state.copy(timers = state.timers - timer)); message = "Đã dừng hẹn giờ ${timer.label.lowercase(PlannerEngine.locale)}."
    }
    fun visibleTick() {
        now = clockMillis()
        val rolled = rollOverDayIfNeeded(state)
        if (rolled != state) update(rolled)
        val finished = state.timers.filter { it.end <= now }
        if (finished.isNotEmpty()) {
            update(state.copy(timers = state.timers - finished.toSet()))
            message = "Hết giờ: ${finished.joinToString { it.label }}. Hãy kiểm tra món ăn nhé!"
        }
    }

    // ---- Hỏi Bếp Nhà ----
    fun toggleFridgeItem(item: String) {
        fridgeItems = if (fridgeItems.any { it.equals(item, ignoreCase = true) })
            fridgeItems.filterNot { it.equals(item, ignoreCase = true) } else fridgeItems + item
    }
    fun addFridgeText(text: String) {
        val items = text.split(Regex(",|;|\\.|\\s+và\\s+|\\s+với\\s+|\\n", RegexOption.IGNORE_CASE))
            .map { it.trim().replaceFirstChar { c -> c.titlecase(PlannerEngine.locale) } }.filter { it.length >= 2 }
        fridgeItems = (fridgeItems + items).distinctBy { PlannerEngine.words(it) }.take(16)
        fridgeDraft = ""
    }
    fun clearFridge() { fridgeItems = emptyList() }
    fun selectFridgeMeal(meal: Meal) { fridgeMeal = meal }
    fun applyTray(date: LocalDate, meal: Meal, ids: List<String>, allowConflictOverride: Boolean = false) {
        if (date !in days || ids.isEmpty() || ids.any { it !in engine.recipes }) return
        val dishes = ids.mapNotNull(engine.recipes::get)
        val mealAssessment = engine.evaluator.assessMeal(dishes, state.diet, state.profile.people, engine, PlannerEngine.key(date, meal))
        if (mealAssessment.blocked && !allowConflictOverride) {
            val reason = (mealAssessment.dishAssessments.flatMap { it.hardConflicts } + mealAssessment.mealIssues)
                .firstOrNull()?.message ?: "Mâm này đang xung đột với hồ sơ ăn uống"
            message = "Không thể áp dụng mâm: $reason."
            return
        }
        update(engine.setPlan(state, date, meal, ids).copy(date = date, meal = meal))
        message = "Đã chọn ${engine.recipes.getValue(ids[0]).name.lowercase(PlannerEngine.locale)} cho ${meal.title.lowercase(PlannerEngine.locale)} " +
            "${PlannerEngine.dayLabel(date, today)}. Danh sách đi chợ đã cập nhật."
    }
    fun isPlanned(date: LocalDate, meal: Meal, ids: List<String>): Boolean {
        val current = state.plans[PlannerEngine.key(date, meal)].orEmpty()
        return ids.isNotEmpty() && current.size == ids.size && current.containsAll(ids)
    }

    fun receiveSpeech(text: String) {
        if (text.isBlank()) return
        addFridgeText(text)
    }

    fun refreshPermissions() {
        notifications = ReminderStore.canNotify(getApplication())
        exactAlarms = ReminderStore.canScheduleExact(getApplication())
        viewModelScope.launch(Dispatchers.IO) { ReminderStore.restore(getApplication()) }
    }
    fun openNotification(intent: Intent) {
        val date = runCatching { LocalDate.parse(intent.getStringExtra("date")) }.getOrNull() ?: return
        val meal = Meal.from(intent.getStringExtra("meal").orEmpty()) ?: return
        notificationVersion++
        cookServeOverrides = cookServeOverrides - PlannerEngine.key(date, meal)
        if (date in days) update(state.copy(date = date, meal = meal))
        if (assistantVisible) finishAssistant(restoreRecipe = false)
        exitCookAlong()
        returnToConflictReview = false
        exitTodayBrowse()
        sheet = null
        nav = nav.openFromNotification(if (intent.getStringExtra("screen") == "shopping") Screen.SHOPPING else Screen.COOK)
    }
    internal fun backDestination(): PlannerPage? = when {
        sheet != null -> null
        cookAlong != null && assistantVisible -> PlannerPage.Chat
        cookAlong != null || assistantVisible -> PlannerPage.ScreenPage(screen)
        screen == Screen.TODAY && todayBrowsing -> null
        else -> nav.backTarget()?.let { PlannerPage.ScreenPage(it) }
    }
    fun back(): Boolean {
        if (sheet != null) { dismissSheet(); return true }
        if (cookAlong != null) { exitCookAlong(); return true }
        if (assistantVisible) { closeAssistant(); return true }
        if (screen == Screen.TODAY && todayBrowsing) { exitTodayBrowse(); return true }
        val popped = nav.pop() ?: return false
        nav = popped
        return true
    }
    fun shoppingText(date: LocalDate = state.date, meals: Set<Meal> = state.shoppingMeals): String {
        val title = if (meals.size == Meal.entries.size) "Cả ngày" else meals.joinToString(" + ") { it.title }
        return "$title ${PlannerEngine.shortDate(date)} — ${state.profile.people} người\n" +
            shoppingItems(date, meals).joinToString("\n") { "□ ${it.name}: ${PlannerEngine.quantity(it.amount)} ${it.unit}" }
    }
}

private val mealChoice = Regex("""(?:minh )?(?:chon|lay|dung|ap dung)\s+mam\s+(?:so\s+)?(1|2|mot|hai|thu nhat|thu hai)(?:\s+(?:nhe|di))?""")
private const val INVALID_REPLY = "Phản hồi trợ lý chưa hợp lệ. Hãy thử lại hoặc tìm trong công thức có sẵn."
private val undoPhrase = Regex("""(?:hoan tac|tra lai nhu cu|quay lai nhu cu|undo)(?:\s+(?:di|nhe|giup minh|giup toi|giup chau))?""")

private fun Set<String>.toggle(value: String) = if (value in this) this - value else this + value
