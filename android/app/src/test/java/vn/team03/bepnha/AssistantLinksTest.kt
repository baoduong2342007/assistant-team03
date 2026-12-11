package vn.team03.bepnha

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class AssistantLinksTest {
    private val day = LocalDate.of(2026, 11, 29)
    private fun action(type: AssistantActionType, screen: Screen? = null, option: String? = null, recipe: String? = null) =
        AssistantAction(type, day, Meal.DINNER, screen = screen, option = option, recipeId = recipe, index = if (option == "swap_options") 0 else null)
    private fun open(screen: Screen) = action(AssistantActionType.navigate, screen = screen)

    @Test fun onlyScreenChangingActionsLeaveTheChat() {
        val leaving = AssistantActionType.entries.filter { AssistantLinks.leavesChat(action(it)) }.toSet()
        assertEquals(setOf(AssistantActionType.navigate, AssistantActionType.open_recipe, AssistantActionType.open_sheet,
            AssistantActionType.close_assistant, AssistantActionType.start_cook_along), leaving)
    }

    @Test fun questionsAboutAScreenDoNotOpenIt() {
        assertFalse(AssistantLinks.requested("còn thiếu nguyên liệu gì cho bữa tối", open(Screen.SHOPPING)))
        assertFalse(AssistantLinks.requested("Tôi đi chợ cần mua gì?", open(Screen.SHOPPING)))
        assertFalse(AssistantLinks.requested("Hỏi về thực đơn tuần này", open(Screen.PLAN)))
        assertFalse(AssistantLinks.requested("Bữa sáng thực đơn nhẹ hơn được không", open(Screen.PLAN)))
        assertFalse(AssistantLinks.requested("Vào bếp lúc mấy giờ?", open(Screen.COOK)))
        assertFalse(AssistantLinks.requested("Hôm nay ăn gì?", open(Screen.TODAY)))
        assertFalse(AssistantLinks.requested("Nấu món nào trước?", action(AssistantActionType.start_cook_along)))
        assertFalse(AssistantLinks.requested("Cảm ơn nhé", action(AssistantActionType.close_assistant)))
        assertFalse(AssistantLinks.requested("Đậu hũ có ngon không?", action(AssistantActionType.open_recipe, recipe = "tofu"), "Đậu hũ sốt cà"))
        assertFalse(AssistantLinks.requested("Nhắc mình chuẩn bị bữa này", action(AssistantActionType.open_sheet, option = "reminder")))
    }

    /** Words that read like "mở" or "qua" once accents are dropped (review of PR #45). */
    @Test fun lookalikeWordsDoNotOpenAScreen() {
        listOf(
            "Đắt quá mua gì rẻ hơn?" to Screen.SHOPPING, "Hôm qua mua gì?" to Screen.SHOPPING,
            "Ít dầu mỡ mua gì nấu?" to Screen.SHOPPING, "Đắt quá mua đồ khác thôi" to Screen.SHOPPING,
            "Hôm qua thực đơn có gì?" to Screen.PLAN, "Ăn ít mỡ thực đơn nào hợp?" to Screen.PLAN,
            "Ăn ít mỡ, thực đơn nhẹ thôi" to Screen.PLAN, "Hôm qua thực đơn nhiều thịt quá" to Screen.PLAN,
            "Hôm qua vào bếp lúc mấy giờ?" to Screen.COOK, "Ngon quá bếp nhà ơi" to Screen.COOK,
            "Món ít dầu mỡ hôm nay ăn gì?" to Screen.TODAY, "Món ít dầu mỡ hôm nay nhé" to Screen.TODAY,
            // Typed without accents: the words that are left still do not name a screen.
            "dat qua mua do khac" to Screen.SHOPPING, "ngon qua bep nha oi" to Screen.COOK, "hom qua thuc don nhieu thit" to Screen.PLAN,
        ).forEach { (prompt, screen) -> assertFalse(prompt, AssistantLinks.requested(prompt, open(screen))) }
        listOf("Thịt kho nấu cùng trứng được không?", "Cải xanh nấu cùng gì ngon?", "Thịt kho nấu cùng trứng cút",
            "Mấy giờ bắt đầu nấu cơm?", "Khi nào bắt đầu nấu").forEach {
            assertFalse(it, AssistantLinks.requested(it, action(AssistantActionType.start_cook_along)))
        }
        assertFalse(AssistantLinks.requested("Để thạch đông lại", action(AssistantActionType.close_assistant)))
    }

    @Test fun questionsNeverCountAsARequest() {
        assertFalse(AssistantLinks.requested("Mở thực đơn ở đâu?", open(Screen.PLAN)))
        assertFalse(AssistantLinks.requested("Bắt đầu nấu được không", action(AssistantActionType.start_cook_along)))
    }

    @Test fun negatedCommandsNeverOpenAScreen() {
        assertFalse(AssistantLinks.requested("Đừng mở danh sách đi chợ", open(Screen.SHOPPING)))
        assertFalse(AssistantLinks.requested("Khỏi mở thực đơn", open(Screen.PLAN)))
        assertFalse(AssistantLinks.requested("Thôi đừng đóng trợ lý", action(AssistantActionType.close_assistant)))
        assertFalse(AssistantLinks.requested("Đừng bắt đầu nấu vội", action(AssistantActionType.start_cook_along)))
        // Accented "dùng"/"đúng" and "thôi," before a comma are not negations of the next clause.
        assertTrue(AssistantLinks.requested("Thôi, mở danh sách đi chợ", open(Screen.SHOPPING)))
        assertTrue(AssistantLinks.requested("Đúng rồi, mở thực đơn đi", open(Screen.PLAN)))
    }

    @Test fun plainRequestsOpenTheScreenAtOnce() {
        assertTrue(AssistantLinks.requested("Mở thực đơn bữa này", open(Screen.PLAN)))
        assertTrue(AssistantLinks.requested("mo danh sach di cho", open(Screen.SHOPPING)))
        assertTrue(AssistantLinks.requested("Chuyển sang màn hình gia đình", open(Screen.FAMILY)))
        assertTrue(AssistantLinks.requested("Qua món đã lưu đi", open(Screen.FAVORITES)))
        assertTrue(AssistantLinks.requested("Mở vào bếp", open(Screen.COOK)))
        assertTrue(AssistantLinks.requested("Mở màn hình hôm nay", open(Screen.TODAY)))
        assertTrue(AssistantLinks.requested("Qua trang chủ", open(Screen.TODAY)))
        assertTrue(AssistantLinks.requested("mo thuc don bua nay", open(Screen.PLAN)))
        assertTrue(AssistantLinks.requested("Mở danh sách đi chợ", open(Screen.SHOPPING)))
        assertTrue(AssistantLinks.requested("Bắt đầu nấu bữa tối thôi", action(AssistantActionType.start_cook_along)))
        assertTrue(AssistantLinks.requested("Nấu cùng mình nhé", action(AssistantActionType.start_cook_along)))
        assertTrue(AssistantLinks.requested("Đóng trợ lý", action(AssistantActionType.close_assistant)))
        assertTrue(AssistantLinks.requested("Mở công thức", action(AssistantActionType.open_recipe, recipe = "tofu")))
        assertTrue(AssistantLinks.requested("Xem đậu hũ sốt cà", action(AssistantActionType.open_recipe, recipe = "tofu"), "Đậu hũ sốt cà"))
        assertTrue(AssistantLinks.requested("Mở phần nhắc nấu", action(AssistantActionType.open_sheet, option = "reminder")))
        assertTrue(AssistantLinks.requested("Mở danh sách món có thể thay", action(AssistantActionType.open_sheet, option = "swap_options")))
    }

    @Test fun aRequestForOneScreenDoesNotOpenAnother() {
        assertFalse(AssistantLinks.requested("Mở thực đơn", open(Screen.SHOPPING)))
        assertFalse(AssistantLinks.requested("Mở thực đơn", action(AssistantActionType.close_assistant)))
    }

    @Test fun buttonsHaveShortLabelsAndRecipesKeepTheirOwnButton() {
        assertEquals("Mở Đi chợ", AssistantLinks.label(open(Screen.SHOPPING)))
        assertEquals("Nấu cùng tôi", AssistantLinks.label(action(AssistantActionType.start_cook_along)))
        assertEquals("Đóng trợ lý", AssistantLinks.label(action(AssistantActionType.close_assistant)))
        assertEquals("Mở phần nhắc nấu", AssistantLinks.label(action(AssistantActionType.open_sheet, option = "reminder")))
        assertNull(AssistantLinks.label(action(AssistantActionType.open_recipe, recipe = "tofu")))
    }
}
