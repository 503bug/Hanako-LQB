package `fun`.kirari.hanako.solve.workflow

import `fun`.kirari.hanako.core.data.verification.AI_BASE_CONFIDENCE
import `fun`.kirari.hanako.core.data.verification.SourceAnswer
import `fun`.kirari.hanako.core.data.verification.VerificationSource
import `fun`.kirari.hanako.core.data.verification.VerificationStatus
import `fun`.kirari.hanako.core.data.verification.bankConfidence
import `fun`.kirari.hanako.core.data.verification.documentConfidence
import `fun`.kirari.hanako.core.model.AutomationActionType
import `fun`.kirari.hanako.solve.model.AutomationResult
import `fun`.kirari.hanako.solve.model.bubbleLettersAction
import `fun`.kirari.hanako.solve.model.clipboardAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 自动模式交叉验证决策（[verifiedAutomationResult]，纯函数）的单测。
 *
 * 完整链路（仓库检索、文档独立答案那次模型调用、自动化模型调用）需要 Android
 * Context 与真实 LLM，项目单测没有 Robolectric/MockK，无法在 JVM 直接跑；
 * 这里覆盖决策分支，链路接线由 CI 编译 + 真机验证。
 */
class AutomationVerificationTest {

    private fun bankCandidate(option: String, score: Double = 0.95) = SourceAnswer(
        source = VerificationSource.LOCAL_BANK,
        answerText = option,
        option = option,
        confidence = bankConfidence(score)
    )

    private fun documentCandidate(option: String, retrievalScore: Double = 0.5) = SourceAnswer(
        source = VerificationSource.DOCUMENT,
        answerText = option,
        option = option,
        confidence = documentConfidence(retrievalScore, extractedFallback = false)
    )

    private fun aiCandidate(option: String, thought: String = "思考过程：答案是 $option") = SourceAnswer(
        source = VerificationSource.AI,
        answerText = thought,
        option = option,
        confidence = AI_BASE_CONFIDENCE
    )

    private fun automationAction(letters: String) = AutomationResult(
        thought = "思考过程：答案是 $letters",
        action = bubbleLettersAction(letters)
    )

    @Test
    fun `verification disabled leaves the original action untouched`() {
        val candidates = listOf(bankCandidate("A"), documentCandidate("A"), aiCandidate("B"))
        val original = automationAction("B")

        val (result, outcome) = verifiedAutomationResult(
            verificationEnabled = false,
            candidates = candidates,
            original = original
        )

        assertEquals(original, result)
        assertNull(outcome)
    }

    @Test
    fun `bank only candidate does not verify and keeps the fast return action`() {
        // 只有题库一路命中：快速返回、不调模型、不验证（与工厂的题库命中快速返回一致）。
        val candidates = listOf(bankCandidate("A"))
        val original = automationAction("A")

        val (result, outcome) = verifiedAutomationResult(
            verificationEnabled = true,
            candidates = candidates,
            original = original
        )

        assertEquals(original, result)
        assertNull(outcome)
    }

    @Test
    fun `three way consensus overrides the automation action`() {
        // AI 上球 B，题库与文档都说是 A：共识 A，自动动作改成 A。
        val candidates = listOf(bankCandidate("A"), documentCandidate("A"), aiCandidate("B"))
        val original = automationAction("B")

        val (result, outcome) = verifiedAutomationResult(
            verificationEnabled = true,
            candidates = candidates,
            original = original
        )

        assertNotNull(outcome)
        assertEquals(VerificationStatus.PARTIAL_AGREE, outcome!!.verification.status)
        assertEquals("A", outcome.verification.consensusOption)
        assertEquals("A", result.action?.text)
        assertEquals(AutomationActionType.SHOW_BUBBLE_LETTERS, result.action?.type)
    }

    @Test
    fun `three way agreement keeps the action and reports all agree`() {
        val candidates = listOf(bankCandidate("A"), documentCandidate("A"), aiCandidate("A"))
        val original = automationAction("A")

        val (result, outcome) = verifiedAutomationResult(
            verificationEnabled = true,
            candidates = candidates,
            original = original
        )

        assertNotNull(outcome)
        assertEquals(VerificationStatus.ALL_AGREE, outcome!!.verification.status)
        assertEquals("A", result.action?.text)
    }

    @Test
    fun `no consensus recommends the highest confidence source with bank priority on ties`() {
        // 三路各不相同：全部降到 0.45 同分，按题库 > 文档 > AI 破平，推荐题库的 B。
        val candidates = listOf(bankCandidate("B"), documentCandidate("A"), aiCandidate("C"))
        val original = automationAction("C")

        val (result, outcome) = verifiedAutomationResult(
            verificationEnabled = true,
            candidates = candidates,
            original = original
        )

        assertNotNull(outcome)
        assertEquals(VerificationStatus.ALL_CONFLICT, outcome!!.verification.status)
        assertEquals("B", outcome.verification.recommendedOption)
        assertEquals("B", result.action?.text)
    }

    @Test
    fun `open answers with no options keep the action but still record verification`() {
        val candidates = listOf(
            SourceAnswer(
                source = VerificationSource.LOCAL_BANK,
                answerText = "能量守恒定律",
                option = null,
                confidence = bankConfidence(0.95)
            ),
            SourceAnswer(
                source = VerificationSource.AI,
                answerText = "这道题考察能量守恒。",
                option = null,
                confidence = AI_BASE_CONFIDENCE
            )
        )
        val original = AutomationResult(
            thought = "这道题考察能量守恒。",
            action = clipboardAction("能量守恒定律")
        )

        val (result, outcome) = verifiedAutomationResult(
            verificationEnabled = true,
            candidates = candidates,
            original = original
        )

        assertNotNull(outcome)
        assertEquals(VerificationStatus.NO_CHOICE, outcome!!.verification.status)
        assertEquals(original, result)
    }

    @Test
    fun `actionForOption maps letters to bubble action and free text to clipboard`() {
        assertEquals(AutomationActionType.SHOW_BUBBLE_LETTERS, actionForOption("AB").type)
        assertEquals("AB", actionForOption("AB").text)
        assertEquals(AutomationActionType.SHOW_BUBBLE_LETTERS, actionForOption("对").type)
        assertEquals(AutomationActionType.SET_CLIPBOARD, actionForOption("能量守恒定律").type)
        assertTrue(actionForOption("a").text == "A")
    }
}
