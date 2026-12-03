package `fun`.kirari.hanako.solve.workflow

import android.content.Context
import android.graphics.Bitmap
import `fun`.kirari.hanako.core.data.ModelProviderConfig
import `fun`.kirari.hanako.core.data.ModelSelection
import `fun`.kirari.hanako.core.data.document.DocumentHit
import `fun`.kirari.hanako.core.data.document.DocumentRepository
import `fun`.kirari.hanako.core.data.document.formatDocumentContext
import `fun`.kirari.hanako.core.data.questionbank.QuestionBankHit
import `fun`.kirari.hanako.core.data.questionbank.QuestionBankRepository
import `fun`.kirari.hanako.core.data.verification.AI_BASE_CONFIDENCE
import `fun`.kirari.hanako.core.data.verification.aiOnlyExtraSelections
import `fun`.kirari.hanako.core.data.verification.SourceAnswer
import `fun`.kirari.hanako.core.data.verification.VerificationResult
import `fun`.kirari.hanako.core.data.verification.VerificationStatus
import `fun`.kirari.hanako.core.data.verification.VerificationSource
import `fun`.kirari.hanako.core.data.verification.bankConfidence
import `fun`.kirari.hanako.core.data.verification.documentConfidence
import `fun`.kirari.hanako.core.data.verification.extractOption
import `fun`.kirari.hanako.core.data.verification.VerifiedOutcome
import `fun`.kirari.hanako.core.data.verification.verifyCandidates
import `fun`.kirari.hanako.core.debug.AppDebugLogStore
import `fun`.kirari.hanako.core.model.AnswerVersion
import `fun`.kirari.hanako.core.model.AutomationActionRecord
import `fun`.kirari.hanako.core.model.AutomationActionDelivery
import `fun`.kirari.hanako.core.model.ProcessingEvent
import `fun`.kirari.hanako.core.model.ProcessingResult
import `fun`.kirari.hanako.core.model.ProcessingRoute
import `fun`.kirari.hanako.core.model.ProcessingStatus
import `fun`.kirari.hanako.core.model.latestAnswerText
import `fun`.kirari.hanako.core.network.UnifiedLLMClient
import `fun`.kirari.hanako.platform.capture.ocr.LocalOcrManager
import `fun`.kirari.hanako.solve.model.AutomationResult
import `fun`.kirari.hanako.solve.model.bubbleLettersAction
import `fun`.kirari.hanako.solve.model.clipboardAction
import `fun`.kirari.hanako.solve.workflow.ProcessingPipeline
import `fun`.kirari.hanako.solve.workflow.WorkflowContext
import `fun`.kirari.hanako.solve.workflow.WorkflowRunner
import `fun`.kirari.llm.core.LlmEvent
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** 按选项做自动动作：选项字母/对错上球，否则写剪贴板。 */
internal fun actionForOption(option: String): AutomationActionRecord {
    val bubblePattern = Regex("^[A-Za-z]{1,8}$|^(对|错|√|×)$")
    return if (bubblePattern.matches(option)) {
        bubbleLettersAction(option.uppercase())
    } else {
        clipboardAction(option)
    }
}

/**
 * 对自动动作做交叉验证（纯函数，不调模型/不读仓库，可 JVM 单测）。
 *
 * 复用 [verifyCandidates] 投票，不另写一套：开关关闭、候选不足 2 路时不验证，
 * 原动作不变；有推荐选项时动作换成推荐选项（共识否则最高可信度，同分按
 * 题库 > 文档 > AI 破平，见 verifyCandidates）；推荐选项为空（如非选择题）
 * 时动作不变，但仍返回验证结论供结果页展示。
 */
internal fun verifiedAutomationResult(
    verificationEnabled: Boolean,
    candidates: List<SourceAnswer>,
    original: AutomationResult
): Pair<AutomationResult, VerifiedOutcome?> {
    if (!verificationEnabled || candidates.size < 2) return original to null
    val outcome = verifyCandidates(candidates)
    val option = outcome.verification.recommendedOption ?: return original to outcome
    val verifiedAction = actionForOption(option)
    if (verifiedAction == original.action) return original to outcome
    return original.copy(action = verifiedAction) to outcome
}

