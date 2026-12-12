package vn.team03.bepnha

import android.content.Context
import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.time.LocalDate
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/*
 * Multi-device sync for a Google-signed-in family. Firestore layout (rules: firestore.rules):
 *   users/{uid}/sync/planner  one string field per section of plannerStateJson (canonical JSON) + updatedAt, schema
 *   users/{uid}/sync/chat     messages (ChatStore.encode JSON), clearedAt (ms) + updatedAt
 * date, meal, timers, security and account never leave the device.
 */

/** Pure helpers that turn a [PlannerState] into synced sections and back. JVM-testable. */
internal object SyncSections {
    const val SCHEMA = 1
    /** Cooked history older than this is not uploaded, so the document stays small. */
    const val HISTORY_DAYS = 30L
    val KEYS = listOf("profile", "plans", "checked", "done", "favorites", "reminders", "shopMeals", "shopping", "voice", "diet", "extras")
    /** Sections whose JSON arrays are sets: their order carries no meaning and is sorted for stable comparison. */
    private val SET_SECTIONS = setOf("checked", "done", "favorites", "reminders", "shopMeals")

    fun pruned(state: PlannerState, today: LocalDate): PlannerState {
        val cutoff = today.minusDays(HISTORY_DAYS)
        fun recent(key: String) = runCatching { LocalDate.parse(key.substringBefore('|')) }.getOrNull()?.let { it >= cutoff } == true
        return state.copy(
            plans = state.plans.filterKeys(::recent), checked = state.checked.filterKeys(::recent),
            done = state.done.filterKeys(::recent), extras = state.extras.filterKeys(::recent),
            reminders = state.reminders.filterTo(linkedSetOf(), ::recent),
        )
    }

    /** Canonical JSON for every synced section of [state]. Equal data always gives equal strings. */
    fun sectionsOf(state: PlannerState, today: LocalDate): Map<String, String> {
        val root = plannerStateJson(pruned(state, today))
        return KEYS.associateWith { key -> canonical(root.get(key), key in SET_SECTIONS).toString() }
    }

    /** Canonical form of a section received from the cloud; null when it is not valid JSON. */
    fun canonicalSection(key: String, raw: String): String? =
        runCatching { canonical(JSONTokener(raw).nextValue(), key in SET_SECTIONS).toString() }.getOrNull()

    /**
     * Overlays [sections] onto [base] and re-validates through the same parser as local storage.
     * Device-only fields (date, meal, timers, security, account) always come from [base].
     */
    fun overlay(base: PlannerState, sections: Map<String, String>, engine: PlannerEngine, today: LocalDate): PlannerState {
        val usable = sections.filterKeys { it in KEYS }
        if (usable.isEmpty()) return base
        val root = plannerStateJson(base)
        usable.forEach { (key, raw) -> runCatching { root.put(key, JSONTokener(raw).nextValue()) } }
        return runCatching { plannerStateFrom(root, engine, today) }.getOrDefault(base)
    }

    /**
     * True when the family changed something worth keeping on this device. Because fresh installs start with an empty
     * meal plan, any planned meal also counts as user data.
     */
    fun hasUserData(state: PlannerState, chat: List<AssistantChatMessage>): Boolean {
        return state.plans.isNotEmpty() || state.checked.isNotEmpty() || state.done.isNotEmpty() ||
            state.shopMeals.isNotEmpty() || state.profile != FamilyProfile() || state.diet != DietProfile() ||
            state.favorites.isNotEmpty() || state.extras.isNotEmpty() || state.reminders.isNotEmpty() ||
            state.voice != VoiceSettings() || state.shopping != ShoppingReminder() || ChatStore.keep(chat).isNotEmpty()
    }

    /** Same data, same string: object keys sorted (Android's JSONObject keeps insertion order), set-like arrays sorted. */
    private fun canonical(value: Any?, sortStrings: Boolean): Any = when (value) {
        is JSONObject -> JSONObject().also { out ->
            value.keys().asSequence().sorted().forEach { key -> out.put(key, canonical(value.get(key), sortStrings)) }
        }
        is JSONArray -> {
            val items = (0 until value.length()).map { value.get(it) }
            val ordered = if (sortStrings && items.all { it is String }) items.map { it as String }.sorted() else items
            JSONArray().also { out -> ordered.forEach { out.put(canonical(it, sortStrings)) } }
        }
        null -> JSONObject.NULL
        else -> value
    }
}

