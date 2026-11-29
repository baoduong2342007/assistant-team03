package vn.team03.bepnha

import android.content.Intent
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Opening the app from a reminder is handled once, not again on every rotation. */
@RunWith(AndroidJUnit4::class)
class NotificationLaunchTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before fun reset() {
        context.getSharedPreferences("bep_nha_planner_v2", 0).edit().clear().commit()
        context.getSharedPreferences(PlannerStorage.WELCOME_PREFS, 0).edit().putBoolean("seen", true).commit()
        context.getSharedPreferences("bep_nha_chat", 0).edit().clear().commit()
        ReminderStore.synchronize(context, "[]")
    }
    @After fun close() { if (::scenario.isInitialized) scenario.close() }

    private fun vm(): PlannerViewModel {
        lateinit var vm: PlannerViewModel
        scenario.onActivity { vm = ViewModelProvider(it)[PlannerViewModel::class.java] }
        return vm
    }
    private fun waitFor(condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 5000
        while (!condition()) {
            assertTrue("timed out", System.currentTimeMillis() < end)
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            Thread.sleep(50)
        }
    }

    @Test fun rotatingAfterOpeningFromAReminderKeepsTheChatAndItsPendingAnswer() {
        val today = PlannerEngine.today()
        scenario = ActivityScenario.launch(Intent(context, MainActivity::class.java)
            .putExtra("date", today.toString()).putExtra("meal", Meal.DINNER.value).putExtra("screen", "cook"))
        assertEquals("the reminder is handled on launch", Screen.COOK, vm().screen)

        val release = CountDownLatch(1)
        scenario.onActivity {
            val planner = ViewModelProvider(it)[PlannerViewModel::class.java]
            planner.navigate(Screen.PLAN)
            planner.assistantTransport = { _, _, _ ->
                release.await(10, TimeUnit.SECONDS)
                AssistantReply("Món canh nấu sau cùng.", emptyList())
            }
            planner.openAssistant()
            planner.askAssistant("Nấu món nào trước?")
        }
        scenario.recreate()
        scenario.onActivity {
            val planner = ViewModelProvider(it)[PlannerViewModel::class.java]
            assertTrue("chat stays open", planner.assistantVisible)
            assertTrue("the question is still being answered", planner.assistantBusy)
            assertEquals(Screen.PLAN, planner.screen)
            assertNull(planner.assistantError)
        }
        release.countDown()
        waitFor { vm().assistantHistory.any { it.text == "Món canh nấu sau cùng." } }
        assertTrue(vm().assistantVisible)
    }

    @Test fun aNewReminderTapWhileOpenStillOpensItsScreen() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity { ViewModelProvider(it)[PlannerViewModel::class.java].openAssistant() }
        // MainActivity is singleTop: a reminder tapped while it is open arrives through onNewIntent.
        // Built from the scenario's own intent (extras aside) so ActivityScenario still recognises the activity.
        scenario.onActivity {
            InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, Intent(it.intent)
                .putExtra("date", PlannerEngine.today().toString()).putExtra("meal", Meal.DINNER.value).putExtra("screen", "shopping"))
        }
        waitFor { vm().screen == Screen.SHOPPING }
        assertFalse(vm().assistantVisible)
    }
}
