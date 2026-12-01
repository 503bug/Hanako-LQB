package `fun`.kirari.hanako.core.data.questionbank

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * 题库 Excel 读写回环：写模板 → 再解析回来。CI 只跑 JVM 单元测试，
 * 覆盖解析/写入的逻辑；真机上的 POI 运行时问题由 R8 keep 规则兜底。
 */
class QuestionBankExcelTest {

    @Test
    fun template_roundTrip_parsesBackFiveEntries() {
        val bytes = ByteArrayOutputStream().also { writeQuestionBankTemplate(it) }.toByteArray()
        assertTrue(bytes.isNotEmpty())
        val result = parseQuestionBankExcel(ByteArrayInputStream(bytes), "题库模板.xlsx")
        assertEquals(5, result.entries.size)
        assertTrue(result.errorRows.isEmpty())
        assertEquals("单选", result.entries[0].questionType)
        assertEquals("中国的首都是哪里？", result.entries[0].question)
        assertEquals("A", result.entries[0].answer)
    }

    @Test
    fun parse_acceptsExtraOptionColumnsByPosition() {
        val bytes = ByteArrayOutputStream().also { writeQuestionBankTemplate(it) }.toByteArray()
        val result = parseQuestionBankExcel(ByteArrayInputStream(bytes), "模板.xlsx")
        // 模板第 1 条有 8 个选项列（A–H），解析应按位置全部收下。
        assertEquals(8, result.entries[0].options.size)
    }
}
