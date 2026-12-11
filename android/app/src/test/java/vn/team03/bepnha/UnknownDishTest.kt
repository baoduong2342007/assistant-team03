package vn.team03.bepnha

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The "dish we do not have" check must fire only for unknown dishes, never for the other eval questions. */
class UnknownDishTest {
    private val rules = MealPlanning(AssistantTestCatalog.engine.recipes)

    @Test fun unknownDishIsFoundInEveryPhrasing() {
        for (question in listOf(
            "Đổi món mặn tối nay thành phở bò",
            "Đổi món mặn tối nay thành món phở bò",
            "doi mon man toi nay sang pho bo",
            "Tối nay mình muốn ăn phở bò",
        )) assertEquals(question, "pho bo", rules.unknownRequestedDish(question))
        assertEquals("bo luc lac", rules.unknownRequestedDish("Đổi món mặn tối nay thành bò lúc lắc"))
        assertEquals("ga nuong mat ong", rules.unknownRequestedDish("Đổi món mặn tối nay thành gà nướng mật ong"))
    }

    @Test fun catalogDishesAndGenericTargetsAreNotFlagged() {
        // Every other AgentEvalTest question, plus the latency benchmark questions.
        for (question in listOf(
            "Tối mai nấu canh chua cá nhé",
            "toi mai doi mon canh thanh canh chua ca",
            "Mai trưa cho mình ăn đậu hũ sốt cà chua",
            "Đừng đổi món mặn với rau, chỉ đổi canh tối nay sang món khác",
            "Tối nay đừng đổi gì cả nhé",
            "Lên thực đơn cả tuần cho nhà mình",
            "Đổi hết các bữa tối tuần này, nấu nhanh dưới 45 phút",
            "Lên thực đơn 3 ngày tới, nhà không ăn được tôm",
            "Bà nhà mình bị tiểu đường",
            "Cháu nó dị ứng tôm",
            "Tối mai đổi món mặn khác",
            "Tủ lạnh có thịt heo, trứng và rau muống. Tối mai nấu gì?",
            "Chỉ còn rau muống thôi, không đi chợ nữa, trưa mai nấu gì?",
            "Mở danh sách đi chợ",
            "Gửi danh sách đi chợ cả ngày mai cho con mình",
            "Cuối tuần nhà có khách, nấu cho 6 người",
            "Hẹn giờ 10 phút luộc rau giúp mình",
            "Lưu món canh chua cá vào món yêu thích",
            "Đọc cho mình từng bước nấu bữa tối nay",
            "Đổi tên gia đình thành Nhà bà Tư",
            "Ngày mai mình muốn ăn canh chua cá",
            "Sáng mai ăn gì?",
            "sang mai an gi",
            "Bữa sáng nay ăn gì?",
            "bua sang mai nau gi",
            "Đổi món rau tối nay sang món khác",
            "Món canh tối mai nấu mất bao lâu?",
            "Tối nay nấu lúc mấy giờ?",
            "Thịt kho trứng có nhiều đạm không?",
            "Bữa tối nay khoảng bao nhiêu calo?",
            "Đi chợ cần mua gì cho bữa tối nay?",
            "Đổi món mặn tối nay sang món khác, nấu tầm 20 phút",
            "Mình nấu hơi chậm, đổi món mặn tối nay sang món khác",
            "Tối nay muốn ăn thịt lợn",
            "Muốn ăn canh chua thứ sáu",
            "Tối nay nấu kịp không?",
            "Đổi món mặn sang món khác, nấu mất khoảng 30 phút",
            "Đổi món rau sang món khác, nấu khi về nhà",
        )) assertNull(question, rules.unknownRequestedDish(question))
    }

    @Test fun onlyWholeWeekRequestsGetTheWeekPlanFallback() {
        for (question in listOf(
            "Lên thực đơn cả tuần cho nhà mình",
            "len thuc don ca tuan",
            "Lập thực đơn tuần này cho cả nhà",
            "Lên thực đơn cả tuần dùng đồ trong tủ lạnh",
        )) assertTrue(question, rules.isWholeWeekPlanRequest(question))
        for (question in listOf(
            "Đổi hết các bữa tối tuần này, nấu nhanh dưới 45 phút",
            "Lên thực đơn 3 ngày tới, nhà không ăn được tôm",
            "Lên thực đơn bữa tối tuần này",
            "Lên thực đơn cả tuần thế nào?",
            "Đừng lên thực đơn cả tuần nhé",
            "Tối nay đừng đổi gì cả nhé",
            "Ngày mai mình muốn ăn canh chua cá",
            "Sáng mai ăn gì?",
            "Chỉ còn rau muống thôi, không đi chợ nữa, trưa mai nấu gì?",
            "Đổi món mặn tối nay thành phở bò",
            "Bà nhà mình bị tiểu đường",
            "Mở danh sách đi chợ",
            "Lên thực đơn cả tuần, nấu nhanh dưới 30 phút",
            "Lên thực đơn cả tuần, ăn nhẹ và nấu nhanh",
            "Lên thực đơn cả tuần, ngân sách 100k mỗi bữa",
            "Lên thực đơn cả tuần tiết kiệm cho 6 người",
            "Thôi khỏi lên thực đơn cả tuần",
            "thoi khoi len thuc don ca tuan",
        )) assertFalse(question, rules.isWholeWeekPlanRequest(question))
    }
}
