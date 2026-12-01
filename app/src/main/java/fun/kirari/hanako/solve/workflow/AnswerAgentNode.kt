package `fun`.kirari.hanako.solve.workflow

import `fun`.kirari.hanako.core.data.ModelProviderConfig
import `fun`.kirari.hanako.core.model.ProcessingRoute
import `fun`.kirari.hanako.core.debug.AppDebugLogStore
import `fun`.kirari.hanako.core.network.UnifiedLLMClient
import `fun`.kirari.hanako.solve.workflow.NodeResult
import `fun`.kirari.hanako.solve.workflow.WorkflowContext
import `fun`.kirari.hanako.solve.workflow.WorkflowNode
import `fun`.kirari.llm.core.LlmEvent

internal class AnswerAgentNode(
    private val unifiedClient: UnifiedLLMClient,
    private val onAnswerDelta: suspend (String) -> Unit
) : WorkflowNode<AnswerNodeInput, AnswerNodeOutput> {
    override val id: String = "answer_agent"

    override suspend fun run(input: AnswerNodeInput, ctx: WorkflowContext): NodeResult<AnswerNodeOutput> {
        val models = input.models
        val provider = when (models.route) {
            ProcessingRoute.OCR_THEN_LLM -> requireNotNull(models.textProvider)
            ProcessingRoute.MULTIMODAL_DIRECT,
            ProcessingRoute.AUDIO_AND_SCREEN -> requireNotNull(models.visionProvider)
        }
        val model = when (models.route) {
            ProcessingRoute.OCR_THEN_LLM -> models.textModel
            ProcessingRoute.MULTIMODAL_DIRECT,
            ProcessingRoute.AUDIO_AND_SCREEN -> models.visionModel
        }
        val assistantPrompt = when (models.route) {
            ProcessingRoute.OCR_THEN_LLM -> assistantPromptWithCopyMarker(models.assistant.textPrompt)
            ProcessingRoute.MULTIMODAL_DIRECT,
            ProcessingRoute.AUDIO_AND_SCREEN -> assistantPromptWithCopyMarker(models.assistant.visionPrompt)
        }
        val transcript = input.audioTranscript?.trim().orEmpty()
        val basePrompt = when {
            transcript.isNotBlank() -> buildString {
                append("以下是这段画面同时录到的语音转写文本（英文，可能存在个别识别错误）：\n")
                append(transcript)
                append("\n\n")
                append("请把语音内容和截图结合起来完成任务：")
                append("只在语音里出现的条件、提问、数字要当作已知信息；")
                append("截图提供的是当时的画面与题干。")
                append("若两者矛盾，以画面中可见的内容为准，并简要说明。")
            }
            input.ocrOutput != null -> "以下是 OCR 结果，请完成任务：\n${input.ocrOutput.text}"
            else -> "请直接基于图片内容完成任务。"
        }
        val imagesBase64 = if (input.ocrOutput == null) {
            input.capturedImages.bitmaps.map { it.toBase64Jpeg() }
        } else {
            emptyList()
        }
        // 文档知识库：召回的资料放在用户提示词最前面，优先依据资料作答。
        val documentContext = input.documentContext?.trim().orEmpty()
        val userPrompt = if (documentContext.isNotBlank()) {
            "以下是与本题相关的资料内容（来自用户上传的文档），请优先依据这些资料作答；" +
                "资料中没有的内容再按你的知识回答：\n$documentContext\n\n$basePrompt"
        } else {
            basePrompt
        }
        // 联网搜索已下架：作答固定单次流式直出，不再走工具循环。
        val answer = collectTextStream(
            provider = provider,
            model = model,
            systemPrompt = assistantPrompt,
            userPrompt = userPrompt,
            imagesBase64 = imagesBase64,
            firstDeltaTimeoutMillis = models.firstDeltaTimeoutMillis,
            trustAllHttpsCertificates = models.trustAllHttpsCertificates,
            onDelta = onAnswerDelta
        )
        AppDebugLogStore.i("HanakoAnswerNode", "answer complete length=${answer.length}")
        return NodeResult(
            output = AnswerNodeOutput(
                answer = answer,
                searchOutcome = null,
                messageTraceSummary = "single_pass"
            ),
            checkpointSummary = "answer ${answer.length} chars"
        )
    }

    private suspend fun collectTextStream(
        provider: ModelProviderConfig,
        model: String,
        systemPrompt: String,
        userPrompt: String,
        imagesBase64: List<String>,
        firstDeltaTimeoutMillis: Long,
        trustAllHttpsCertificates: Boolean,
        onDelta: suspend (String) -> Unit
    ): String {
        val text = StringBuilder()
        unifiedClient.stream(
            provider = provider,
            model = model,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            imagesBase64 = imagesBase64,
            firstDeltaTimeoutMillis = firstDeltaTimeoutMillis,
            trustAllHttpsCertificates = trustAllHttpsCertificates
        ).collect { event ->
            when (event) {
                is LlmEvent.TextDelta -> {
                    text.append(event.text)
                    onDelta(event.text)
                }
                is LlmEvent.Done -> {}
                else -> {}
            }
        }
        return text.toString()
    }
}
