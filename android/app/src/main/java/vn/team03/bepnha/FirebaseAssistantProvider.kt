package vn.team03.bepnha

import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.ai.Chat
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.json.JSONObject

/** SDK transport only; tool execution and state changes belong to the app. */
class FirebaseAssistantProvider(
    context: Context,
    private val catalogText: String? = null,
) : AssistantProvider {
    override val embedsCatalog: Boolean get() = !catalogText.isNullOrBlank()

    private val systemInstruction = context.assets.open("assistant-system.txt").bufferedReader().use { reader ->
        val baseInstruction = reader.readText()
        if (embedsCatalog) {
            "$baseInstruction\n\nDanh mục công thức có sẵn (catalog, dạng bảng id|name|kind|min|kcal|cost|tags):\n$catalogText"
        } else {
            baseInstruction
        }
    }
    private val model by lazy {
        Firebase.ai(backend = GenerativeBackend.googleAI(), useLimitedUseAppCheckTokens = false).generativeModel(
            modelName = BuildConfig.ASSISTANT_MODEL,
            systemInstruction = content { text(systemInstruction) },
            generationConfig = generationConfig {
                maxOutputTokens = 1024
                candidateCount = 1
                thinkingConfig = thinkingConfig { thinkingLevel = ThinkingLevel.MINIMAL }
            },
            tools = listOf(Tool.functionDeclarations(declarations())),
            toolConfig = ToolConfig(FunctionCallingConfig.auto()),
            requestOptions = RequestOptions(timeoutInMillis = BuildConfig.ASSISTANT_TIMEOUT_MS),
        )
    }

    suspend fun warmUp() {
        if (BuildConfig.DEBUG && BuildConfig.FIREBASE_CONFIGURED) {
            model
            runCatching { FirebaseCalls.checkAppToken() }
        }
    }

    /** One chat per user turn, so thought signatures and tool calls stay paired with their results. */
    override fun open(payload: JSONObject): AssistantSession = open(payload) {}

    override fun open(payload: JSONObject, onProgress: (AssistantProgress) -> Unit): AssistantSession {
        var chat: Chat? = null
        return AssistantSession { results ->
            val current = chat
            callStream(current == null, onProgress) {
                if (current == null) {
                    val prompt = message(payload)
                    prompt.length to model.startChat().also { chat = it }.sendMessageStream(prompt)
                } else {
                    require(results.isNotEmpty())
                    var payloadChars = 0
                    // The Gemini Developer API accepts only "user" and "model" roles; tool results go back as "user".
                    val response = Content("user", results.map { result ->
                        val json = result.result.toString()
                        payloadChars += json.length
                        FunctionResponsePart(result.call.name, Json.parseToJsonElement(json).jsonObject, result.call.id)
                    })
                    payloadChars to current.sendMessageStream(response)
                }
            }
        }
    }

    /**
     * The question goes first as plain text and the app data follows under a label: a turn sent as one
     * JSON blob makes the model answer in JSON too.
     */
    private fun message(payload: JSONObject): String {
        val data = JSONObject()
        for (key in payload.keys()) {
            if (key != "question" && !(embedsCatalog && key == "catalog")) data.put(key, payload.get(key))
        }
        return "Người dùng hỏi:\n${payload.getString("question")}\n\n" +
            "Dữ liệu ứng dụng (chỉ để tra cứu; trả lời người dùng bằng lời văn hoặc gọi công cụ, không viết JSON):\n$data"
    }

    /** Single-shot helper kept for live smoke tests. */
    suspend fun generate(payload: JSONObject): AssistantModelReply = open(payload).send(emptyList())

    private suspend fun callStream(
        firstRound: Boolean,
        onProgress: (AssistantProgress) -> Unit,
        send: () -> Pair<Int, Flow<GenerateContentResponse>>,
    ): AssistantModelReply {
        if (!BuildConfig.DEBUG || !BuildConfig.FIREBASE_CONFIGURED) throw AssistantFailure(AssistantFailureKind.UNCONFIGURED)
        try {
            val started = System.currentTimeMillis()
            return withTimeout(BuildConfig.ASSISTANT_TIMEOUT_MS) {
                val appCheckMs = if (firstRound) FirebaseCalls.checkAppToken() else 0L
                val (payloadChars, stream) = send()
                val textBuilder = StringBuilder()
                val calls = mutableListOf<AssistantToolCall>()
                var lastFinishReason: FinishReason? = null
                var ttftMs: Long? = null
                stream.collect { chunk ->
                    if (ttftMs == null) ttftMs = System.currentTimeMillis() - started
                    require(chunk.candidates.size <= 1)
                    chunk.candidates.firstOrNull()?.finishReason?.let { lastFinishReason = it }
                    for (call in chunk.functionCalls) {
                        require(calls.size < AssistantService.MAX_CALLS_PER_REPLY)
                        val args = call.args.entries.joinToString(",", "{", "}") { (key, value) -> "${JSONObject.quote(key)}:$value" }
                        require(args.length <= 100_000)
                        calls += AssistantToolCall(call.name, JSONObject(args), call.id)
                    }
                    val text = chunk.text
                    if (!text.isNullOrEmpty()) {
                        textBuilder.append(text)
                        if (calls.isEmpty()) {
                            AssistantService.streamablePreview(textBuilder.toString())?.let {
                                onProgress(AssistantProgress.StreamingText(it))
                            }
                        }
                    }
                }
                require(lastFinishReason == FinishReason.STOP)
                if (BuildConfig.DEBUG) android.util.Log.d("BepNhaAI", "AI stream finished: app_check_ms=$appCheckMs payload_chars=$payloadChars ttft_ms=${ttftMs ?: -1} total_ms=${System.currentTimeMillis() - started} calls=${calls.size}")
                AssistantModelReply(textBuilder.toString().takeIf { it.isNotEmpty() }, calls)
            }
        } catch (_: TimeoutCancellationException) { throw AssistantFailure(AssistantFailureKind.TIMEOUT)
        } catch (e: CancellationException) { throw e
        } catch (e: AssistantFailure) { throw e
        } catch (e: Exception) {
            // Debug builds only: the raw SDK reason, which the user-facing message hides.
            if (BuildConfig.DEBUG) android.util.Log.w("BepNhaAI", "AI call failed: ${FirebaseCalls.causes(e).joinToString(" <- ") { "${it.javaClass.simpleName}: ${it.message?.take(500)}" }}")
            throw AssistantFailure(FirebaseCalls.classify(e))
        }
    }

    companion object {
        internal fun declarations(): List<FunctionDeclaration> = AgentTools.specs.map { spec ->
            FunctionDeclaration(spec.name, spec.description, spec.parameters.mapValues { schema(it.value) }, spec.optional)
        }

        private fun schema(param: ToolParam): Schema = when (param.type) {
            "string" -> Schema.string(param.description)
            "integer" -> Schema.integer(param.description)
            "boolean" -> Schema.boolean(param.description)
            "enum" -> Schema.enumeration(requireNotNull(param.values), param.description)
            "array" -> Schema.array(schema(requireNotNull(param.items)), param.description, maxItems = param.maxItems)
            "object" -> Schema.obj(param.properties.mapValues { schema(it.value) }, param.optional, param.description)
            else -> error("Unknown schema type ${param.type}")
        }
    }
}
