package vn.team03.bepnha

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * How long the chat assistant takes per question, against the real model. Opt in — it uses quota:
 *
 *   adb shell am instrument -w -e class vn.team03.bepnha.AssistantLatencyBenchmark -e latencyBench true \
 *     [-e benchPauseMs 12000] vn.team03.bepnha.test/androidx.test.runner.AndroidJUnitRunner
 *
 * Uses the same provider setup as the app (catalog embedded in the system instruction). Each question records
 * the total time, the time until the first streamed words appear, and every model call. The report is written
 * to the app's files dir as latency-bench.json and logged under BepNhaBench.
 */
@RunWith(AndroidJUnit4::class)
class AssistantLatencyBenchmark {
    private class Question(val group: String, val text: String)

    private val questions = listOf(
        Question("greet", "Chào bạn"),
        Question("greet", "Cảm ơn nhé"),
        Question("read", "Tối nay ăn gì?"),
        Question("read", "Đi chợ cần mua gì cho bữa tối nay?"),
        Question("read", "Món canh tối mai nấu mất bao lâu?"),
        Question("swap", "Tối mai nấu canh chua cá nhé"),
        Question("swap", "Đổi món rau tối nay sang món khác"),
        Question("nutrition", "Bữa tối nay khoảng bao nhiêu calo?"),
        Question("nutrition", "Thịt kho trứng có nhiều đạm không?"),
        Question("app", "Hẹn giờ 10 phút luộc rau giúp mình"),
    )

    /** Wraps the real provider and times every model call of a turn. */
    private class TimedProvider(private val inner: FirebaseAssistantProvider) : AssistantProvider {
        val callsMs = mutableListOf<Long>()
        val tools = mutableListOf<String>()
        override val embedsCatalog: Boolean get() = inner.embedsCatalog
        override fun open(payload: JSONObject): AssistantSession = open(payload) {}
        override fun open(payload: JSONObject, onProgress: (AssistantProgress) -> Unit): AssistantSession {
            val session = inner.open(payload, onProgress)
            return AssistantSession { results ->
                val started = SystemClock.elapsedRealtime()
                val reply = session.send(results)
                callsMs += SystemClock.elapsedRealtime() - started
                tools += reply.calls.map { it.name }
                reply
            }
        }
        fun reset() { callsMs.clear(); tools.clear() }
    }

    @Test fun measureChatLatency(): Unit = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("latencyBench") == "true")
        assertTrue("Supply team google-services.json before measuring", BuildConfig.FIREBASE_CONFIGURED)
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val engine = RecipeRepository(app).engine
        val firebase = FirebaseAssistantProvider(app, AgentTools.compactCatalog(engine))
        val provider = TimedProvider(firebase)
        val service = AssistantService(engine, provider)
        // The free tier allows 15 model calls a minute and one question may take up to 4.
        val pause = args.getString("benchPauseMs")?.toLongOrNull() ?: 12_000L
        val today = PlannerEngine.today()
        val state = engine.ensureWeek(PlannerState(date = today), today)
        val context = AssistantGateway.snapshot(engine, state, today, Screen.TODAY, null)
        val report = JSONArray()
        // Like the app, which warms up when the chat opens; the user then needs a few seconds to type.
        if (args.getString("benchWarmUp") != "false") {
            firebase.warmUp()
            delay(3_000)
        }
        for ((i, question) in questions.withIndex()) {
            if (i > 0) delay(pause)
            provider.reset()
            val started = SystemClock.elapsedRealtime()
            var firstTextMs: Long? = null
            val entry = JSONObject().put("group", question.group).put("question", question.text).put("cold", i == 0)
            try {
                val reply = service.ask(question.text, emptyList(), context, state, onProgress = { progress ->
                    if (firstTextMs == null && progress is AssistantProgress.StreamingText && progress.text.isNotBlank()) {
                        firstTextMs = SystemClock.elapsedRealtime() - started
                    }
                })
                val total = SystemClock.elapsedRealtime() - started
                entry.put("total_ms", total).put("first_text_ms", firstTextMs ?: JSONObject.NULL)
                    .put("model_calls", provider.callsMs.size).put("calls_ms", JSONArray(provider.callsMs))
                    .put("other_ms", total - provider.callsMs.sum()).put("tools", JSONArray(provider.tools))
                    .put("source", reply.source.name).put("notice", reply.notice ?: JSONObject.NULL)
                if (reply.notice == AssistantFailureKind.QUOTA.explanation) { report.put(entry); break }
            } catch (e: AssistantFailure) {
                entry.put("error", e.kind.name).put("total_ms", SystemClock.elapsedRealtime() - started)
            }
            report.put(entry)
            Log.i("BepNhaBench", entry.toString())
        }
        File(app.filesDir, "latency-bench.json").writeText(report.toString(2))
        Log.i("BepNhaBench", "Report: ${report.length()} questions")
    }
}
