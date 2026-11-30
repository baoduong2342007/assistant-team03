package vn.team03.bepnha

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Model text that is really data: a JSON object/array or a ``` code block, e.g. a tool call the model
 * wrote out instead of calling. Such text must never reach a chat bubble or be sent back as history.
 */
internal data class StructuredText(
    /** A readable sentence recovered from the data ("reply"/"text"/"message", or prose around a code block). */
    val reply: String?,
    /** An "actions" array, to be validated exactly like a propose_actions call. */
    val actions: JSONArray?,
)

internal object ModelText {
    private val fence = Regex("""```[A-Za-z]*[ \t]*\r?\n?(.*?)(?:```|$)""", RegexOption.DOT_MATCHES_ALL)
    private val replyKeys = listOf("reply", "text", "message", "answer")

    /** Null when [text] is ordinary prose. */
    fun structured(text: String): StructuredText? {
        val trimmed = text.trim()
        val blocks = fence.findAll(trimmed).toList()
        if (blocks.isNotEmpty()) {
            val prose = fence.replace(trimmed, " ").replace(Regex("""\s+"""), " ").trim().trimEnd(':').trim()
            val data = blocks.firstNotNullOfOrNull { parse(it.groupValues[1].trim()) }
            return StructuredText(reply(data) ?: prose.takeIf { it.isNotEmpty() }, actions(data))
        }
        // "{tên món}" or "[Mẹo] ..." in a normal sentence is not data, even though org.json would read it.
        if (!dataStart.containsMatchIn(trimmed)) return null
        val data = parse(trimmed)
        return StructuredText(reply(data), actions(data))
    }

    private val dataStart = Regex("""^(?:\{\s*["}]|\[\s*[{\["\]])""")

    /** What may be shown or sent as history for a stored message; null drops it. */
    fun readable(text: String): String? {
        val data = structured(text) ?: return text
        return data.reply
    }

    /** A whole JSON object/array starting like real JSON, else null. */
    private fun parse(text: String): Any? = runCatching {
        if (!dataStart.containsMatchIn(text)) return null
        val tokens = JSONTokener(text)
        val value = tokens.nextValue()
        value.takeIf { (it is JSONObject || it is JSONArray) && tokens.nextClean() == 0.toChar() }
    }.getOrNull()

    private fun reply(data: Any?): String? = (data as? JSONObject)?.let { json ->
        replyKeys.firstNotNullOfOrNull { key -> (json.opt(key) as? String)?.trim()?.takeIf { it.isNotEmpty() && structured(it) == null } }
    }

    private fun actions(data: Any?): JSONArray? = (data as? JSONObject)?.optJSONArray("actions")?.takeIf { it.length() > 0 }
}
