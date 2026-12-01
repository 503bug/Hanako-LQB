package `fun`.kirari.hanako.solve.workflow

import android.content.Context
import android.graphics.Bitmap
import `fun`.kirari.hanako.core.model.AnswerVersion
import `fun`.kirari.hanako.core.model.AutomationActionRecord
import `fun`.kirari.hanako.core.model.AutomationActionDelivery
import `fun`.kirari.hanako.core.model.ProcessingEvent
import `fun`.kirari.hanako.core.model.ProcessingResult
import `fun`.kirari.hanako.core.model.ProcessingRoute
import `fun`.kirari.hanako.core.model.ProcessingStatus
import `fun`.kirari.hanako.core.model.latestAnswerText
import `fun`.kirari.hanako.core.data.account.AccountChannel
import `fun`.kirari.hanako.core.data.account.AccountChannelSettings
import `fun`.kirari.hanako.core.data.account.selectedAccountChannel
import `fun`.kirari.hanako.core.data.document.DocumentRepository
import `fun`.kirari.hanako.core.data.document.formatDocumentContext
import `fun`.kirari.hanako.core.data.questionbank.QuestionBankHit
import `fun`.kirari.hanako.core.data.questionbank.QuestionBankRepository
import `fun`.kirari.hanako.core.debug.AppDebugLogStore
import `fun`.kirari.hanako.core.network.UnifiedLLMClient
import `fun`.kirari.hanako.core.network.account.AccountChannelClient
import `fun`.kirari.hanako.platform.capture.ocr.LocalOcrManager
import `fun`.kirari.hanako.solve.model.AutomationResult
import `fun`.kirari.hanako.solve.model.bubbleLettersAction
import `fun`.kirari.hanako.solve.model.clipboardAction
import `fun`.kirari.hanako.solve.workflow.ProcessingPipeline
import `fun`.kirari.hanako.solve.workflow.WorkflowContext
import `fun`.kirari.hanako.solve.workflow.WorkflowRunner

