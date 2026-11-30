package vn.team03.bepnha

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Model text that is really data: a JSON object/array or a ``` code block, e.g. a tool call the model
 * wrote out instead of calling. Such text must never reach a chat bubble or be sent back as history.
 */
internal data class StructuredText(
    /** A readable sentence recovered from the data ("reply"/"text"/"message", or prose around the data). */
    val reply: String?,
    /** An "actions" array, to be validated exactly like a propose_actions call. */
    val actions: JSONArray?,
)

internal object ModelText {
    /** A ``` block with any language tag (json, json5, c++, objective-c...); an unclosed block runs to the end. */
    private val fence = Regex("""```[\w+.-]*[ \t]*\r?\n?(.*?)(?:```|$)""", RegexOption.DOT_MATCHES_ALL)
    /** Where real JSON starts: {" {} [{ [[ [" []. "{tên món}" or "[Mẹo] ..." in a sentence is not data. */
    private val dataStart = Regex("""\{\s*["}]|\[\s*[{\["\]]""")
    private val replyKeys = listOf("reply", "text", "message", "answer")

    /** Null when [text] is ordinary prose. */
    fun structured(text: String): StructuredText? {
        val trimmed = text.trim()
        val blocks = fence.findAll(trimmed).toList()
        if (blocks.isEmpty()) return bare(trimmed)
        val data = blocks.firstNotNullOfOrNull { parse(it.groupValues[1].trim()) }
        // Prose around a code block may itself hold bare JSON.
        val outside = fence.replace(trimmed, "\n")
        val around = bare(outside)
        val prose = if (around != null) around.reply else clean(outside)
        return StructuredText(reply(data) ?: prose, actions(data) ?: around?.actions)
    }

    /** What may be shown or sent as history for a stored message; null drops it. */
    fun readable(text: String): String? {
        val data = structured(text) ?: return text
        return data.reply
    }

    /**
     * JSON written without a code block, anywhere in the text ("Dạ đây ạ: {"reply": ...}"). Each JSON span is cut
     * out; an unterminated one runs to the end. Null when there is none.
     */
    private fun bare(text: String): StructuredText? {
        val prose = StringBuilder()
        var first: Any? = null
        var found = false
        var kept = 0
        var i = 0
        while (i < text.length) {
            if (dataStart.matchesAt(text, i)) {
                val end = spanEnd(text, i)
                val value = if (end < 0) null else parse(text.substring(i, end))
                if (end < 0 || value != null) {
                    prose.append(text, kept, i)
                    found = true
                    if (first == null) first = value
                    kept = if (end < 0) text.length else end
                    i = kept
                    continue
                }
            }
            i++
        }
        if (!found) return null
        prose.append(text, kept, text.length)
        return StructuredText(reply(first) ?: clean(prose.toString()), actions(first))
    }

    /** Index just past the bracket that closes the one at [start], or -1 when the text ends first. */
    private fun spanEnd(text: String, start: Int): Int {
        var depth = 0
        var inString = false
        var escaped = false
        for (j in start until text.length) {
            val c = text[j]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                continue
            }
            when (c) {
                '"' -> inString = true
                '{', '[' -> depth++
                '}', ']' -> if (--depth == 0) return j + 1
            }
        }
        return -1
    }

    /** A whole JSON object/array starting like real JSON, else null. */
    private fun parse(text: String): Any? = runCatching {
        if (!dataStart.matchesAt(text, 0)) return null
        val tokens = JSONTokener(text)
        val value = tokens.nextValue()
        value.takeIf { (it is JSONObject || it is JSONArray) && tokens.nextClean() == 0.toChar() }
    }.getOrNull()

    private fun clean(prose: String): String? =
        prose.replace(Regex("""\s+"""), " ").trim().trimEnd(':').trim().takeIf { it.any(Char::isLetterOrDigit) }

    private fun reply(data: Any?): String? = (data as? JSONObject)?.let { json ->
        replyKeys.firstNotNullOfOrNull { key -> (json.opt(key) as? String)?.trim()?.takeIf { it.isNotEmpty() && structured(it) == null } }
    }

    private fun actions(data: Any?): JSONArray? = (data as? JSONObject)?.optJSONArray("actions")?.takeIf { it.length() > 0 }
}