internal class HanakoWorkflowFactory(
    appContext: Context,
    private val unifiedClient: UnifiedLLMClient,
    private val localOcrManager: LocalOcrManager,
    private val pipeline: ProcessingPipeline,
    private val workflowRunner: WorkflowRunner = WorkflowRunner(),
    private val questionBankRepository: QuestionBankRepository? = null,
    /** 本地题库总开关（AppSettings.questionBankEnabled），未提供时默认开启。 */
    private val questionBankEnabledProvider: (suspend () -> Boolean)? = null,
    /** 交叉验证总开关（AppSettings.verificationEnabled），未提供时默认开启。 */
    private val verificationEnabledProvider: (suspend () -> Boolean)? = null,
    /** AI 交叉核验模型配置（AppSettings.verificationAiModels），未提供时为空。 */
    private val verificationAiModelsProvider: (suspend () -> List<ModelSelection>)? = null,
    /** 全部提供方（按 id 解析额外核验模型），未提供时只认主模型所在提供方。 */
    private val providersProvider: (suspend () -> List<ModelProviderConfig>)? = null,
    /** 文档知识库（未提供或未上传文档时不走文档召回）。 */
    private val documentRepository: DocumentRepository? = null
) : HanakoWorkflowEngine {
    private val capturePersistNode = CapturePersistNode(appContext)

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
     * 文档知识库检索：用 OCR 文本或语音转写文本按关键词召回相关段落。
     * 没上传文档、没命中时返回空列表。视觉模式（MULTIMODAL_DIRECT）无文本时跳过，不做额外 OCR。
     */
    private suspend fun lookupDocumentHits(queryText: String?): List<DocumentHit> {
        val text = queryText?.trim().orEmpty()
        if (text.isBlank()) return emptyList()
        val repository = documentRepository ?: return emptyList()
        val hits = runCatching { repository.findRelevant(text) }.getOrNull().orEmpty()
        if (hits.isNotEmpty()) {
            AppDebugLogStore.i(
                "HanakoWorkflow",
                "文档知识库命中 ${hits.size} 段（${hits.sumOf { it.chunk.text.length }} 字）"
            )
        }
        return hits
    }

    /** 把召回段落拼成给模型的参考资料；无命中时返回 null。 */
    private fun documentContextOf(hits: List<DocumentHit>): String? {
        if (hits.isEmpty()) return null
        return formatDocumentContext(hits)
    }

    private suspend fun verificationEnabled(): Boolean =
        verificationEnabledProvider?.invoke() ?: true

    /** 本次作答的 AI 提供方与模型（与 AnswerAgentNode 取模型的方式一致）。 */
    private fun aiProviderAndModel(models: ProcessingPipeline.ResolvedModels): Pair<ModelProviderConfig?, String> =
        when (models.route) {
            ProcessingRoute.OCR_THEN_LLM -> models.textProvider to models.textModel
            ProcessingRoute.MULTIMODAL_DIRECT,
            ProcessingRoute.AUDIO_AND_SCREEN -> models.visionProvider to models.visionModel
        }

    private fun isAiAvailable(models: ProcessingPipeline.ResolvedModels): Boolean {
        val (provider, model) = aiProviderAndModel(models)
        return provider != null && model.isNotBlank()
    }

    /** 单次非流式模型调用（只收文本，用于文档独立答案）。 */
    private suspend fun collectModelText(
        provider: ModelProviderConfig,
        model: String,
        systemPrompt: String,
        userPrompt: String,
        models: ProcessingPipeline.ResolvedModels
    ): String {
        val text = StringBuilder()
        unifiedClient.stream(
            provider = provider,
            model = model,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            firstDeltaTimeoutMillis = models.firstDeltaTimeoutMillis,
            trustAllHttpsCertificates = models.trustAllHttpsCertificates
        ).collect { event ->
            if (event is LlmEvent.TextDelta) text.append(event.text)
        }
        return text.toString()
    }

    /** 本地题库那路的独立答案。 */
    private fun bankCandidate(bankHit: QuestionBankHit): SourceAnswer =
        SourceAnswer(
            source = VerificationSource.LOCAL_BANK,
            answerText = bankHit.entry.formattedAnswer(),
            option = extractOption(bankHit.entry.answer),
            confidence = bankConfidence(bankHit.score)
        )

    /** AI 主答案那路的独立答案。 */
    private fun aiCandidate(answerText: String): SourceAnswer =
        SourceAnswer(
            source = VerificationSource.AI,
            answerText = answerText.trim(),
            option = extractOption(answerText),
            confidence = AI_BASE_CONFIDENCE
        )

    /**
     * 文档那路的独立答案：用已召回段落调一次“只按资料回答”的文本模型调用；
     * 无模型配置、调用失败或返回空时，回退到从召回段落里用正则抽选项
     * （置信度打折并标注“段落抽取”；抽不到选项时用首段原文当答案）。
     */
    private suspend fun documentAnswer(
        models: ProcessingPipeline.ResolvedModels,
        query: String,
        hits: List<DocumentHit>
    ): SourceAnswer? {
        if (hits.isEmpty()) return null
        val context = formatDocumentContext(hits)
        val topScore = hits.maxOf { it.score }
        val (provider, model) = aiProviderAndModel(models)
        if (provider != null && model.isNotBlank()) {
            val answer = runCatching {
                collectModelText(
                    provider = provider,
                    model = model,
                    systemPrompt = "你是题目解答助手。只根据下面提供的资料回答，不要用资料以外的知识。" +
                        "如果资料中没有答案，只回答“资料中没有”。回答先给出答案选项" +
                        "（单选填一个字母如 A，多选填 AB，对错填 对或错；非选择题直接写答案），再简要说明依据。",
                    userPrompt = "题目：\n$query\n\n资料：\n$context",
                    models = models
                )
            }.getOrNull()?.trim().orEmpty()
            if (answer.isNotBlank()) {
                return SourceAnswer(
                    source = VerificationSource.DOCUMENT,
                    answerText = answer,
                    option = extractOption(answer),
                    confidence = documentConfidence(topScore, extractedFallback = false)
                )
            }
        }
        val extracted = hits.firstNotNullOfOrNull { extractOption(it.chunk.text) }
        return if (extracted != null) {
            val chunkText = hits.first { extractOption(it.chunk.text) == extracted }.chunk.text
            SourceAnswer(
                source = VerificationSource.DOCUMENT,
                answerText = "选项 $extracted（段落抽取）\n${chunkText.take(300)}",
                option = extracted,
                confidence = documentConfidence(topScore, extractedFallback = true),
                note = "段落抽取"
            )
        } else {
            SourceAnswer(
                source = VerificationSource.DOCUMENT,
                answerText = hits.first().chunk.text,
                option = null,
                confidence = documentConfidence(topScore, extractedFallback = true),
                note = "段落抽取"
            )
        }
    }

    private suspend fun verificationAiModels(): List<ModelSelection> =
        verificationAiModelsProvider?.invoke().orEmpty()

    /**
     * AI-only 模式的额外 AI 候选（作答与自动两路共用的组装函数）。
     *
     * 只有题库与文档都无候选时才调额外模型；有题库/文档候选时直接返回空列表，
     * 不多花 token。每个额外模型用 [collectModelText] 独立调一次文本调用，
     * 问题文本与主答案同一份：OCR/语音路线用查询文本；多模态直出用模型思考
     * 复述当查询文本（思考里一般会复述题干），不额外做 OCR；图片本身不传
     * 给额外模型——多模态直出下额外模型只能看到思考复述，看不到原图，
     * 质量不如直接看图的模型，这是已知限制。额外调用并行跑，单个失败/
     * 返回空时跳过该路，不让整个验证失败；超时/失败也不阻塞主答案返回。
     */
    private suspend fun collectExtraAiCandidates(
        models: ProcessingPipeline.ResolvedModels,
        query: String?,
        hasBankCandidate: Boolean,
        hasDocumentCandidate: Boolean
    ): List<SourceAnswer> {
        val text = query?.trim().orEmpty()
        if (text.isBlank()) return emptyList()
        val (mainProvider, mainModel) = aiProviderAndModel(models)
        val selections = aiOnlyExtraSelections(
            hasBankCandidate = hasBankCandidate,
            hasDocumentCandidate = hasDocumentCandidate,
            mainProviderId = mainProvider?.id,
            mainModel = mainModel,
            configured = verificationAiModels()
        )
        if (selections.isEmpty()) return emptyList()
        val providers = buildList {
            providersProvider?.invoke()?.let { addAll(it) }
            mainProvider?.let { add(it) }
        }.distinctBy { it.id }
        return coroutineScope {
            selections.map { selection ->
                async {
                    val provider = providers.firstOrNull { it.id == selection.providerId }
                        ?: return@async null
                    runCatching {
                        collectModelText(
                            provider = provider,
                            model = selection.model,
                            systemPrompt = "你是题目解答助手。请回答下面的题目：先给出答案选项" +
                                "（单选填一个字母如 A，多选填 AB，对错填 对或错；非选择题直接写答案），" +
                                "再简要说明依据。",
                            userPrompt = "题目：\n$text",
                            models = models
                        ).trim()
                    }.getOrNull()?.takeIf { it.isNotBlank() }?.let { answer ->
                        SourceAnswer(
                            source = VerificationSource.AI,
                            label = "AI · ${selection.model}",
                            answerText = answer,
                            option = extractOption(answer),
                            confidence = AI_BASE_CONFIDENCE
                        )
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }

    private fun verificationSummaryText(verification: VerificationResult): String = when (verification.status) {
        VerificationStatus.ALL_AGREE ->
            "三路一致，推荐答案：${verification.recommendedOption ?: verification.recommendedAnswerText}"
        VerificationStatus.PARTIAL_AGREE ->
            "部分一致，推荐答案：${verification.recommendedOption ?: verification.recommendedAnswerText}"
        VerificationStatus.ALL_CONFLICT ->
            "三路冲突，推荐可信度最高答案：${verification.recommendedOption ?: verification.recommendedAnswerText}"
        VerificationStatus.NO_CHOICE ->
            "已交叉验证（非选择题），推荐答案见验证卡片"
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
        // 语音先查题库：只有题库一路可用（无文档、无 AI）时保留原快速返回，不调模型；
        // 否则走交叉验证（题库 + 文档 + AI 三路收集）。
        val audioQuery = audioTranscript?.takeIf { it.isNotBlank() }
        val audioBankHit = audioQuery?.let { lookupLocalQuestionBank(it) }
        if (audioBankHit != null) {
            val docHits = lookupDocumentHits(audioQuery)
            val sourceCount = 1 +
                (if (docHits.isNotEmpty()) 1 else 0) +
                (if (isAiAvailable(models)) 1 else 0)
            if (!verificationEnabled() || sourceCount < 2) {
                onProgressEvent(audioBankHit.progressEvent())
                onAnswerDelta(audioBankHit.entry.formattedAnswer())
                return bankAnswerOutput(audioBankHit, capturedImages, null, ctx)
            }
            return runVerifiedAnswerWorkflow(
                models = models,
                capturedImages = capturedImages,
                ctx = ctx,
                bankHit = audioBankHit,
                docHits = docHits,
                query = audioQuery,
                ocrOutput = null,
                audioTranscript = audioTranscript,
                onAnswerDelta = onAnswerDelta,
                onProgressEvent = onProgressEvent
            )
        }
        val ocrOutput = if (models.route == ProcessingRoute.OCR_THEN_LLM) {
            // OCR 这步只需要 OCR 模型；文本模型只在真正调 AI 时才需要——
            // 交叉验证可能只有题库 + 文档两路，不调模型也能完成。
            if (!models.usingLocalOcr && (models.ocrProvider == null || models.ocrModel.isBlank())) {
                error("请先在模型设置中配置 OCR 模型")
            }
            val result = workflowRunner.runNode(
                OcrNode(unifiedClient = unifiedClient, localOcrManager = localOcrManager),
                OcrNodeInput(capturedImages = capturedImages, models = models),
                ctx
            )
            onOcrDelta(result.output.text)
            result.output
        } else {
            // 视觉模式不做 OCR：视觉模型只在真正调 AI 时才验，
            // 题库 / 文档检索不需要模型。
            null
        }
        // 本地题库、文档、AI 三路收集：可用来源 ≥2 且开关开启时走交叉验证，
        // 否则保留原行为（题库命中直接返回、不调模型；否则单次模型作答）。
        // AI-only 模式：题库与文档都无候选时，配置的额外 AI 模型也算一路来源。
        val bankQuery = ocrOutput?.text?.takeIf { it.isNotBlank() }
            ?: audioTranscript?.takeIf { it.isNotBlank() }
        val bankHit = lookupLocalQuestionBank(bankQuery)
        val docHits = lookupDocumentHits(bankQuery)
        val aiOnlyExtras = if (bankHit == null && docHits.isEmpty() && isAiAvailable(models)) {
            val (mainProvider, mainModel) = aiProviderAndModel(models)
            aiOnlyExtraSelections(
                hasBankCandidate = false,
                hasDocumentCandidate = false,
                mainProviderId = mainProvider?.id,
                mainModel = mainModel,
                configured = verificationAiModels()
            )
        } else {
            emptyList()
        }
        val sourceCount = (if (bankHit != null) 1 else 0) +
            (if (docHits.isNotEmpty()) 1 else 0) +
            (if (isAiAvailable(models)) 1 else 0) +
            (if (aiOnlyExtras.isNotEmpty()) 1 else 0)
        if (verificationEnabled() && sourceCount >= 2) {
            return runVerifiedAnswerWorkflow(
                models = models,
                capturedImages = capturedImages,
                ctx = ctx,
                bankHit = bankHit,
                docHits = docHits,
                query = bankQuery,
                ocrOutput = ocrOutput,
                audioTranscript = audioTranscript,
                onAnswerDelta = onAnswerDelta,
                onProgressEvent = onProgressEvent
            )
        }
        if (bankHit != null) {
            val bankAnswer = bankHit.entry.formattedAnswer()
            onProgressEvent(bankHit.progressEvent())
            onAnswerDelta(bankAnswer)
            return bankAnswerOutput(bankHit, capturedImages, ocrOutput, ctx)
        }
        // 文档知识库：题库没命中时，按关键词召回相关段落，随提示词一起发给模型。
        val documentContext = documentContextOf(docHits)
        if (!documentContext.isNullOrBlank()) {
            onProgressEvent(
                ProcessingEvent(
                    title = "文档知识库已引用",
                    detail = "已把相关资料（${documentContext.length} 字）发给模型参考"
                )
            )
        }
        // 单次模型作答（非验证路径）：到这里才真正需要 AI 模型，验一次。
        if (models.route == ProcessingRoute.OCR_THEN_LLM) {
            pipeline.validateOcrThenLlmModels(models)
        } else {
            pipeline.validateVisionModels(models)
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

    /**
     * 交叉验证作答：收集题库 / 文档 / AI 三路独立答案后投票。
     * 只有可用来源 ≥2 时才进入（调用方已判断）；AI 不可用时只验证题库 + 文档，
     * 不额外调模型。主答案取推荐答案全文。
     */
    private suspend fun runVerifiedAnswerWorkflow(
        models: ProcessingPipeline.ResolvedModels,
        capturedImages: CapturedImages,
        ctx: WorkflowContext,
        bankHit: QuestionBankHit?,
        docHits: List<DocumentHit>,
        query: String?,
        ocrOutput: OcrNodeOutput?,
        audioTranscript: String?,
        onAnswerDelta: suspend (String) -> Unit,
        onProgressEvent: suspend (ProcessingEvent) -> Unit
    ): AnswerWorkflowOutput {
        val candidates = mutableListOf<SourceAnswer>()
        bankHit?.let {
            candidates += bankCandidate(it)
            onProgressEvent(it.progressEvent())
        }
        val documentContext = documentContextOf(docHits)
        if (!documentContext.isNullOrBlank()) {
            onProgressEvent(
                ProcessingEvent(
                    title = "文档知识库已引用",
                    detail = "已把相关资料（${documentContext.length} 字）发给模型参考"
                )
            )
        }
        var aiAnswer: String? = null
        if (isAiAvailable(models)) {
            onProgressEvent(
                ProcessingEvent(
                    title = "正在交叉验证",
                    detail = "已收集 ${candidates.size} 路答案，正在请模型作答"
                )
            )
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
            aiAnswer = answerResult.output.answer
            if (!aiAnswer.isNullOrBlank()) candidates += aiCandidate(aiAnswer)
        }
        // 文档独立答案（模型只按资料回答；无模型时段落抽取回退）。
        documentAnswer(models, query.orEmpty(), docHits)?.let { candidates += it }
        // AI-only 模式：题库与文档都无候选时，额外 AI 模型各独立作答一次再投票。
        // 有题库/文档候选时不调（省 token）；多模态直出无查询文本时也跳过
        // （问题只在图片里，额外模型不收图片，见 collectExtraAiCandidates 注释）。
        candidates += collectExtraAiCandidates(
            models = models,
            query = query,
            hasBankCandidate = bankHit != null,
            hasDocumentCandidate = docHits.isNotEmpty()
        )
        val outcome = verifyCandidates(candidates)
        val recommendedText = outcome.verification.recommendedAnswerText
        if (aiAnswer.isNullOrBlank() && recommendedText.isNotBlank()) {
            // 无 AI 流式输出时（如只有题库 + 文档），把推荐答案推给悬浮窗实时显示。
            onAnswerDelta(recommendedText)
        }
        onProgressEvent(
            ProcessingEvent(
                title = "交叉验证完成",
                detail = verificationSummaryText(outcome.verification)
            )
        )
        return AnswerWorkflowOutput(
            capturedImages = capturedImages,
            ocrOutput = ocrOutput,
            answerOutput = AnswerNodeOutput(
                answer = recommendedText.ifBlank { aiAnswer.orEmpty() },
                searchOutcome = null,
                messageTraceSummary = "verified"
            ),
            checkpoints = ctx.checkpoints(),
            verifiedAnswers = outcome.answers,
            verification = outcome.verification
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
            // 与 runAnswerWorkflow 相同：OCR 这步只需要 OCR 模型，
            // 题库 + 文档交叉验证不调模型也能完成，全量模型校验推迟到真正跑自动化模型前。
            if (!models.usingLocalOcr && (models.ocrProvider == null || models.ocrModel.isBlank())) {
                error("请先在模型设置中配置 OCR 模型")
            }
            val result = workflowRunner.runNode(
                OcrNode(unifiedClient = unifiedClient, localOcrManager = localOcrManager),
                OcrNodeInput(capturedImages = capturedImages, models = models),
                ctx
            )
            onOcrDelta(result.output.text)
            result.output
        } else {
            null
        }
        // 本地题库优先：与 runAnswerWorkflow 相同，命中直接把答案作为自动动作返回，不调 LLM。
        // 但题库 + 文档两路都可用且验证开启时，先交叉验证再决定动作。
        val bankQuery = ocrOutput?.text?.takeIf { it.isNotBlank() }
            ?: audioTranscript?.takeIf { it.isNotBlank() }
        val bankHit = lookupLocalQuestionBank(bankQuery)
        if (bankHit != null) {
            val docHits = lookupDocumentHits(bankQuery)
            if (verificationEnabled() && docHits.isNotEmpty()) {
                val docCandidate = documentAnswer(models, bankQuery.orEmpty(), docHits)
                val candidates = listOfNotNull(bankCandidate(bankHit), docCandidate)
                if (candidates.size >= 2) {
                    val outcome = verifyCandidates(candidates)
                    val option = outcome.verification.recommendedOption
                    val action = if (option != null) actionForOption(option)
                    else bankHit.toAutomationResult().action
                    onProgressEvent(
                        ProcessingEvent(
                            title = "交叉验证完成",
                            detail = verificationSummaryText(outcome.verification)
                        )
                    )
                    onThoughtDelta("交叉验证：${verificationSummaryText(outcome.verification)}")
                    return AutomationWorkflowOutput(
                        capturedImages = capturedImages,
                        ocrOutput = ocrOutput,
                        automationOutput = AutomationNodeOutput(
                            automationResult = AutomationResult(
                                thought = "交叉验证：${verificationSummaryText(outcome.verification)}",
                                action = action
                            ),
                            searchOutcome = null,
                            toolTraceSummary = "verified_local_and_document"
                        ),
                        checkpoints = ctx.checkpoints(),
                        verifiedAnswers = outcome.answers,
                        verification = outcome.verification
                    )
                }
            }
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
        // 跑自动化模型前才验全量模型配置（题库命中 / 题库+文档验证已在前面处理完）。
        if (models.route == ProcessingRoute.OCR_THEN_LLM) {
            pipeline.validateOcrThenLlmModels(models)
        } else {
            pipeline.validateVisionModels(models)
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
        // 自动化模型跑完后再验证：题库 / 文档 / AI 三路收集后投票，复用
        // runAnswerWorkflow 的同一套 verifyCandidates（不另写投票）。
        // 查询文本优先用 OCR/语音文本；多模态直出没有文本时，用模型自己的思考
        // 复述当查询（思考里一般会复述题干，题库包含匹配、文档关键词召回都能用；
        // 多模态直出不额外做 OCR，AI 跑之前的文档召回仍按原样跳过）。
        var finalAutomationResult = automationResult.output.automationResult
        var verifiedAnswers: List<SourceAnswer> = emptyList()
        var verification: VerificationResult? = null
        val verifyEnabled = verificationEnabled()
        if (verifyEnabled) {
            val verificationQuery = bankQuery
                ?: finalAutomationResult.thought.takeIf { it.isNotBlank() }
            if (!verificationQuery.isNullOrBlank()) {
                // 多模态直出：AI 跑之前没文本可查，现在用思考复述补查一次题库。
                // OCR/语音路线前面已查过且未命中，重复查不到，不再查。
                val postBankHit = if (bankQuery == null) {
                    lookupLocalQuestionBank(verificationQuery)
                } else {
                    null
                }
                val docHits = lookupDocumentHits(verificationQuery)
                val candidates = mutableListOf<SourceAnswer>()
                postBankHit?.let { candidates += bankCandidate(it) }
                documentAnswer(models, verificationQuery, docHits)?.let { candidates += it }
                val aiText = finalAutomationResult.action?.text
                    ?: finalAutomationResult.thought
                // AI 那路的选项以工具调用的动作为准（多模态直出里就是上球字母），
                // 没动作时才从思考文本里抽。
                val aiOption = extractOption(finalAutomationResult.action?.text)
                    ?: extractOption(finalAutomationResult.thought)
                if (aiText.isNotBlank()) {
                    candidates += SourceAnswer(
                        source = VerificationSource.AI,
                        answerText = finalAutomationResult.thought.ifBlank { aiText },
                        option = aiOption,
                        confidence = AI_BASE_CONFIDENCE
                    )
                }
                // AI-only 模式：题库与文档都无候选时，额外 AI 模型各独立作答一次再投票。
                // 放在主 AI 候选之后：AI 之间同分破平时按候选顺序取第一个，即主答案优先。
                candidates += collectExtraAiCandidates(
                    models = models,
                    query = verificationQuery,
                    hasBankCandidate = postBankHit != null,
                    hasDocumentCandidate = docHits.isNotEmpty()
                )
                if (candidates.size >= 2) {
                    val (verifiedResult, outcome) = verifiedAutomationResult(
                        verificationEnabled = verifyEnabled,
                        candidates = candidates,
                        original = finalAutomationResult
                    )
                    verifiedAnswers = outcome?.answers.orEmpty()
                    verification = outcome?.verification
                    if (outcome != null) {
                        if (verifiedResult.action != finalAutomationResult.action) {
                            finalAutomationResult = verifiedResult.copy(
                                thought = "交叉验证：${verificationSummaryText(outcome.verification)}"
                            )
                        }
                        onProgressEvent(
                            ProcessingEvent(
                                title = "交叉验证完成",
                                detail = verificationSummaryText(outcome.verification)
                            )
                        )
                    }
                }
            }
        }
        return AutomationWorkflowOutput(
            capturedImages = capturedImages,
            ocrOutput = ocrOutput,
            automationOutput = AutomationNodeOutput(
                automationResult = finalAutomationResult,
                searchOutcome = automationResult.output.searchOutcome,
                toolTraceSummary = automationResult.output.toolTraceSummary
            ),
            checkpoints = ctx.checkpoints(),
            verifiedAnswers = verifiedAnswers,
            verification = verification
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
        // 交叉验证时主答案取推荐答案全文（buildAnswerResult 外的调用方只看 answer 字段）。
        val finalAnswer = output.verification?.recommendedAnswerText?.takeIf { it.isNotBlank() }
            ?: output.answerOutput.answer
        return base.copy(
            status = ProcessingStatus.SUCCESS,
            detail = "处理完成",
            extractedText = output.ocrOutput?.text ?: base.audioTranscript,
            answer = finalAnswer,
            answerVersions = listOf(AnswerVersion(finalAnswer)),
            verifiedAnswers = output.verifiedAnswers,
            verification = output.verification,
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
            verifiedAnswers = output.verifiedAnswers,
            verification = output.verification,
            events = events,
            lastSearchAtMillis = output.automationOutput.searchOutcome?.takeIf { it.performed }?.let { System.currentTimeMillis() },
            lastSearchQuery = output.automationOutput.searchOutcome?.keywords,
            checkpoints = output.checkpoints.toProcessingCheckpointSummaries()
        )
        return action to result
    }
}
