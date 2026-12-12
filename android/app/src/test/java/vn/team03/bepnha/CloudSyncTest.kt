package vn.team03.bepnha

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalTime

@OptIn(ExperimentalCoroutinesApi::class)
class CloudSyncTest {
    private val engine = AssistantTestCatalog.engine
    private val day = AssistantTestCatalog.day
    private val recipeIds = engine.recipes.keys.sorted()

    private fun edited(): PlannerState = AssistantTestCatalog.state().copy(
        profile = FamilyProfile("Nhà Lan", 3, LocalTime.of(11, 0), LocalTime.of(19, 0), LocalTime.of(6, 0)),
        favorites = setOf(recipeIds[0], recipeIds[1]),
        diet = DietProfile(allergens = setOf("shrimp")),
        extras = mapOf(PlannerEngine.shopKey(day) to listOf(Ingredient("Sữa tươi", 1.0, "hộp", "Khác"))),
    )

    // ---- SyncSections ----

    @Test fun sectionsRoundTripAndDeviceFieldsStayLocal() {
        val source = edited()
        val sections = SyncSections.sectionsOf(source, day)
        val device = AssistantTestCatalog.state().copy(
            meal = Meal.BREAKFAST,
            timers = listOf(CookingTimer(7, 123L, "Luộc trứng", day, Meal.BREAKFAST)),
            security = SecuritySettings(appLockEnabled = true),
            account = AccountProfile(AuthMode.GOOGLE, "uid-1", "a@gmail.com", "A"),
        )
        val merged = SyncSections.overlay(device, sections, engine, day)

        assertEquals(sections, SyncSections.sectionsOf(merged, day))
        assertEquals(source.profile, merged.profile)
        assertEquals(source.favorites, merged.favorites)
        assertEquals(source.diet, merged.diet)
        assertEquals(Meal.BREAKFAST, merged.meal)
        assertEquals(device.timers, merged.timers)
        assertTrue(merged.security.appLockEnabled)
        assertEquals("uid-1", merged.account.uid)
    }

    @Test fun setSectionsCompareEqualWhateverTheOrder() {
        val a = edited().copy(favorites = linkedSetOf(recipeIds[0], recipeIds[1]))
        val b = edited().copy(favorites = linkedSetOf(recipeIds[1], recipeIds[0]))
        assertEquals(SyncSections.sectionsOf(a, day)["favorites"], SyncSections.sectionsOf(b, day)["favorites"])
    }

    @Test fun cloudSectionsAreCanonicalisedAndInvalidOnesIgnored() {
        val ours = SyncSections.sectionsOf(edited(), day)["favorites"]!!
        val reordered = "[\"${recipeIds[1]}\", \"${recipeIds[0]}\"]"
        assertEquals(ours, SyncSections.canonicalSection("favorites", reordered))
        assertNull(SyncSections.canonicalSection("favorites", "{not json"))
        val unchanged = AssistantTestCatalog.state()
        assertEquals(unchanged, SyncSections.overlay(unchanged, mapOf("security" to "{\"app_lock_enabled\":true}"), engine, day))
    }

    @Test fun oldHistoryIsNotUploaded() {
        val old = PlannerEngine.key(day.minusDays(40), Meal.DINNER)
        val recent = PlannerEngine.key(day.minusDays(10), Meal.DINNER)
        val ids = AssistantTestCatalog.state().plans.values.first { it.size == 3 }
        val state = AssistantTestCatalog.state().let { it.copy(plans = it.plans + (old to ids) + (recent to ids),
            done = mapOf(old to setOf("x"), recent to setOf("y")), reminders = setOf(old, recent)) }
        val pruned = SyncSections.pruned(state, day)
        assertFalse(old in pruned.plans); assertTrue(recent in pruned.plans)
        assertEquals(setOf(recent), pruned.done.keys)
        assertEquals(setOf(recent), pruned.reminders)
    }

