package vn.team03.bepnha

import org.json.JSONArray
import org.json.JSONObject

object PrivacyRedactor {
    private const val EMAIL = "[email đã ẩn]"
    private const val PHONE = "[SĐT đã ẩn]"
    private const val IDENTIFIER = "[mã định danh đã ẩn]"
    private const val ID_LABEL = """(?:cccd|cmnd|stk|số\h+tài\h+khoản|so\h+tai\h+khoan|số\h+thẻ|so\h+the)"""
    private const val GROUP_SEPARATOR = """(?:\h+|\h*-\h*|\.)"""
    private val emails = Regex("""(?i)[a-z0-9.!#$%&'*+/=?^_`{|}~-]+@[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)+""")
    private val cookingNumbers = Regex(
        """(?<![\p{L}\p{N}])(?:[0-9]{4}-[0-9]{2}-[0-9]{2}|[0-9]{1,2}:[0-9]{2}(?::[0-9]{2})?|[0-9]+(?:[.,][0-9]+)*\h*(?:đồng|dong|vnđ|vnd|₫|đ|kg|mg|g|ml|l|quả|trái|phút|giờ))(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE,
    )
    private val precedingIdLabel = Regex(
        """(?<![\p{L}\p{N}])$ID_LABEL(?![\p{L}])(?:\h+của\h+(?:tôi|mình|bạn|em|anh|chị))?(?:\h+là)?\h*[:=#]?\h*$""",
        RegexOption.IGNORE_CASE,
    )
    private val followingIdLabel = Regex(
        """^\h+(?:là\h+)?$ID_LABEL(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE,
    )
    private val numbers = Regex("""(?<![\p{L}\p{N}])\+?(?:[0-9]{9,}|[0-9]{1,8}(?:$GROUP_SEPARATOR[0-9]{1,8}(?![0-9])){0,18})(?![\p{L}\p{N}])""")
    private val phonePrefixes = listOf("03", "05", "07", "08", "09", "84")

    fun redact(text: String): String {
        val withoutEmails = emails.replace(text, EMAIL)
        return buildString {
            var start = 0
            for (match in cookingNumbers.findAll(withoutEmails)) {
                append(redactNumbers(withoutEmails.substring(start, match.range.first)))
                append(match.value)
                start = match.range.last + 1
            }
            append(redactNumbers(withoutEmails.substring(start)))
        }
    }

    private fun redactNumbers(text: String): String = numbers.replace(text) { match ->
        val digits = match.value.filter { it in '0'..'9' }
        val isPhone = if (match.value.startsWith('+')) digits.startsWith("84") else phonePrefixes.any(digits::startsWith)
        when {
            digits.length in 12..19 -> IDENTIFIER
            digits.length == 9 && (precedingIdLabel.containsMatchIn(text.substring(0, match.range.first)) ||
                followingIdLabel.containsMatchIn(text.substring(match.range.last + 1))) -> IDENTIFIER
            digits.length in 9..11 && isPhone -> PHONE
            else -> match.value
        }
    }

    fun redactSnapshot(context: JSONObject): JSONObject = JSONObject(context.toString()).apply {
        optJSONObject("profile")?.remove("name")
        redactField("address_as")
        optJSONArray("timers")?.let { timers ->
            for (index in 0 until timers.length()) timers.optJSONObject(index)?.redactField("label")
        }
        optJSONObject("diet")?.let { diet ->
            diet.redactField("summary")
            diet.optJSONArray("custom_requirements")?.let { requirements ->
                for (index in 0 until requirements.length()) requirements.optJSONObject(index)?.redactField("raw_text")
            }
        }
    }

    private fun JSONObject.redactField(key: String) {
        (opt(key) as? String)?.let { put(key, redact(it)) }
    }

    /** Tool results can include excerpts from the original diet requirements. */
    internal fun redactToolResult(result: JSONObject): JSONObject = result.apply { redactValue(this) }

    private fun redactValue(value: Any?): Any? = when (value) {
        is String -> redact(value)
        is JSONObject -> value.apply { keys().forEach { key -> put(key, redactValue(opt(key))) } }
        is JSONArray -> value.apply { for (index in 0 until length()) put(index, redactValue(opt(index))) }
        else -> value
    }
}