/** Union of two chat histories by message id, newest last, with anything up to [clearedAt] removed everywhere. */
internal object ChatSyncMerge {
    fun merge(local: List<AssistantChatMessage>, remote: List<AssistantChatMessage>, clearedAt: Long): List<AssistantChatMessage> =
        (local + remote).filter { it.at > clearedAt }.distinctBy { it.id }.sortedBy { it.at }.takeLast(ChatStore.LIMIT)
}

internal data class RemoteChat(val messages: String, val clearedAt: Long)
/** A server read; null documents were never written (or were deleted). */
internal data class RemoteData(val planner: Map<String, String>?, val chat: RemoteChat?) {
    val isEmpty: Boolean get() = planner.isNullOrEmpty() && (chat == null || chat.messages.let { it.isBlank() || it == "[]" })
}

internal interface SyncBackend {
    /** Reads both documents from the server; throws when offline. */
    suspend fun fetch(uid: String): RemoteData
    fun listen(uid: String, onPlanner: (Map<String, String>) -> Unit, onChat: (RemoteChat) -> Unit, onError: (Exception) -> Unit): AutoCloseable
    fun writePlanner(uid: String, sections: Map<String, String>, onDone: (Exception?) -> Unit)
    fun writeChat(uid: String, chat: RemoteChat, onDone: (Exception?) -> Unit)
    suspend fun deleteAll(uid: String)
}

/** What this device last agreed with the cloud, kept per account so a restart can merge three ways. */
internal data class SyncBase(val uid: String, val sections: Map<String, String>, val chat: String?, val clearedAt: Long)

internal interface SyncBaseStore {
    fun load(): SyncBase?
    fun save(base: SyncBase)
    fun clear()
}

internal sealed interface SyncStatus {
    data object Off : SyncStatus
    data object Connecting : SyncStatus
    data object Waiting : SyncStatus
    data object Pending : SyncStatus
    data object NeedsChoice : SyncStatus
    data class Synced(val at: Long) : SyncStatus
    data class Failed(val message: String) : SyncStatus
}

internal enum class FirstSyncOutcome { UPLOADED, TOOK_CLOUD, NEEDS_CHOICE }

/**
 * Keeps the signed-in family's planner and chat in step with Firestore. Runs on the caller's (Main) scope; every
 * state change goes through [Host] so the ViewModel stays the single owner of state.
 */