    @Test fun freshInstallHasNoUserDataButEditsAndChatDo() {
        val fresh = PlannerState(date = day)
        assertFalse(SyncSections.hasUserData(fresh, emptyList()))
        assertTrue(SyncSections.hasUserData(AssistantTestCatalog.state(), emptyList()))
        assertTrue(SyncSections.hasUserData(edited(), emptyList()))
        assertTrue(SyncSections.hasUserData(fresh, listOf(AssistantChatMessage("user", "Tối nay ăn gì?", id = "m1", at = 5))))
        assertFalse(SyncSections.hasUserData(fresh, listOf(AssistantChatMessage("assistant", "Chào", id = "greeting-1", at = 5))))
    }

    // ---- ChatSyncMerge ----

    @Test fun chatMergeUnionsByIdAndDropsClearedMessages() {
        val a = AssistantChatMessage("user", "A", id = "a", at = 10)
        val b = AssistantChatMessage("assistant", "B", id = "b", at = 20)
        val c = AssistantChatMessage("user", "C", id = "c", at = 30)
        assertEquals(listOf(a, b, c), ChatSyncMerge.merge(listOf(a, c), listOf(b, c), clearedAt = 0))
        assertEquals(listOf(c), ChatSyncMerge.merge(listOf(a, c), listOf(b), clearedAt = 20))
        val many = (1..40).map { AssistantChatMessage("user", "m$it", id = "m$it", at = it.toLong()) }
        assertEquals(ChatStore.LIMIT, ChatSyncMerge.merge(many, emptyList(), 0).size)
    }

    // ---- SyncController ----

    private class FakeBackend(var remote: RemoteData? = RemoteData(null, null)) : SyncBackend {
        val plannerWrites = mutableListOf<Map<String, String>>()
        val chatWrites = mutableListOf<RemoteChat>()
        var onPlanner: ((Map<String, String>) -> Unit)? = null
        var onChat: ((RemoteChat) -> Unit)? = null
        var fetches = 0
        var rejectPlanner = false
        var failDelete = false
        var holdPlannerWrites = false
        val pendingPlannerCallbacks = mutableListOf<(Exception?) -> Unit>()
        override suspend fun fetch(uid: String): RemoteData { fetches++; return remote ?: throw java.io.IOException("offline") }
        override fun listen(uid: String, onPlanner: (Map<String, String>) -> Unit, onChat: (RemoteChat) -> Unit, onError: (Exception) -> Unit): AutoCloseable {
            this.onPlanner = onPlanner; this.onChat = onChat
            return AutoCloseable { this.onPlanner = null; this.onChat = null }
        }
        override fun writePlanner(uid: String, sections: Map<String, String>, onDone: (Exception?) -> Unit) {
            plannerWrites += sections
            if (holdPlannerWrites) {
                pendingPlannerCallbacks += onDone
            } else {
                onDone(if (rejectPlanner) IllegalStateException("PERMISSION_DENIED") else null)
            }
        }
        override fun writeChat(uid: String, chat: RemoteChat, onDone: (Exception?) -> Unit) { chatWrites += chat; onDone(null) }
        override suspend fun deleteAll(uid: String) {
            if (failDelete) throw java.io.IOException("offline")
            remote = RemoteData(null, null)
        }
    }

    private class MemoryStore : SyncBaseStore {
        var base: SyncBase? = null
        override fun load() = base
        override fun save(base: SyncBase) { this.base = base }
        override fun clear() { base = null }
    }

    private class FakeHost(override var state: PlannerState, override var chat: List<AssistantChatMessage> = emptyList()) : SyncController.Host {
        override var localUnreadable = false
        val statuses = mutableListOf<SyncStatus>()
        val outcomes = mutableListOf<FirstSyncOutcome>()
        override fun applyRemoteState(next: PlannerState) { state = next }
        override fun applyRemoteChat(messages: List<AssistantChatMessage>) { chat = messages }
        override fun onStatus(status: SyncStatus) { statuses += status }
        override fun onFirstSync(outcome: FirstSyncOutcome) { outcomes += outcome }
    }