internal class HanakoWorkflowFactory(
    appContext: Context,
    private val unifiedClient: UnifiedLLMClient,
    private val localOcrManager: LocalOcrManager,
    private val pipeline: ProcessingPipeline,
    private val workflowRunner: WorkflowRunner = WorkflowRunner(),
    private val questionBankRepository: QuestionBankRepository? = null,
    /** 本地题库总开关（AppSettings.questionBankEnabled），未提供时默认开启。 */
    private val questionBankEnabledProvider: (suspend () -> Boolean)? = null,
    /** 文档知识库（未提供或未上传文档时不走文档召回）。 */
    private val documentRepository: DocumentRepository? = null,
    /** 账号通道客户端（未提供时不走账号通道）。 */
    private val accountChannelClient: AccountChannelClient? = null,
    /** 账号通道设置（AppSettings.accountChannels），未提供时默认关闭。 */
    private val accountChannelSettingsProvider: (suspend () -> AccountChannelSettings)? = null
) : HanakoWorkflowEngine {
    private val capturePersistNode = CapturePersistNode(appContext)

    /**
     * 账号通道（无 API Key 时用 App 账号答题）。
     *
     * 触发条件：通道已启用且有已登录的通道，并且（用户勾选“优先使用账号通道”、
     * 或当前路线对应的 API 模型未配置）。账号通道直接看图作答，不需要先 OCR，
     * 所以放在一切模型校验之前——否则无 API 时校验会直接抛错，通道永远走不到。
     * 本地题库仍优先：先用语音转写文本查库，命中直接返回。
     * 全程不启动外部 Activity、不切屏（见 [AccountChannelClient]）。
     */
    private data class AccountChannelAnswer(val answer: String, val channel: AccountChannel)

    private fun isApiMissingForRoute(models: ProcessingPipeline.ResolvedModels): Boolean =
        when (models.route) {
            ProcessingRoute.OCR_THEN_LLM -> models.textProvider == null || models.textModel.isBlank()
            ProcessingRoute.MULTIMODAL_DIRECT,
            ProcessingRoute.AUDIO_AND_SCREEN -> models.visionProvider == null || models.visionModel.isBlank()
        }

    private suspend fun tryAccountChannel(
        models: ProcessingPipeline.ResolvedModels,
        queryText: String?,
        capturedImages: CapturedImages
    ): AccountChannelAnswer? {
        val client = accountChannelClient ?: return null
        val settings = accountChannelSettingsProvider?.invoke() ?: return null
        if (!settings.enabled) return null
        val channel = settings.selectedAccountChannel() ?: return null
        if (!settings.preferAccountChannel && !isApiMissingForRoute(models)) return null
        val imageBase64 = capturedImages.bitmaps.firstOrNull()?.toBase64Jpeg() ?: return null
        val prompt = queryText?.takeIf { it.isNotBlank() }
            ?.let { "请解答以下题目，把最终答案放在最前面：\n$it" }
            ?: "请解答截图中的题目，把最终答案放在最前面。"
        return runCatching { client.ask(channel, imageBase64, prompt) }
            .onFailure { AppDebugLogStore.i("HanakoWorkflow", "账号通道作答失败：${it.message}") }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?.let { AccountChannelAnswer(answer = it.trim(), channel = channel) }
    }

    private fun bankAnswerOutput(
        bankHit: QuestionBankHit,
        capturedImages: CapturedImages,
        ocrOutput: OcrNodeOutput?,
        ctx: WorkflowContext
    ): AnswerWorkflowOutput {
        val bankAnswer = bankHit.entry.formattedAnswer()
        return AnswerWorkflowOutput(
            capturedImages = capturedImages,
            ocrOutput = ocrOutput,
            answerOutput = AnswerNodeOutput(
                answer = bankAnswer,
                searchOutcome = null,
                messageTraceSummary = "local_question_bank"
            ),
            checkpoints = ctx.checkpoints()
        )
    }

    private fun accountAnswerOutput(
        accountAnswer: AccountChannelAnswer,
        capturedImages: CapturedImages,
        ocrOutput: OcrNodeOutput?,
        ctx: WorkflowContext
    ): AnswerWorkflowOutput {
        return AnswerWorkflowOutput(
            capturedImages = capturedImages,
            ocrOutput = ocrOutput,
            answerOutput = AnswerNodeOutput(
                answer = accountAnswer.answer,
                searchOutcome = null,
                messageTraceSummary = "account_channel:${accountAnswer.channel.vendor.name}"
            ),
            checkpoints = ctx.checkpoints()
        )
    }

    /**
     * 本地题库检索（最高优先级）。
     * 查询文本只取 OCR 文本或语音转写文本；视觉模式（MULTIMODAL_DIRECT）无文本时返回 null，
     * 不做额外 OCR。开关关闭、仓库未接线、文本为空时同样跳过。
     */
    private suspend fun lookupLocalQuestionBank(queryText: String?): QuestionBankHit? {
        val text = queryText?.trim().orEmpty()
        if (text.isBlank()) return null
        if (questionBankEnabledProvider?.invoke() == false) return null
        val repository = questionBankRepository ?: return null
        return repository.find(text)
    }

    /**
     * 文档知识库检索：用 OCR 文本或语音转写文本按关键词召回相关段落，
     * 拼成给模型的参考资料；没上传文档、没命中时返回 null。
     * 视觉模式（MULTIMODAL_DIRECT）无文本时跳过，不做额外 OCR。
     */
    private suspend fun lookupDocumentContext(queryText: String?): String? {
        val text = queryText?.trim().orEmpty()
        if (text.isBlank()) return null
        val repository = documentRepository ?: return null
        val hits = runCatching { repository.findRelevant(text) }.getOrNull().orEmpty()
        if (hits.isEmpty()) return null
        AppDebugLogStore.i(
            "HanakoWorkflow",
            "文档知识库命中 ${hits.size} 段（${hits.sumOf { it.chunk.text.length }} 字）"
        )
        return formatDocumentContext(hits)
    }

    /** 本地命中时自动模式的动作：选择题（答案是选项字母/对错）上球，否则写剪贴板。 */
    private fun QuestionBankHit.toAutomationResult(): AutomationResult {
        val answer = entry.answer.trim()
        val bubblePattern = Regex("^[A-Za-z]{1,8}$|^(对|错|√|×)$")
        val action = if (entry.isChoice && bubblePattern.matches(answer)) {
            bubbleLettersAction(answer.uppercase())
        } else {
            clipboardAction(answer)
        }
        return AutomationResult(
            thought = "本地题库命中（${matchKind.displayName}，分数 ${"%.2f".format(score)}）",
            action = action
        )
    }

    private fun QuestionBankHit.progressEvent(): ProcessingEvent = ProcessingEvent(
        title = "本地题库命中",
        detail = "匹配方式：${matchKind.displayName}，分数 ${"%.2f".format(score)}，未调用模型"
    )

    /** 语音+画面走视觉模型（截图直接给模型看），OCR 走文本模型。 */
    private fun modelSummaryOf(models: ProcessingPipeline.ResolvedModels): String = when (models.route) {
        ProcessingRoute.OCR_THEN_LLM -> pipeline.buildModelSummary(models.textModel, models.textProvider?.name)
        ProcessingRoute.MULTIMODAL_DIRECT,
        ProcessingRoute.AUDIO_AND_SCREEN -> pipeline.buildModelSummary(models.visionModel, models.visionProvider?.name)
    }

    override suspend fun prepareBaseResult(
        models: ProcessingPipeline.ResolvedModels,
        bitmaps: List<Bitmap>,
        detail: String,
        audioTranscript: String?,
        audioDurationMillis: Long,
        notice: String?
    ): Pair<ProcessingResult, CapturedImages> {
        val workflowId = java.util.UUID.randomUUID().toString()
        val workflowContext = WorkflowContext(workflowId = workflowId)
        val captureResult = workflowRunner.runNode(capturePersistNode, bitmaps, workflowContext)
        val captured = captureResult.output
        val baseResult = ProcessingResult(
            id = captured.historyId,
            assistantName = models.assistant.name,
            route = models.route,
            status = ProcessingStatus.RUNNING,
            modelSummary = modelSummaryOf(models),
            detail = if (notice.isNullOrBlank()) detail else "仅画面作答：$notice",
            screenshotPath = captured.screenshotPaths.firstOrNull(),
            screenshotPaths = captured.screenshotPaths,
            audioTranscript = audioTranscript.orEmpty(),
            audioDurationMillis = audioDurationMillis,
            extractedText = audioTranscript.orEmpty(),
            events = listOf(
                ProcessingEvent(
                    title = "请求开始",
                    detail = when {
                        !audioTranscript.isNullOrBlank() ->
                            "已创建处理记录（含 ${audioTranscript.length} 字语音转写）"
                        !notice.isNullOrBlank() -> "已创建处理记录（语音不可用：$notice）"
                        else -> "已创建处理记录"
                    }
                )
            )
        )
        return baseResult to captured
    }

    override fun prepareRegenerationBaseResult(
        existingResult: ProcessingResult,
        models: ProcessingPipeline.ResolvedModels,
        bitmaps: List<Bitmap>,
        detail: String
    ): Pair<ProcessingResult, CapturedImages> {
        val capturedImages = CapturedImages(
            historyId = existingResult.id,
            bitmaps = bitmaps,
            screenshotPaths = existingResult.allScreenshotPaths
        )
        val baseResult = existingResult.copy(
            assistantName = models.assistant.name,
            route = models.route,
            status = ProcessingStatus.RUNNING,
            modelSummary = modelSummaryOf(models),
            detail = detail,
            extractedText = "",
            answer = existingResult.latestAnswerText(),
            automationThought = "",
            automationAction = null,
            events = listOf(ProcessingEvent(title = "重新生成开始", detail = "沿用原截图重新生成")),
            checkpoints = emptyList()
        )
        return baseResult to capturedImages
    }

    override suspend fun runAnswerWorkflow(
        models: ProcessingPipeline.ResolvedModels,
        capturedImages: CapturedImages,
        onOcrDelta: suspend (String) -> Unit,
        onAnswerDelta: suspend (String) -> Unit,
        onProgressEvent: suspend (ProcessingEvent) -> Unit,
        audioTranscript: String?
    ): AnswerWorkflowOutput {
        val ctx = WorkflowContext(workflowId = capturedImages.historyId)
        // 账号通道优先分支（无 API 或用户勾选优先）：直接看图作答，不先 OCR、不做模型校验。
        // 本地题库仍优先，先用语音转写文本查库。
        val audioQuery = audioTranscript?.takeIf { it.isNotBlank() }
        lookupLocalQuestionBank(audioQuery)?.let { bankHit ->
            onProgressEvent(bankHit.progressEvent())
            onAnswerDelta(bankHit.entry.formattedAnswer())
            return bankAnswerOutput(bankHit, capturedImages, null, ctx)
        }
        tryAccountChannel(models, audioQuery, capturedImages)?.let { accountAnswer ->
            onProgressEvent(
                ProcessingEvent(
                    title = "账号通道作答",
                    detail = "已通过${accountAnswer.channel.vendor.displayName}账号返回答案，未调用模型"
                )
            )
            onAnswerDelta(accountAnswer.answer)
            return accountAnswerOutput(accountAnswer, capturedImages, null, ctx)
        }
        val ocrOutput = if (models.route == ProcessingRoute.OCR_THEN_LLM) {
            pipeline.validateOcrThenLlmModels(models)
            val result = workflowRunner.runNode(
                OcrNode(unifiedClient = unifiedClient, localOcrManager = localOcrManager),
                OcrNodeInput(capturedImages = capturedImages, models = models),
                ctx
            )
            onOcrDelta(result.output.text)
            result.output
        } else {
            pipeline.validateVisionModels(models)
            null
        }
        // 本地题库优先：OCR 文本或语音转写不为空时先查题库，命中直接返回答案，不调 LLM。
        // 视觉模式无文本时跳过（bankQuery 为 null），不做额外 OCR。
        val bankQuery = ocrOutput?.text?.takeIf { it.isNotBlank() }
            ?: audioTranscript?.takeIf { it.isNotBlank() }
        val bankHit = lookupLocalQuestionBank(bankQuery)
        if (bankHit != null) {
            val bankAnswer = bankHit.entry.formattedAnswer()
            onProgressEvent(bankHit.progressEvent())
            onAnswerDelta(bankAnswer)
            return bankAnswerOutput(bankHit, capturedImages, ocrOutput, ctx)
        }
        // 文档知识库：题库没命中时，按关键词召回相关段落，随提示词一起发给模型。
        val documentContext = lookupDocumentContext(bankQuery)
        if (!documentContext.isNullOrBlank()) {
            onProgressEvent(
                ProcessingEvent(
                    title = "文档知识库已引用",
                    detail = "已把相关资料（${documentContext.length} 字）发给模型参考"
                )
            )
        }
        val answerNode = AnswerAgentNode(
            unifiedClient = unifiedClient,
            onAnswerDelta = onAnswerDelta
        )
        val answerResult = workflowRunner.runNode(
            answerNode,
            AnswerNodeInput(
                capturedImages = capturedImages,
                models = models,
                ocrOutput = ocrOutput,
                audioTranscript = audioTranscript,
                documentContext = documentContext
            ),
            ctx
        )
        return AnswerWorkflowOutput(
            capturedImages = capturedImages,
            ocrOutput = ocrOutput,
            answerOutput = answerResult.output,
            checkpoints = ctx.checkpoints()
        )
    }

    override suspend fun runAutomationWorkflow(
        models: ProcessingPipeline.ResolvedModels,
        capturedImages: CapturedImages,
        onOcrDelta: suspend (String) -> Unit,
        onThoughtDelta: suspend (String) -> Unit,
        onProgressEvent: suspend (ProcessingEvent) -> Unit,
        audioTranscript: String?
    ): AutomationWorkflowOutput {
        val ctx = WorkflowContext(workflowId = capturedImages.historyId)
        val ocrOutput = if (models.route == ProcessingRoute.OCR_THEN_LLM) {
            pipeline.validateOcrThenLlmModels(models)
            val result = workflowRunner.runNode(
                OcrNode(unifiedClient = unifiedClient, localOcrManager = localOcrManager),
                OcrNodeInput(capturedImages = capturedImages, models = models),
                ctx
            )
            onOcrDelta(result.output.text)
            result.output
        } else {
            pipeline.validateVisionModels(models)
            null
        }
        // 本地题库优先：与 runAnswerWorkflow 相同，命中直接把答案作为自动动作返回，不调 LLM。
        val bankQuery = ocrOutput?.text?.takeIf { it.isNotBlank() }
            ?: audioTranscript?.takeIf { it.isNotBlank() }
        val bankHit = lookupLocalQuestionBank(bankQuery)
        if (bankHit != null) {
            val bankAutomationResult = bankHit.toAutomationResult()
            onProgressEvent(bankHit.progressEvent())
            onThoughtDelta(bankAutomationResult.thought)
            return AutomationWorkflowOutput(
                capturedImages = capturedImages,
                ocrOutput = ocrOutput,
                automationOutput = AutomationNodeOutput(
                    automationResult = bankAutomationResult,
                    searchOutcome = null,
                    toolTraceSummary = "local_question_bank"
                ),
                checkpoints = ctx.checkpoints()
            )
        }
        val automationNode = AutomationAgentNode(
            unifiedClient = unifiedClient,
            onThoughtDelta = onThoughtDelta,
            onProgressEvent = onProgressEvent,
            // 联网搜索已下架：只挂自动作答工具，不挂搜索工具。
            toolsProvider = { automationAgentTools() }
        )
        val automationResult = workflowRunner.runNode(
            automationNode,
            AutomationNodeInput(
                capturedImages = capturedImages,
                models = models,
                ocrOutput = ocrOutput,
                audioTranscript = audioTranscript
            ),
            ctx
        )
        return AutomationWorkflowOutput(
            capturedImages = capturedImages,
            ocrOutput = ocrOutput,
            automationOutput = automationResult.output,
            checkpoints = ctx.checkpoints()
        )
    }

    override fun buildAnswerResult(
        base: ProcessingResult,
        models: ProcessingPipeline.ResolvedModels,
        output: AnswerWorkflowOutput,
        progressEvents: List<ProcessingEvent>
    ): ProcessingResult {
        val events = base.events.toMutableList()
        output.ocrOutput?.let {
            events += ProcessingEvent(title = "OCR 完成", detail = "已提取 ${it.text.length} 个字符")
        }
        events += progressEvents
        if (progressEvents.none { it.title.startsWith("联网搜索") }) {
            buildSearchEvent(output.answerOutput.searchOutcome)?.let(events::add)
        }
        events += ProcessingEvent(title = "答案完成", detail = "已生成 ${output.answerOutput.answer.length} 个字符")
        return base.copy(
            status = ProcessingStatus.SUCCESS,
            detail = "处理完成",
            extractedText = output.ocrOutput?.text ?: base.audioTranscript,
            answer = output.answerOutput.answer,
            answerVersions = listOf(AnswerVersion(output.answerOutput.answer)),
            events = events,
            lastSearchAtMillis = output.answerOutput.searchOutcome?.takeIf { it.performed }?.let { System.currentTimeMillis() },
            lastSearchQuery = output.answerOutput.searchOutcome?.keywords,
            checkpoints = output.checkpoints.toProcessingCheckpointSummaries()
        )
    }

    override fun buildAutomationResult(
        base: ProcessingResult,
        models: ProcessingPipeline.ResolvedModels,
        output: AutomationWorkflowOutput,
        progressEvents: List<ProcessingEvent>
    ): Pair<AutomationActionRecord?, ProcessingResult> {
        val events = base.events.toMutableList()
        output.ocrOutput?.let {
            events += ProcessingEvent(title = "OCR 完成", detail = "已提取 ${it.text.length} 个字符")
        }
        events += progressEvents
        if (progressEvents.none { it.title.startsWith("联网搜索") }) {
            buildSearchEvent(output.automationOutput.searchOutcome)?.let(events::add)
        }
        val action = output.automationOutput.automationResult.action
        events += if (action != null) {
            ProcessingEvent(
                title = "工具动作完成",
                detail = "${action.type}: ${action.text}"
            )
        } else {
            ProcessingEvent(
                title = "未收到有效工具调用",
                detail = "已保留模型原始输出"
            )
        }
        val result = base.copy(
            status = ProcessingStatus.SUCCESS,
            detail = "自动处理完成",
            extractedText = output.ocrOutput?.text.orEmpty(),
            answer = "",
            automationThought = output.automationOutput.automationResult.thought,
            automationAction = action,
            automationActionDelivery = if (action == null) {
                AutomationActionDelivery.COMPLETED
            } else {
                AutomationActionDelivery.PENDING
            },
            events = events,
            lastSearchAtMillis = output.automationOutput.searchOutcome?.takeIf { it.performed }?.let { System.currentTimeMillis() },
            lastSearchQuery = output.automationOutput.searchOutcome?.keywords,
            checkpoints = output.checkpoints.toProcessingCheckpointSummaries()
        )
        return action to result
    }
}