internal class SyncController(
    private val scope: CoroutineScope,
    private val backend: SyncBackend,
    private val baseStore: SyncBaseStore,
    private val engine: PlannerEngine,
    private val host: Host,
    private val today: () -> LocalDate,
    private val clock: () -> Long = System::currentTimeMillis,
    private val debounceMs: Long = 1_500L,
    private val retryMs: Long = 15_000L,
) {
    interface Host {
        val state: PlannerState
        val chat: List<AssistantChatMessage>
        val localUnreadable: Boolean
        fun applyRemoteState(next: PlannerState)
        fun applyRemoteChat(messages: List<AssistantChatMessage>)
        fun onStatus(status: SyncStatus)
        fun onFirstSync(outcome: FirstSyncOutcome)
    }

    var uid: String? = null; private set
    private var base: SyncBase? = null
    private var listener: AutoCloseable? = null
    private var flushJob: Job? = null
    private var bindJob: Job? = null
    private var retryListenJob: Job? = null
    private var pendingRemote: RemoteData? = null
    private var inFlight = 0
    private var sessionId = 0L
    private var deferEmptyUpload = false
    private var deferredEmptyUid: String? = null
    var status: SyncStatus = SyncStatus.Off
        private set(value) { field = value; host.onStatus(value) }

    /**
     * Starts syncing [account]; a no-op when it is already bound.
     * When [deferEmptyUpload] is true (during WelcomeSetup), an empty cloud is not written to until [bind] is
     * called again with `deferEmptyUpload = false` after Welcome finishes, so cancelling Welcome leaves the cloud clean.
     */
    fun bind(account: String, deferEmptyUpload: Boolean = false) {
        if (uid == account) {
            if (deferredEmptyUid == account && !deferEmptyUpload) {
                this.deferEmptyUpload = false
                deferredEmptyUid = null
                status = SyncStatus.Connecting
                startEmptyUpload(account)
                return
            }
            if (listener != null || status == SyncStatus.NeedsChoice || deferredEmptyUid == account) return
            if (bindJob?.isActive == true) {
                if (!deferEmptyUpload) this.deferEmptyUpload = false
                return
            }
        }
        stop()
        uid = account
        base = null
        this.deferEmptyUpload = deferEmptyUpload
        status = SyncStatus.Connecting
        val stored = baseStore.load()?.takeIf { it.uid == account }
        if (stored != null && !deferEmptyUpload) {
            base = stored
            startListening()
            scheduleFlush(0)
            return
        }
        bindJob = scope.launch {
            while (uid == account) {
                val remote = runCatching { backend.fetch(account) }.getOrElse { error ->
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    if (uid != account) return@launch
                    status = SyncStatus.Waiting
                    delay(retryMs)
                    null
                } ?: continue
                if (uid != account) return@launch
                firstSync(account, remote)
                return@launch
            }
        }
    }

    private fun startEmptyUpload(account: String) {
        base = SyncBase(account, emptyMap(), null, 0L).also(baseStore::save)
        startListening()
        scheduleFlush(0)
        host.onFirstSync(FirstSyncOutcome.UPLOADED)
    }

    private fun firstSync(account: String, remote: RemoteData) {
        when {
            remote.isEmpty -> {
                if (deferEmptyUpload) {
                    deferredEmptyUid = account
                    status = SyncStatus.Off
                } else {
                    startEmptyUpload(account)
                }
            }
            host.localUnreadable || !SyncSections.hasUserData(host.state, host.chat) -> {
                takeCloud(account, remote)
                host.onFirstSync(FirstSyncOutcome.TOOK_CLOUD)
            }
            else -> {
                pendingRemote = remote
                status = SyncStatus.NeedsChoice
                host.onFirstSync(FirstSyncOutcome.NEEDS_CHOICE)
            }
        }
    }

    /** The family's answer to "this phone and the account both have data". */
    fun resolveChoice(useCloud: Boolean) {
        val account = uid ?: return
        val remote = pendingRemote ?: return
        pendingRemote = null
        if (useCloud) {
            takeCloud(account, remote)
        } else {
            // Base = cloud, so every local section that differs is uploaded and replaces it.
            val sections = remote.planner.orEmpty().mapNotNull { (k, v) -> SyncSections.canonicalSection(k, v)?.let { k to it } }.toMap()
            base = SyncBase(account, sections, remote.chat?.messages, remote.chat?.clearedAt ?: 0L).also(baseStore::save)
            startListening()
            scheduleFlush(0)
        }
    }

    private fun takeCloud(account: String, remote: RemoteData) {
        deferEmptyUpload = false
        deferredEmptyUid = null
        localClearedAt = 0L
        val sections = remote.planner.orEmpty().mapNotNull { (k, v) -> SyncSections.canonicalSection(k, v)?.let { k to it } }.toMap()
        if (sections.isNotEmpty()) host.applyRemoteState(SyncSections.overlay(host.state, sections, engine, today()))
        val chat = remote.chat
        if (chat != null) {
            host.applyRemoteChat(ChatSyncMerge.merge(emptyList(), decodeChat(chat.messages), chat.clearedAt))
        }
        base = SyncBase(account, sections, chat?.messages, chat?.clearedAt ?: 0L).also(baseStore::save)
        startListening()
        // Re-validation may fill the week; push that back so every device sees the same plan.
        scheduleFlush(0)
    }

    private fun startListening() {
        val account = uid ?: return
        retryListenJob?.cancel(); retryListenJob = null
        listener?.close()
        listener = backend.listen(account, onPlanner = { remote -> onRemotePlanner(account, remote) },
            onChat = { remote -> onRemoteChat(account, remote) },
            onError = { error ->
                if (uid == account) {
                    status = SyncStatus.Failed(error.message ?: "Lỗi đồng bộ")
                    listener?.close(); listener = null
                    retryListenJob?.cancel()
                    retryListenJob = scope.launch {
                        delay(retryMs)
                        if (uid == account && listener == null) startListening()
                    }
                }
            })
        if (status == SyncStatus.Connecting) status = SyncStatus.Synced(clock())
    }

    fun onLocalChange() { if (listener != null) scheduleFlush(debounceMs) }

    /** User-triggered manual sync: reconnects without dropping in-flight write tracking, or retries Waiting immediately. */
    fun syncNow(account: String) {
        if (uid == account && base?.uid == account && listener == null && bindJob?.isActive != true && status != SyncStatus.NeedsChoice) {
            startListening()
            flushJob?.cancel()
            flush()
            return
        }
        if (uid == account && bindJob?.isActive == true) {
            stop()
        }
        if (uid != account || listener == null) {
            bind(account, deferEmptyUpload = false)
            return
        }
        flushJob?.cancel()
        flush()
        if (inFlight == 0 && status !is SyncStatus.NeedsChoice && status !is SyncStatus.Failed) {
            status = SyncStatus.Synced(clock())
        }
    }

    /** When this device last cleared its chat; sent with the next flush so the clear reaches every device. */
    private var localClearedAt = 0L

    /** This device cleared its chat: everything said until now is removed on every device. */
    fun onChatCleared() {
        if (uid == null) return
        localClearedAt = clock()
        if (listener != null) scheduleFlush(0)
    }

    private fun scheduleFlush(delayMs: Long) {
        flushJob?.cancel()
        flushJob = scope.launch {
            if (delayMs > 0) delay(delayMs)
            flush()
        }
    }

    internal fun flush() {
        val account = uid ?: return
        val current = base ?: return
        if (listener == null) return
        val local = SyncSections.sectionsOf(host.state, today())
        val dirty = local.filter { (key, value) -> current.sections[key] != value }
        val chatJson = ChatStore.encode(host.chat)
        val clearedAt = maxOf(current.clearedAt, localClearedAt)
        val chatDirty = chatJson != current.chat || clearedAt != current.clearedAt
        if (dirty.isEmpty() && !chatDirty) return
        // Record the new agreement before sending, so a remote echo is not mistaken for another device's change.
        base = current.copy(
            sections = current.sections + dirty,
            chat = if (chatDirty) chatJson else current.chat,
            clearedAt = clearedAt,
        ).also(baseStore::save)
        if (dirty.isNotEmpty()) write({ done -> backend.writePlanner(account, dirty, done) }) {
            // Rejected: forget that these sections were sent so the next flush tries again.
            base?.takeIf { it.uid == account }?.let { now ->
                val restored = now.sections.toMutableMap()
                dirty.keys.forEach { key -> current.sections[key]?.let { restored[key] = it } ?: restored.remove(key) }
                base = now.copy(sections = restored).also(baseStore::save)
            }
        }
        if (chatDirty) write({ done -> backend.writeChat(account, RemoteChat(chatJson, clearedAt), done) }) {
            base?.takeIf { it.uid == account }?.let { now ->
                base = now.copy(chat = current.chat, clearedAt = current.clearedAt).also(baseStore::save)
            }
        }
    }

    private fun write(send: ((Exception?) -> Unit) -> Unit, onRejected: () -> Unit) {
        val activeSession = sessionId
        val account = uid
        inFlight++
        status = SyncStatus.Pending
        send { error ->
            if (sessionId != activeSession || uid != account) return@send
            inFlight = (inFlight - 1).coerceAtLeast(0)
            if (error != null) onRejected()
            status = when {
                error != null -> SyncStatus.Failed(error.message ?: "Lỗi đồng bộ")
                inFlight == 0 -> SyncStatus.Synced(clock())
                else -> SyncStatus.Pending
            }
        }
    }

    internal fun onRemotePlanner(account: String, remote: Map<String, String>) {
        if (uid != account) return
        val current = base ?: return
        val local = SyncSections.sectionsOf(host.state, today())
        val take = mutableMapOf<String, String>()
        val agreed = current.sections.toMutableMap()
        remote.forEach { (key, raw) ->
            if (key !in SyncSections.KEYS) return@forEach
            val value = SyncSections.canonicalSection(key, raw) ?: return@forEach
            if (value == current.sections[key]) return@forEach
            agreed[key] = value
            // A section edited here and not yet sent wins: it is the newer change and goes up with the next flush.
            if (local[key] == current.sections[key] || current.sections[key] == null) take[key] = value
        }
        base = current.copy(sections = agreed).also(baseStore::save)
        if (take.isNotEmpty()) host.applyRemoteState(SyncSections.overlay(host.state, take, engine, today()))
        scheduleFlush(debounceMs)
        if (status !is SyncStatus.Pending) status = SyncStatus.Synced(clock())
    }

    internal fun onRemoteChat(account: String, remote: RemoteChat) {
        if (uid != account) return
        val current = base ?: return
        if (remote.messages == current.chat && remote.clearedAt <= current.clearedAt) return
        val clearedAt = maxOf(current.clearedAt, remote.clearedAt, localClearedAt)
        val merged = ChatSyncMerge.merge(host.chat, decodeChat(remote.messages), clearedAt)
        base = current.copy(chat = remote.messages, clearedAt = clearedAt).also(baseStore::save)
        if (merged != host.chat) host.applyRemoteChat(merged)
        if (ChatStore.encode(merged) != remote.messages) scheduleFlush(debounceMs)
    }

    private fun decodeChat(json: String): List<AssistantChatMessage> =
        runCatching { ChatStore.decode(json, engine.recipes.keys) }.getOrDefault(emptyList())

    /** Stops listening; the base is kept so signing in again to the same account merges instead of asking. */
    fun stop() {
        flushJob?.let { job -> job.cancel(); flush() }
        flushJob = null
        bindJob?.cancel(); bindJob = null
        retryListenJob?.cancel(); retryListenJob = null
        listener?.close(); listener = null
        sessionId++
        localClearedAt = 0L
        deferEmptyUpload = false
        deferredEmptyUid = null
        pendingRemote = null
        uid = null
        inFlight = 0
        status = SyncStatus.Off
    }

    /** Signing out of this device for good (wipe): forget what was agreed with the cloud. */
    fun forget() {
        stop()
        base = null
        baseStore.clear()
    }

    /** Deletes the account's cloud copy; only forgets the local base after the server delete succeeds. */
    suspend fun deleteCloud(account: String) {
        stop()
        backend.deleteAll(account)
        base = null
        baseStore.clear()
    }
}

