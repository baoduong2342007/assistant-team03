package vn.team03.bepnha

import org.junit.Assert.*
import org.junit.Test

class ModelTextTest {
    @Test fun proseIsNotStructured() {
        listOf("Tối nay nấu canh chua cá nhé.", "{Gà kho gừng} hợp với cơm.", "[Mẹo] Ướp gà 15 phút.", "Giá khoảng {50.000} đồng").forEach {
            assertNull(it, ModelText.structured(it)); assertEquals(it, ModelText.readable(it))
        }
    }

    @Test fun fencedJsonGivesItsReplyAndActions() {
        val data = requireNotNull(ModelText.structured("```json\n{\"reply\": \"Chào bạn!\", \"actions\": [{\"type\": \"close_assistant\"}]}\n```"))
        assertEquals("Chào bạn!", data.reply); assertEquals(1, data.actions?.length())
    }

    @Test fun bareAndUnclosedJsonAreCaught() {
        assertEquals("Dạ", ModelText.structured("{\"text\": \"Dạ\"}")?.reply)
        assertEquals("Dạ", ModelText.structured("```json\n{\"message\": \"Dạ\"}")?.reply)
        assertNull(ModelText.structured("```json\n{\"message\": \"Dạ\"")?.reply)
        val broken = requireNotNull(ModelText.structured("{\"reply\": \"Dạ\", \"actions\": ["))
        assertNull(broken.reply); assertNull(ModelText.readable("{\"reply\": \"Dạ\", \"actions\": ["))
    }

    @Test fun proseAroundACodeBlockIsKept() {
        val data = requireNotNull(ModelText.structured("Đây là câu trả lời:\n```\nprint(1)\n```"))
        assertEquals("Đây là câu trả lời", data.reply); assertNull(data.actions)
    }

    @Test fun bareJsonAfterOrInsideProseIsCutOut() {
        assertEquals("Chào bác", ModelText.readable("""Dạ câu trả lời JSON đây ạ: {"reply": "Chào bác"}"""))
        val closing = requireNotNull(ModelText.structured("""Chào bạn! {"actions": [{"type": "close_assistant"}]}"""))
        assertEquals("Chào bạn!", closing.reply); assertEquals(1, closing.actions?.length())
        assertEquals("Dạ đây ạ nhé bác.", ModelText.readable("""Dạ đây ạ {"a": {"b": "}"}} nhé bác."""))
        assertEquals("Dạ", ModelText.readable("""Dạ: {"reply": "x", "actions": ["""))
    }

    @Test fun bracesInASentenceStayProse() {
        listOf("""Bác gõ {"canh"} vào ô tìm nhé.""", "Món {Gà kho gừng} và [Mẹo] ướp 15 phút.").forEach {
            assertNull(it, ModelText.structured(it))
        }
    }

    @Test fun jsonAroundACodeBlockIsCutOutToo() {
        val data = requireNotNull(ModelText.structured("Đây là dữ liệu: {\"a\": 1}\n```json\n{\"b\": 2}\n```"))
        assertEquals("Đây là dữ liệu", data.reply)
        assertEquals("Chào", ModelText.readable("Dạ {\"x\": 1}\n```json\n{\"reply\": \"Chào\"}\n```"))
    }

    @Test fun anyLanguageTagIsAccepted() {
        listOf("json5", "jsonc", "c++", "objective-c").forEach { tag ->
            assertEquals(tag, "Chào", ModelText.readable("```$tag\n{\"reply\": \"Chào\"}\n```"))
        }
    }

    @Test fun nestedJsonReplyIsNotTrusted() {
        assertNull(ModelText.structured("{\"reply\": \"{\\\"reply\\\": \\\"x\\\"}\"}")?.reply)
    }
}
