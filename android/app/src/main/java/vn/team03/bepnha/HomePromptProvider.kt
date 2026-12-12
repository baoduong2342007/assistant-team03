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
        val greeting = PlannerEngine.homeGreeting(now, name).take(32)
        val mealLower = nextMeal.title.lowercase(PlannerEngine.locale)
        val period = periodOf(now)
        return buildList {
            add(
                when (period) {
                    Period.MORNING -> "$greeting, sáng nay ăn gì?"
                    Period.NOON -> "$greeting, trưa nay ăn gì?"
                    Period.AFTERNOON -> "$greeting, tối nay nấu gì?"
                    Period.EVENING -> "$greeting, cơm tối xong chưa?"
                    Period.LATE_NIGHT -> "$greeting, lên món cho ngày mai?"
                }.take(42),
            )
            if (hasNextPlan) {
                val hint = if (!nextDishName.isNullOrBlank()) "Sắp nấu $nextDishName cho $mealLower?"
                else "Xem lại thực đơn $mealLower hôm nay?"
                add(hint.take(42))
            } else {
                add("Chưa có $mealLower cho $people người?")
            }
            add("Tìm món ăn hoặc nguyên liệu...")
            add("Tủ lạnh còn trứng, cà chua, đậu hũ?")
            add("Nhờ Bếp soạn thực đơn cả tuần?")
            add("Tìm món nấu nhanh dưới 30 phút...")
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
            appendLine("Tạo đúng 6 câu gợi ý ngắn tiếng Việt để hiển thị luân phiên trong thanh tìm kiếm của ứng dụng nấu ăn gia đình Bếp Nhà.")
            appendLine("Ngữ cảnh: hiện là $periodLabel, tên gia đình '$name', $people người ăn, $status, chế độ ăn: $diet.")
            appendLine("Yêu cầu bắt buộc:")
            appendLine("- Mỗi dòng đúng 1 câu ngắn, tối đa 38 ký tự, tự nhiên, ấm áp.")
            appendLine("- Không đánh số, không dấu đầu dòng, không ngoặc kép, không emoji.")
            appendLine("- Đa dạng: chào hỏi, gợi ý hỏi bếp, gợi ý tìm theo nguyên liệu tủ lạnh, gợi ý món nhanh.")
        }
    }

    fun parseModelHints(raw: String): List<String> = raw.lineSequence()
        .map { line ->
            line.trim()
                .replace(Regex("^\\d+[.)]\\s*"), "")
                .replace("**", "")
                .trim('*', '-', '•', ' ', '"', '“', '”', '\'')
        }
        .filter { it.length in 8..44 && !it.endsWith(":") && !it.startsWith("{") && !it.startsWith("[") }
        .distinct()
        .take(6)
        .toList()
}