/** Firestore implementation; the SDK's offline cache queues writes while the phone has no network. */
internal class FirestoreSyncBackend : SyncBackend {
    private val db: FirebaseFirestore get() = FirebaseFirestore.getInstance()
    private fun doc(uid: String, name: String) = db.collection("users").document(uid).collection("sync").document(name)

    override suspend fun fetch(uid: String): RemoteData {
        val planner = doc(uid, PLANNER).get(Source.SERVER).await()
        val chat = doc(uid, CHAT).get(Source.SERVER).await()
        return RemoteData(planner.sections(), chat.chat())
    }

    override fun listen(uid: String, onPlanner: (Map<String, String>) -> Unit, onChat: (RemoteChat) -> Unit,
                        onError: (Exception) -> Unit): AutoCloseable {
        val planner = doc(uid, PLANNER).addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
            if (error != null) { onError(error); return@addSnapshotListener }
            // Ignore local write echoes and offline cache-only snapshots so status never falsely flips to Synced.
            if (snapshot == null || snapshot.metadata.hasPendingWrites() || snapshot.metadata.isFromCache) return@addSnapshotListener
            snapshot.sections()?.let(onPlanner)
        }
        val chat = doc(uid, CHAT).addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
            if (error != null) { onError(error); return@addSnapshotListener }
            if (snapshot == null || snapshot.metadata.hasPendingWrites() || snapshot.metadata.isFromCache) return@addSnapshotListener
            snapshot.chat()?.let(onChat)
        }
        return AutoCloseable { planner.remove(); chat.remove() }
    }

    override fun writePlanner(uid: String, sections: Map<String, String>, onDone: (Exception?) -> Unit) {
        val data = HashMap<String, Any>(sections)
        data["updatedAt"] = FieldValue.serverTimestamp()
        data["schema"] = SyncSections.SCHEMA
        doc(uid, PLANNER).set(data, SetOptions.merge()).addOnCompleteListener { onDone(it.exception) }
    }

    override fun writeChat(uid: String, chat: RemoteChat, onDone: (Exception?) -> Unit) {
        doc(uid, CHAT).set(mapOf("messages" to chat.messages, "clearedAt" to chat.clearedAt,
            "updatedAt" to FieldValue.serverTimestamp(), "schema" to SyncSections.SCHEMA))
            .addOnCompleteListener { onDone(it.exception) }
    }

    override suspend fun deleteAll(uid: String) {
        doc(uid, PLANNER).delete().await()
        doc(uid, CHAT).delete().await()
    }

    private fun DocumentSnapshot.sections(): Map<String, String>? = if (!exists()) null else
        SyncSections.KEYS.mapNotNull { key -> (get(key) as? String)?.let { key to it } }.toMap()

    private fun DocumentSnapshot.chat(): RemoteChat? = if (!exists()) null else
        RemoteChat(getString("messages") ?: "[]", getLong("clearedAt") ?: 0L)

    companion object {
        private const val PLANNER = "planner"
        private const val CHAT = "chat"
        fun available(context: Context): Boolean =
            BuildConfig.FIREBASE_CONFIGURED && runCatching { FirebaseApp.getApps(context).isNotEmpty() }.getOrDefault(false)
    }
}