    /** Own scope on the test scheduler: advanceUntilIdle runs it, and runTest does not wait for it at the end. */
    private fun TestScope.controller(backend: FakeBackend, host: FakeHost, store: SyncBaseStore = MemoryStore()) =
        SyncController(CoroutineScope(StandardTestDispatcher(testScheduler)), backend, store, engine, host,
            today = { day }, clock = { 1_000L })

    @Test fun emptyCloudGetsThisDevicesData() = runTest {
        val backend = FakeBackend()
        val host = FakeHost(edited())
        controller(backend, host).bind("uid-1")
        advanceUntilIdle()
        assertEquals(listOf(FirstSyncOutcome.UPLOADED), host.outcomes)
        assertEquals(SyncSections.sectionsOf(host.state, day), backend.plannerWrites.single())
        assertTrue(host.statuses.last() is SyncStatus.Synced)
    }

    @Test fun freshDeviceTakesTheCloudWithoutAsking() = runTest {
        val cloud = edited()
        val backend = FakeBackend(RemoteData(SyncSections.sectionsOf(cloud, day), RemoteChat(ChatStore.encode(
            listOf(AssistantChatMessage("user", "Món chay nào nhanh?", id = "c1", at = 50))), 0)))
        val host = FakeHost(PlannerState(date = day))
        controller(backend, host).bind("uid-1")
        advanceUntilIdle()
        assertEquals(listOf(FirstSyncOutcome.TOOK_CLOUD), host.outcomes)
        assertEquals(cloud.favorites, host.state.favorites)
        assertEquals(cloud.diet, host.state.diet)
        assertEquals(listOf("c1"), host.chat.map { it.id })
        assertTrue("taking the cloud must not echo it back", backend.plannerWrites.isEmpty())
    }

    @Test fun bothSidesWithDataAskAndEachAnswerWins() = runTest {
        val cloud = edited()
        val local = AssistantTestCatalog.state().copy(favorites = setOf(recipeIds[5]))
        val remote = RemoteData(SyncSections.sectionsOf(cloud, day), null)

        val keepCloud = FakeHost(local)
        val first = controller(FakeBackend(remote), keepCloud)
        first.bind("uid-1"); advanceUntilIdle()
        assertEquals(listOf(FirstSyncOutcome.NEEDS_CHOICE), keepCloud.outcomes)
        assertEquals(local.favorites, keepCloud.state.favorites)
        first.resolveChoice(useCloud = true); advanceUntilIdle()
        assertEquals(cloud.favorites, keepCloud.state.favorites)

        val uploadBackend = FakeBackend(remote)
        val keepLocal = FakeHost(local)
        val second = controller(uploadBackend, keepLocal)
        second.bind("uid-1"); advanceUntilIdle()
        second.resolveChoice(useCloud = false); advanceUntilIdle()
        assertEquals(local.favorites, keepLocal.state.favorites)
        val sent = uploadBackend.plannerWrites.single()
        assertEquals(SyncSections.sectionsOf(local, day)["favorites"], sent["favorites"])
        assertEquals(SyncSections.sectionsOf(local, day)["profile"], sent["profile"])
    }

    @Test fun offlineFirstSyncWaitsAndRetries() = runTest {
        val backend = FakeBackend(remote = null)
        val host = FakeHost(edited())
        controller(backend, host).bind("uid-1")
        runCurrent()
        assertEquals(SyncStatus.Waiting, host.statuses.last())
        backend.remote = RemoteData(null, null)
        advanceTimeBy(16_000); runCurrent()
        assertEquals(listOf(FirstSyncOutcome.UPLOADED), host.outcomes)
        assertTrue(backend.fetches >= 2)
    }

