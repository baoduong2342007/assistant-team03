package vn.team03.bepnha

import java.time.LocalDate
import java.time.LocalTime

/**
 * Provides rotating short contextual prompts (≤ 40 chars) for the Home Search Bar typewriter placeholder.
 * Local fallback prompts are available immediately offline; when online and Cloud AI is enabled, one batch of
 * 6 tailored hints is requested per (date, period, meal-planned) key and cached for the session.
 */
object HomePromptProvider {
    enum class Period { MORNING, NOON, AFTERNOON, EVENING, LATE_NIGHT }

    data class CacheKey(
        val date: LocalDate,
        val period: Period,
        val nextMeal: Meal,
        val name: String,
        val people: Int,
        val hasNextPlan: Boolean,
        val nextDishId: String?,
        val dietSummary: String,
        val cloudAiEnabled: Boolean = false,
        val simpleMode: Boolean = false,
    )

    fun periodOf(now: LocalTime): Period = when (now.hour) {
        in 5..10 -> Period.MORNING
        in 11..13 -> Period.NOON
        in 14..17 -> Period.AFTERNOON
        in 18..22 -> Period.EVENING
        else -> Period.LATE_NIGHT
    }

    fun localPrompts(
        now: LocalTime,
        name: String,
        people: Int,
        nextMeal: Meal,
        hasNextPlan: Boolean,
        nextDishName: String? = null,
    ): List<String> {
        val shortName = name.trim().take(10).ifBlank { "bạn" }
        val mealLower = nextMeal.title.lowercase(PlannerEngine.locale)
        val period = periodOf(now)
        return buildList {
            add(
                when (period) {
                    Period.MORNING -> "Sáng nay ăn gì, $shortName?"
                    Period.NOON -> "Trưa nay ăn gì, $shortName?"
                    Period.AFTERNOON -> "Tối nay ăn gì, $shortName?"
                    Period.EVENING -> "Cơm tối xong chưa?"
                    Period.LATE_NIGHT -> "Khuya rồi, lên món mai?"
                }.take(28),
            )
            if (hasNextPlan) {
                val hint = if (!nextDishName.isNullOrBlank()) "Sắp nấu ${nextDishName.trim().take(18).trimEnd()}?"
                else "Xem lại $mealLower hôm nay?"
                add(hint.take(28))
            } else {
                add("Chưa có $mealLower hôm nay?".take(28))
            }
            add("Tìm món hoặc nguyên liệu...")
            add("Tủ lạnh còn trứng, đậu hũ?")
            add("Nhờ Bếp soạn thực đơn tuần?")
            add("Tìm món nhanh dưới 30p...")
        }.distinct()
    }

    fun buildGeminiPrompt(
        now: LocalTime,
        name: String,
        people: Int,
        nextMeal: Meal,
        hasNextPlan: Boolean,
        dietSummary: String,
    ): String {
        val periodLabel = when (periodOf(now)) {
            Period.MORNING -> "buổi sáng"
            Period.NOON -> "buổi trưa"
            Period.AFTERNOON -> "buổi chiều"
            Period.EVENING -> "buổi tối"
            Period.LATE_NIGHT -> "đêm khuya"
        }
        val mealLabel = nextMeal.title.lowercase(PlannerEngine.locale)
        val status = if (hasNextPlan) "đã có thực đơn $mealLabel" else "chưa có thực đơn $mealLabel"
        val diet = if (dietSummary.isBlank()) "không có yêu cầu kiêng đặc biệt" else dietSummary
        return buildString {
            appendLine("Tạo đúng 6 câu gợi ý rất ngắn tiếng Việt để hiển thị luân phiên trong thanh tìm kiếm của ứng dụng nấu ăn gia đình Bếp Nhà.")
            appendLine("Ngữ cảnh: hiện là $periodLabel, tên gia đình '$name', $people người ăn, $status, chế độ ăn: $diet.")
            appendLine("Yêu cầu bắt buộc:")
            appendLine("- Mỗi dòng đúng 1 câu rất ngắn, tối đa 26 ký tự (tuyệt đối không viết dài để vừa 1 dòng thanh tìm kiếm), tự nhiên, ấm áp.")
            appendLine("- Không đánh số, không dấu đầu dòng, không ngoặc kép, không emoji.")
            appendLine("- Đa dạng: hỏi ăn gì, gợi ý hỏi bếp, gợi ý nguyên liệu tủ lạnh, gợi ý món nhanh.")
        }
    }

    fun parseModelHints(raw: String): List<String> = raw.lineSequence()
        .map { line ->
            line.trim()
                .replace(Regex("^\\d+[.)]\\s*"), "")
                .replace("**", "")
                .trim('*', '-', '•', ' ', '"', '“', '”', '\'')
        }
        .filter { it.length in 8..28 && !it.endsWith(":") && !it.startsWith("{") && !it.startsWith("[") }
        .distinct()
        .take(6)
        .toList()
}