/** Encrypted on the device like the planner itself; writes run serially off the Main thread and never crash on Keystore errors. */
internal class PrefsSyncBaseStore(context: Context, private val cipher: StorageCipher = LocalCipher.default()) : SyncBaseStore {
    private val preferences = context.getSharedPreferences("bep_nha_sync", Context.MODE_PRIVATE)
    private val cacheLock = Any()
    private var cacheLoaded = false
    private var cached: SyncBase? = null

    override fun load(): SyncBase? = synchronized(cacheLock) {
        if (cacheLoaded) return cached
        val loaded = synchronized(preferences) {
            runCatching {
                val json = JSONObject(checkNotNull(preferences.getString(KEY, null)?.let(cipher::decrypt)))
                val sections = json.getJSONObject("sections").let { obj -> obj.keys().asSequence().associateWith { obj.getString(it) } }
                SyncBase(json.getString("uid"), sections, if (json.isNull("chat")) null else json.getString("chat"), json.optLong("cleared_at"))
            }.getOrNull()
        }
        cached = loaded
        cacheLoaded = true
        loaded
    }

    override fun save(base: SyncBase) {
        synchronized(cacheLock) {
            cached = base
            cacheLoaded = true
        }
        val payload = JSONObject().put("uid", base.uid).put("sections", JSONObject(base.sections))
            .put("chat", base.chat ?: JSONObject.NULL).put("cleared_at", base.clearedAt).toString()
        io.execute {
            synchronized(preferences) {
                runCatching {
                    preferences.edit().putString(KEY, cipher.encrypt(payload)).commit()
                }.onFailure {
                    if (BuildConfig.DEBUG) Log.w("BepNhaSync", "Could not persist sync base")
                }
            }
        }
    }

    override fun clear() {
        synchronized(cacheLock) {
            cached = null
            cacheLoaded = true
        }
        io.execute {
            synchronized(preferences) {
                runCatching { preferences.edit().clear().commit() }
            }
        }
    }

    private companion object {
        const val KEY = "base_enc"
        val io = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "bep-nha-sync-store").apply { isDaemon = true }
        }
    }
}

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
    addOnCompleteListener { task ->
        if (!continuation.isActive) return@addOnCompleteListener
        val error = task.exception
        if (error != null) continuation.resumeWithException(error) else continuation.resume(task.result)
    }
}