    @Test fun localEditsAreDebouncedAndOnlyChangedSectionsSent() = runTest {
        val backend = FakeBackend()
        val host = FakeHost(edited())
        val sync = controller(backend, host)
        sync.bind("uid-1"); advanceUntilIdle()
        backend.plannerWrites.clear()

        host.state = host.state.copy(favorites = host.state.favorites + recipeIds[7])
        sync.onLocalChange()
        host.state = host.state.copy(favorites = host.state.favorites + recipeIds[8])
        sync.onLocalChange()
        advanceUntilIdle()
        assertEquals(listOf(setOf("favorites")), backend.plannerWrites.map { it.keys })

        sync.onLocalChange(); advanceUntilIdle()
        assertEquals("nothing changed, nothing sent", 1, backend.plannerWrites.size)
    }

    @Test fun otherDevicesChangesApplyButUnsentLocalEditsWin() = runTest {
        val backend = FakeBackend()
        val host = FakeHost(edited())
        val sync = controller(backend, host)
        sync.bind("uid-1"); advanceUntilIdle()
        backend.plannerWrites.clear()

        val otherDevice = host.state.copy(favorites = setOf(recipeIds[9]), diet = DietProfile(allergens = setOf("peanut")))
        // This device edits its diet but has not flushed yet.
        host.state = host.state.copy(diet = DietProfile(allergens = setOf("egg")))
        backend.onPlanner!!(SyncSections.sectionsOf(otherDevice, day))
        assertEquals(setOf(recipeIds[9]), host.state.favorites)
        assertEquals(setOf("egg"), host.state.diet.allergens)

        advanceUntilIdle()
        assertEquals(setOf("diet"), backend.plannerWrites.single().keys)
    }

    @Test fun clearingChatReachesTheCloudAndRemoteClearsApplyHere() = runTest {
        val backend = FakeBackend()
        val old = AssistantChatMessage("user", "cũ", id = "old", at = 500)
        val host = FakeHost(edited(), chat = listOf(old))
        val sync = controller(backend, host)
        sync.bind("uid-1"); advanceUntilIdle()
        assertEquals(listOf("old"), ChatStore.decode(backend.chatWrites.last().messages, engine.recipes.keys).map { it.id })

        host.chat = emptyList(); sync.onChatCleared(); advanceUntilIdle()
        assertEquals(1_000L, backend.chatWrites.last().clearedAt)

        val fromOther = AssistantChatMessage("user", "mới", id = "new", at = 2_000)
        host.chat = listOf(old)
        backend.onChat!!(RemoteChat(ChatStore.encode(listOf(fromOther)), clearedAt = 1_500))
        assertEquals(listOf("new"), host.chat.map { it.id })
    }

    @Test fun rejectedWriteIsRetriedOnTheNextFlush() = runTest {
        val backend = FakeBackend()
        val host = FakeHost(edited())
        val sync = controller(backend, host)
        sync.bind("uid-1"); advanceUntilIdle()
        backend.plannerWrites.clear()

        backend.rejectPlanner = true
        host.state = host.state.copy(favorites = host.state.favorites + recipeIds[7])
        sync.onLocalChange(); advanceUntilIdle()
        assertTrue(sync.status is SyncStatus.Failed)

        backend.rejectPlanner = false
        sync.onLocalChange(); advanceUntilIdle()
        assertEquals(listOf(setOf("favorites"), setOf("favorites")), backend.plannerWrites.map { it.keys })
        assertTrue(sync.status is SyncStatus.Synced)
    }

    @Test fun restartWithStoredBaseMergesWithoutAsking() = runTest {
        val store = MemoryStore()
        val backend = FakeBackend()
        val host = FakeHost(edited())
        val sync = controller(backend, host, store)
        sync.bind("uid-1"); advanceUntilIdle()
        sync.stop()

        backend.remote = null // offline: a bound device must not need a server read to start
        val again = controller(backend, FakeHost(host.state), store)
        again.bind("uid-1"); advanceUntilIdle()
        assertNotNull(backend.onPlanner)
        assertEquals(1, backend.fetches)
    }

