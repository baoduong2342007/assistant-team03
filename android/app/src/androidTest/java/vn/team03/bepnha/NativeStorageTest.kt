package vn.team03.bepnha

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalTime

@RunWith(AndroidJUnit4::class)
class NativeStorageTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun nativeStorageRoundTripsFamilyPlanAndShoppingProgress() {
        val engine = RecipeRepository(context).engine
        val storage = PlannerStorage(context, engine)
        val initial = engine.ensureWeek(PlannerState(date = PlannerEngine.today()), PlannerEngine.today())
        val saved = engine.swap(initial, 0, "tofu").copy(profile = FamilyProfile("Nhà thử nghiệm", 6, dinner = LocalTime.of(19, 0)),
            checked = mapOf(PlannerEngine.shopKey(initial.date) to setOf("Gạo|g")), favorites = setOf("tofu"),
            timers = listOf(CookingTimer(3, System.currentTimeMillis() + 600_000L, "Nấu canh", initial.date, Meal.DINNER)),
            shopMeals = setOf(Meal.LUNCH, Meal.DINNER),
            security = SecuritySettings(cloudAiEnabled = false, piiRedactionEnabled = false,
                appLockEnabled = true, screenProtectionEnabled = true))
        storage.save(saved)
        val loaded = storage.load(PlannerEngine.today())
        assertEquals(saved, loaded)
        context.getSharedPreferences("bep_nha_planner_v2", 0).edit().clear().commit()
    }

    @Test fun loadingTheLegacyTimerAlsoAddsBreakfastWithoutChangingDinner() {
        val engine = RecipeRepository(context).engine
        val today = PlannerEngine.today()
        val dinner = PlannerEngine.key(today, Meal.DINNER)
        val preferences = context.getSharedPreferences("bep_nha_planner_v2", 0)
        val now = System.currentTimeMillis()
        try {
            val legacy = JSONObject()
                .put("date", today.toString())
                .put("meal", "dinner")
                .put("plans", JSONObject().put(dinner, org.json.JSONArray(listOf("tofu", "soup", "greens"))))
                .put("timer", JSONObject().put("end", now + 300_000).put("label", "Canh")
                    .put("date", today.toString()).put("meal", "dinner"))
            assertTrue(preferences.edit().putString("state", legacy.toString()).commit())
            val state = PlannerStorage(context, engine).load(today)
            assertEquals("tofu", engine.menu(state, today, Meal.DINNER).first().id)
            assertEquals(RecipeKind.BREAKFAST, engine.menu(state, today, Meal.BREAKFAST).single().kind)
            assertEquals("Canh", state.timers.single().label)
            assertEquals(Meal.DINNER, state.timers.single().meal)
            assertEquals(SecuritySettings(), state.security)
            assertFalse(preferences.contains("state"))
            assertTrue(preferences.contains("state_enc"))
        } finally {
            preferences.edit().clear().commit()
        }
    }

    @Test fun disablingAReminderRemovesTheAndroidPendingIntent() {
        val key = "meal:${PlannerEngine.today()}|dinner"
        val alarm = NativeAlarm(key, System.currentTimeMillis() + 3_600_000L, "Nhắc thử", "Dữ liệu kiểm thử", PlannerEngine.today(), Meal.DINNER)
        val intent = Intent(context, ReminderReceiver::class.java).setData(Uri.Builder().scheme("bepnha").authority("alarm").appendPath(key).build())
        try {
            ReminderStore.synchronize(context, PlannerStorage.alarmJson(listOf(alarm)))
            assertNotNull(PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE))
            ReminderStore.synchronize(context, "[]")
            assertNull(PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE))
        } finally { ReminderStore.synchronize(context, "[]") }
    }

    @Test fun geminiVoiceIsSavedAndOlderDataGetsTheDefault() {
        val engine = RecipeRepository(context).engine
        val storage = PlannerStorage(context, engine)
        val preferences = context.getSharedPreferences("bep_nha_planner_v2", 0)
        val today = PlannerEngine.today()
        try {
            val initial = engine.ensureWeek(PlannerState(date = today), today)
            val saved = initial.copy(voice = VoiceSettings("bác", readAloud = false, rate = 0.7f, liveVoice = "Puck"))
            storage.save(saved)
            assertEquals(saved.voice, storage.load(today).voice)

            val legacyVoice = JSONObject()
                .put("address_as", "bác")
                .put("read_aloud", false)
                .put("rate", 0.7)
            val legacyState = JSONObject().put("date", today.toString()).put("voice", legacyVoice)
            assertTrue(preferences.edit().remove("state_enc").putString("state", legacyState.toString()).commit())
            val defaultVoice = VoiceSettings("bác", false, 0.7f, VoiceSettings.DEFAULT_LIVE_VOICE)
            assertEquals(defaultVoice, storage.load(today).voice)
            assertFalse(preferences.contains("state"))
            assertTrue(preferences.getString("state_enc", "").orEmpty().startsWith("enc:v1:"))
            assertEquals(defaultVoice, storage.load(today).voice)

            legacyVoice.put("live_voice", "Nobody")
            assertTrue(preferences.edit().remove("state_enc").putString("state", legacyState.toString()).commit())
            assertEquals(defaultVoice, storage.load(today).voice)
        } finally {
            preferences.edit().clear().commit()
        }
    }

    @Test fun savingPlannerAndChatReplacesLegacyPlaintextWithEncryptedValues() {
        val engine = RecipeRepository(context).engine
        val storage = PlannerStorage(context, engine)
        val chatStore = ChatStore(context)
        val prefs = context.getSharedPreferences("bep_nha_planner_v2", 0)
        val chatPrefs = context.getSharedPreferences("bep_nha_chat", 0)
        val today = PlannerEngine.today()
        val familyName = "Nhà thử mã hóa"
        val allergen = "peanut"
        val messages = listOf(AssistantChatMessage("user", "Gia đình mình bị dị ứng đậu phộng"))
        val state = PlannerState(
            date = today, profile = FamilyProfile(name = familyName), diet = DietProfile(allergens = setOf(allergen)),
        )
        try {
            val legacyState = JSONObject()
                .put("profile", JSONObject().put("name", familyName))
                .put("diet", dietJson(state.diet))
            assertTrue(prefs.edit().putString("state", legacyState.toString()).commit())
            assertTrue(chatPrefs.edit().putString("messages", ChatStore.encode(messages)).commit())

            storage.save(state)
            chatStore.save(messages)

            assertFalse(prefs.contains("state"))
            assertFalse(chatPrefs.contains("messages"))
            val encryptedState = prefs.getString("state_enc", "").orEmpty()
            val encryptedMessages = chatPrefs.getString("messages_enc", "").orEmpty()
            assertTrue(encryptedState.startsWith("enc:v1:"))
            assertTrue(encryptedMessages.startsWith("enc:v1:"))
            assertFalse(encryptedState.contains(familyName))
            assertFalse(encryptedState.contains(allergen))
            assertFalse(encryptedMessages.contains(messages.single().text))

            val loaded = storage.load(today)
            assertEquals(familyName, loaded.profile.name)
            assertEquals(setOf(allergen), loaded.diet.allergens)
            assertEquals(messages, chatStore.load(emptySet()))
        } finally {
            prefs.edit().clear().commit()
            chatPrefs.edit().clear().commit()
        }
    }
}