    @Test fun differentAccountIsTreatedAsFirstSync() = runTest {
        val store = MemoryStore()
        val backend = FakeBackend()
        val sync = controller(backend, FakeHost(edited()), store)
        sync.bind("uid-1"); advanceUntilIdle()
        sync.stop()
        sync.bind("uid-2"); advanceUntilIdle()
        assertEquals("uid-2", store.base?.uid)
        assertEquals(2, backend.fetches)
    }

    @Test fun unreadableLocalDataAlwaysTakesTheCloud() = runTest {
        val cloud = edited()
        val host = FakeHost(AssistantTestCatalog.state().copy(favorites = setOf(recipeIds[3]))).apply { localUnreadable = true }
        controller(FakeBackend(RemoteData(SyncSections.sectionsOf(cloud, day), null)), host).bind("uid-1")
        advanceUntilIdle()
        assertEquals(listOf(FirstSyncOutcome.TOOK_CLOUD), host.outcomes)
        assertEquals(cloud.favorites, host.state.favorites)
    }

    @Test fun deleteCloudForgetsTheBase() = runTest {
        val store = MemoryStore()
        val backend = FakeBackend()
        val sync = controller(backend, FakeHost(edited()), store)
        sync.bind("uid-1"); advanceUntilIdle()
        sync.deleteCloud("uid-1")
        assertNull(store.base)
        assertNull(sync.uid)
        assertTrue(backend.remote!!.isEmpty)
    }

    @Test fun clearingChatBeforeSignOutOrTakeCloudDoesNotWipeNextAccountsChat() = runTest {
        val backend = FakeBackend()
        val host = FakeHost(edited(), chat = listOf(AssistantChatMessage("user", "cũ", id = "old", at = 500)))
        val sync = controller(backend, host)
        sync.bind("uid-1"); advanceUntilIdle()

        host.chat = emptyList()
        sync.onChatCleared(); advanceUntilIdle()
        assertEquals(1_000L, backend.chatWrites.last().clearedAt)

        // Sign out and also simulate clearing while signed out; neither may leak into uid-2.
        sync.stop()
        sync.onChatCleared()
        backend.chatWrites.clear()

        val otherChat = listOf(AssistantChatMessage("user", "Hôm nay ăn gì?", id = "b1", at = 500))
        backend.remote = RemoteData(
            SyncSections.sectionsOf(edited(), day),
            RemoteChat(ChatStore.encode(otherChat), clearedAt = 0L),
        )
        host.state = PlannerState(date = day)
        host.chat = emptyList()
        sync.bind("uid-2"); advanceUntilIdle()

        assertEquals(listOf("b1"), host.chat.map { it.id })
        assertTrue("stale localClearedAt must not wipe uid-2 cloud chat", backend.chatWrites.isEmpty())
    }

    @Test fun failedDeleteCloudPreservesStoredBase() = runTest {
        val store = MemoryStore()
        val cloud = edited()
        val backend = FakeBackend(RemoteData(SyncSections.sectionsOf(cloud, day), null))
        val host = FakeHost(cloud)
        val sync = controller(backend, host, store)
        sync.bind("uid-1"); advanceUntilIdle()
        sync.resolveChoice(useCloud = true); advanceUntilIdle()
        assertNotNull(store.base)

        backend.failDelete = true
        val thrown = runCatching { sync.deleteCloud("uid-1") }.exceptionOrNull()
        assertNotNull(thrown)
        assertNotNull("failed delete must keep stored base", store.base)

        host.outcomes.clear()
        sync.bind("uid-1"); advanceUntilIdle()
        assertTrue("re-binding after failed delete must not trigger NEEDS_CHOICE", host.outcomes.isEmpty())
        assertNotNull(backend.onPlanner)
    }

    @Test fun lateWriteCallbackAfterStopDoesNotOverwriteOffStatus() = runTest {
        val backend = FakeBackend()
        val host = FakeHost(edited())
        val sync = controller(backend, host)
        sync.bind("uid-1"); advanceUntilIdle()

        backend.holdPlannerWrites = true
        host.state = host.state.copy(favorites = host.state.favorites + recipeIds[7])
        sync.onLocalChange()
        advanceUntilIdle()
        assertEquals(SyncStatus.Pending, sync.status)
        assertEquals(1, backend.pendingPlannerCallbacks.size)

        sync.stop()
        assertEquals(SyncStatus.Off, sync.status)

        // Late completion (or PERMISSION_DENIED after sign-out) must be ignored.
        backend.pendingPlannerCallbacks.single()(IllegalStateException("PERMISSION_DENIED"))
        assertEquals(SyncStatus.Off, sync.status)
    }

    @Test fun deferredWelcomeEmptyCloudDoesNotUploadUntilPromoted() = runTest {
        val store = MemoryStore()
        val backend = FakeBackend(RemoteData(null, null))
        val host = FakeHost(AssistantTestCatalog.state())
        val sync = controller(backend, host, store)

        // Welcome sign-in peeks at cloud without uploading default profile.
        sync.bind("uid-1", deferEmptyUpload = true); advanceUntilIdle()
        assertTrue(backend.plannerWrites.isEmpty())
        assertTrue(host.outcomes.isEmpty())
        assertNull(store.base)
        assertEquals(SyncStatus.Off, sync.status)

        // Cancelling Welcome leaves cloud untouched.
        sync.stop()
        assertTrue(backend.plannerWrites.isEmpty())

        // Signing in again and finishing Welcome promotes upload with the user's chosen profile.
        sync.bind("uid-1", deferEmptyUpload = true); advanceUntilIdle()
        assertTrue(backend.plannerWrites.isEmpty())
        host.state = edited()
        sync.bind("uid-1", deferEmptyUpload = false); advanceUntilIdle()
        assertEquals(listOf(FirstSyncOutcome.UPLOADED), host.outcomes)
        assertEquals(SyncSections.sectionsOf(host.state, day), backend.plannerWrites.single())
    }

    @Test fun deferredWelcomeWithExistingCloudTakesCloudImmediately() = runTest {
        val cloud = edited()
        val backend = FakeBackend(RemoteData(SyncSections.sectionsOf(cloud, day), null))
        val host = FakeHost(PlannerState(date = day))
        val sync = controller(backend, host)

        sync.bind("uid-1", deferEmptyUpload = true); advanceUntilIdle()
        assertEquals(listOf(FirstSyncOutcome.TOOK_CLOUD), host.outcomes)
        assertEquals(cloud.favorites, host.state.favorites)
        assertEquals(cloud.profile, host.state.profile)
    }

    @Test fun syncNowOnSecondAccountWhileWaitingDoesNotWritePreviousAccountsDiff() = runTest {
        val store = MemoryStore()
        val cloudA = edited()
        val backend = FakeBackend(RemoteData(SyncSections.sectionsOf(cloudA, day), null))
        val host = FakeHost(PlannerState(date = day))
        val sync = controller(backend, host, store)

        // Account A syncs and populates base in memory/store, then stops without forgetting.
        sync.bind("uid-a"); advanceUntilIdle()
        assertEquals(cloudA.favorites, host.state.favorites)
        sync.stop()
        backend.plannerWrites.clear()

        // Switch to Account B while offline so B enters Waiting with bindJob active.
        backend.remote = null
        sync.bind("uid-b")
        runCurrent()
        assertEquals(SyncStatus.Waiting, sync.status)
        assertNull(backend.onPlanner)

        // Tapping "Đồng bộ ngay" on B must NOT flush A's base diff into B or attach a listener.
        sync.syncNow("uid-b")
        runCurrent()
        assertTrue("syncNow on B must not write to B while fetch fails", backend.plannerWrites.isEmpty())
        assertNull("syncNow on B must not attach listener before first sync completes", backend.onPlanner)
        assertEquals(SyncStatus.Waiting, sync.status)
        sync.stop()
    }
}
