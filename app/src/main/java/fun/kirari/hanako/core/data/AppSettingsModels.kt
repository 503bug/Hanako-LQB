package `fun`.kirari.hanako.core.data

import `fun`.kirari.hanako.core.data.account.AccountChannelSettings
import `fun`.kirari.hanako.core.model.ProcessingResult
import `fun`.kirari.hanako.core.model.ProcessingRoute
import `fun`.kirari.hanako.core.model.withStableAnswerVersionIds
import `fun`.kirari.llm.core.ProviderKind
import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class ModelProviderConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "OpenAI Compatible",
    val kind: ProviderKind = ProviderKind.OPENAI_COMPATIBLE,
    val baseUrl: String = kind.defaultBaseUrl,
    val apiKey: String = "",
    val chatModel: String = "gpt-4o-mini",
    val visionModel: String = "gpt-4o",
    val ocrModel: String = "gpt-4.1-mini",
    val favoriteModels: List<String> = emptyList(),
    val enabled: Boolean = true
)

@Serializable
enum class ModelPurpose {
    OCR,
    TEXT,
    VISION,
    TRANSCRIPTION
}

@Serializable
data class ModelSelection(
    val providerId: String? = null,
    val model: String = ""
)

const val LOCAL_OCR_PROVIDER_ID = "__local_mlkit__"
const val LOCAL_OCR_MODEL_ID = "mlkit_chinese_ocr"
const val KIRARI_PROVIDER_ID = "__kirari_network__"

@Serializable
data class LocalOcrSettings(
    val installed: Boolean = false,
    val lastMessage: String? = null,
    val providerId: String = LOCAL_OCR_PROVIDER_ID,
    val modelId: String = LOCAL_OCR_MODEL_ID,
    val displayName: String = "ML Kit 中文 OCR"
)

val ProviderKind.displayName: String
    get() = when (this) {
        ProviderKind.OPENAI_COMPATIBLE -> "OpenAI Compatible"
        ProviderKind.OPENAI_RESPONSES -> "OpenAI Responses"
        ProviderKind.ANTHROPIC -> "Anthropic"
        ProviderKind.GOOGLE -> "Google Gemini"
        ProviderKind.KIRARI_NETWORK -> "The Kirari Network"
    }

val ProviderKind.defaultBaseUrl: String
    get() = when (this) {
        ProviderKind.OPENAI_COMPATIBLE -> "https://api.openai.com/v1"
        ProviderKind.OPENAI_RESPONSES -> "https://api.openai.com/v1"
        ProviderKind.ANTHROPIC -> "https://api.anthropic.com/v1"
        ProviderKind.GOOGLE -> "https://generativelanguage.googleapis.com/v1beta"
        ProviderKind.KIRARI_NETWORK -> ""
    }

val ProviderKind.requestPathSuffix: String
    get() = when (this) {
        ProviderKind.OPENAI_COMPATIBLE -> "/chat/completions"
        ProviderKind.OPENAI_RESPONSES -> "/responses"
        ProviderKind.ANTHROPIC -> "/messages"
        ProviderKind.GOOGLE -> "/models"
        ProviderKind.KIRARI_NETWORK -> "/api/llm/chat/completions"
    }

fun ModelProviderConfig.requestPreviewUrl(): String = "${baseUrl.trimEnd('/')}${kind.requestPathSuffix}"

fun creatableProviderKinds(): List<ProviderKind> = ProviderKind.entries.filterNot { it == ProviderKind.KIRARI_NETWORK }

fun isProtectedKirariProvider(providerId: String): Boolean = providerId == KIRARI_PROVIDER_ID

@Serializable
data class AssistantPreset(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val ocrPrompt: String,
    val textPrompt: String,
    val visionPrompt: String,
    val titleSummary: TitleSummarySettings = TitleSummarySettings()
)

@Serializable
enum class ScreenCaptureMethod {
    MEDIA_PROJECTION,
    SHIZUKU_ADB
}

/**
 * 单个悬浮球的外观。
 *
 * 「悬浮窗 2」复用同一个结构，只是由 [AutomationSettings.secondaryBubbleAppearance] 另一份实例承载，
 * 所以两颗球可以各自设置尺寸、透明度和配色。
 *
 * 颜色是 ARGB 整数而不是十六进制字符串：直接喂给 `GradientDrawable.setColor` / `setTextColor`，
 * 少一层解析，也避免用户输入非法颜色时崩在渲染路径上。
 */
@Serializable
data class BubbleAppearanceSettings(
    val bubbleDiameterDp: Float = DEFAULT_BUBBLE_DIAMETER_DP,
    val spinnerDiameterDp: Float = DEFAULT_SPINNER_DIAMETER_DP,
    val letterTextSizeDp: Float = DEFAULT_BUBBLE_LETTER_TEXT_SIZE_DP,
    val letterOpacity: Float = DEFAULT_BUBBLE_LETTER_OPACITY,
    val overallOpacity: Float = DEFAULT_BUBBLE_OPACITY,
    /** 录音倒计时胶囊的字号，和字母大小分开，避免把 `1:23` 撑出球体。 */
    val countdownTextSizeDp: Float = DEFAULT_COUNTDOWN_TEXT_SIZE_DP,
    /** 关闭时配色跟随状态（错误红、内录蓝、麦克风红…），开启后统一用下面三个颜色。 */
    val customColorsEnabled: Boolean = false,
    val backgroundColor: Int = DEFAULT_BUBBLE_BACKGROUND_COLOR,
    /** 图标与字母（含倒计时文字）的颜色。 */
    val contentColor: Int = DEFAULT_BUBBLE_CONTENT_COLOR,
    val borderColor: Int = DEFAULT_BUBBLE_BORDER_COLOR
)

const val DEFAULT_BUBBLE_DIAMETER_DP = 40f
const val DEFAULT_SPINNER_DIAMETER_DP = 50f
const val DEFAULT_BUBBLE_LETTER_TEXT_SIZE_DP = 28f
const val DEFAULT_BUBBLE_LETTER_OPACITY = 100f
const val DEFAULT_BUBBLE_OPACITY = 100f
const val MIN_BUBBLE_DIAMETER_DP = 0f
const val MAX_BUBBLE_DIAMETER_DP = 70f
const val MIN_SPINNER_DIAMETER_DP = 0f
const val MAX_SPINNER_DIAMETER_DP = 70f
const val MIN_BUBBLE_LETTER_TEXT_SIZE_DP = 8f
const val MAX_BUBBLE_LETTER_TEXT_SIZE_DP = 96f

const val DEFAULT_COUNTDOWN_TEXT_SIZE_DP = 18f
const val MIN_COUNTDOWN_TEXT_SIZE_DP = 8f
const val MAX_COUNTDOWN_TEXT_SIZE_DP = 44f

/** Material 3 的浅紫球体，和 Idle 状态默认配色一致。 */
const val DEFAULT_BUBBLE_BACKGROUND_COLOR = 0xFFD0BCFF.toInt()
const val DEFAULT_BUBBLE_CONTENT_COLOR = 0xFF381E72.toInt()
const val DEFAULT_BUBBLE_BORDER_COLOR = 0xFFFFFFFF.toInt()

/** 悬浮窗 2 的默认配色稍微偏粉，开了自定义配色就能一眼分清两颗球。 */
const val DEFAULT_SECONDARY_BUBBLE_BACKGROUND_COLOR = 0xFFFFD8E4.toInt()
const val DEFAULT_SECONDARY_BUBBLE_CONTENT_COLOR = 0xFF8C1D18.toInt()

@Serializable
data class AutomationSettings(
    val completionNotificationEnabled: Boolean = true,
    val autoModeTimeoutSeconds: Int = 30,
    val staticModeEnabled: Boolean = false,
    val staticIntraLetterGapMs: Int = 400,
    val staticInterLetterGapMs: Int = 1000,
    val bubbleMenuEnabled: Boolean = true,
    /** 悬浮窗 1：纯视觉（截图直接问多模态模型）。 */
    val bubbleAppearance: BubbleAppearanceSettings = BubbleAppearanceSettings(),
    /** 是否同时显示第二颗悬浮球。 */
    val multiBubbleEnabled: Boolean = false,
    /** 悬浮窗 2：语音+画面（内录/麦克风 + 截图）。 */
    val secondaryBubbleAppearance: BubbleAppearanceSettings = BubbleAppearanceSettings(
        backgroundColor = DEFAULT_SECONDARY_BUBBLE_BACKGROUND_COLOR,
        contentColor = DEFAULT_SECONDARY_BUBBLE_CONTENT_COLOR
    )
)

/**
 * 语音转写配置：只留一个开关。
 *
 * 服务器地址、接口路径、API Key、语种都不在这里存，全部取「模型设置」里
 * 选中的语音转写模型所属提供方：地址用提供方的 Base URL，Key 用提供方的 Key，
 * 路径固定走 OpenAI 兼容的 `/audio/transcriptions`，语种由服务端自动识别。
 * 模型为空时不发 model 字段，由服务端用默认模型。
 */
@Serializable
data class TranscriptionSettings(
    val enabled: Boolean = false
)

@Serializable
data class AppSettings(
    val schemaVersion: Int = StorageSchema.CURRENT_APP_DATA_VERSION,
    val providers: List<ModelProviderConfig> = listOf(defaultProvider()),
    val selectedProviderId: String? = providers.firstOrNull()?.id,
    val assistants: List<AssistantPreset> = defaultAssistants(),
    val selectedAssistantId: String? = assistants.firstOrNull()?.id,
    val processingRoute: ProcessingRoute = ProcessingRoute.OCR_THEN_LLM,
    val screenCaptureMethod: ScreenCaptureMethod = ScreenCaptureMethod.MEDIA_PROJECTION,
    val automation: AutomationSettings = AutomationSettings(),
    val trustAllHttpsCertificates: Boolean = false,
    val textModelSelection: ModelSelection = ModelSelection(),
    val visionModelSelection: ModelSelection = ModelSelection(),
    val ocrModelSelection: ModelSelection = ModelSelection(),
    /** 语音转写模型选择（提供方 + 模型 id，模型为空时不发 model 字段、由服务端用默认模型）。 */
    val transcriptionModelSelection: ModelSelection = ModelSelection(),
    val localOcr: LocalOcrSettings = LocalOcrSettings(),
    val transcription: TranscriptionSettings = TranscriptionSettings(),
    /** 本地题库总开关：关闭后作答链路跳过本地检索，直接走 LLM。 */
    val questionBankEnabled: Boolean = true,
    /** 账号通道（无 API Key 时用 App 账号答题）。 */
    val accountChannels: AccountChannelSettings = AccountChannelSettings(),
    val lastResult: ProcessingResult? = null,
    val history: List<ProcessingResult> = emptyList(),
    val historyGroups: List<HistoryGroup> = emptyList(),
    val historyMetadata: List<HistoryRecordMetadata> = emptyList()
)

fun defaultProvider(): ModelProviderConfig = ModelProviderConfig()

/** 新增提供方时可选的预设：只有自定义（填自己的网关地址、Key 与模型）。 */
enum class ProviderPreset(val label: String) {
    CUSTOM("自定义提供方")
}

/** 一个推荐模型：id 即填进模型选择器的 model 字段，label 是界面上给用户的说明。 */
data class RecommendedModel(val id: String, val label: String)

/**
 * 各提供方种类 × 各用途的推荐模型。
 *
 * 只列本应用确认能走通的：OpenAI 兼容网关（含各类中转/自定义网关）按 OpenAI 形态给；
 * Anthropic、Google 没有本应用可直接调用的 ASR 接口，转写返回空列表，
 * 界面会提示改用 OpenAI Compatible 提供方配 whisper 系模型。
 */
fun recommendedModels(kind: ProviderKind, purpose: ModelPurpose): List<RecommendedModel> = when (kind) {
    ProviderKind.OPENAI_COMPATIBLE, ProviderKind.OPENAI_RESPONSES -> when (purpose) {
        ModelPurpose.OCR -> listOf(
            RecommendedModel("qwen-vl-ocr", "推荐：公式/表格识别好"),
            RecommendedModel("gpt-4.1-mini", "推荐：快、便宜"),
            RecommendedModel("gpt-4o-mini", "通用 OCR")
        )
        ModelPurpose.TEXT -> listOf(
            RecommendedModel("gpt-4o-mini", "推荐：快、便宜"),
            RecommendedModel("gpt-4o", "推荐：推理更强"),
            RecommendedModel("gpt-4.1", "长文本")
        )
        ModelPurpose.VISION -> listOf(
            RecommendedModel("gpt-4o", "推荐：看图作答"),
            RecommendedModel("gpt-4.1", "细节更好"),
            RecommendedModel("qwen-vl-max", "中文题目友好")
        )
        ModelPurpose.TRANSCRIPTION -> listOf(
            RecommendedModel("whisper-1", "推荐：通用转写"),
            RecommendedModel("gpt-4o-transcribe", "推荐：准确率高"),
            RecommendedModel("gpt-4o-mini-transcribe", "快、便宜")
        )
    }
    ProviderKind.ANTHROPIC -> when (purpose) {
        ModelPurpose.OCR -> listOf(RecommendedModel("claude-sonnet-4-5", "推荐：OCR + 推理"))
        ModelPurpose.TEXT -> listOf(
            RecommendedModel("claude-sonnet-4-5", "推荐：推理强"),
            RecommendedModel("claude-haiku-4-5", "快、便宜")
        )
        ModelPurpose.VISION -> listOf(RecommendedModel("claude-sonnet-4-5", "推荐：看图作答"))
        ModelPurpose.TRANSCRIPTION -> emptyList()
    }
    ProviderKind.GOOGLE -> when (purpose) {
        ModelPurpose.OCR -> listOf(RecommendedModel("gemini-2.5-flash", "推荐：快、便宜"))
        ModelPurpose.TEXT -> listOf(
            RecommendedModel("gemini-2.5-flash", "推荐：快、便宜"),
            RecommendedModel("gemini-2.5-pro", "推荐：推理更强")
        )
        ModelPurpose.VISION -> listOf(
            RecommendedModel("gemini-2.5-pro", "推荐：看图作答"),
            RecommendedModel("gemini-2.5-flash", "快、便宜")
        )
        ModelPurpose.TRANSCRIPTION -> emptyList()
    }
    ProviderKind.KIRARI_NETWORK -> emptyList()
}

/**
 * 从检测到的模型里给各用途挑推荐。
 *
 * 优先按用途关键词过滤检测到的模型 id；滤不到就看写死的推荐里有哪些是真检测到的；
 * 还没有检测结果时直接用写死的推荐，保证界面不空。
 */
fun detectedRecommendedModels(
    detectedIds: List<String>,
    kind: ProviderKind,
    purpose: ModelPurpose
): List<RecommendedModel> {
    val hardcoded = recommendedModels(kind, purpose)
    if (detectedIds.isEmpty()) return hardcoded
    val byPurpose = detectedIds.filter { matchesPurpose(it, purpose) }
        .distinctBy { it.lowercase() }
        .take(3)
    if (byPurpose.isNotEmpty()) {
        return byPurpose.map { RecommendedModel(it, "已检测到") }
    }
    val hardcodedDetected = hardcoded.filter { rec ->
        detectedIds.any { it.equals(rec.id, ignoreCase = true) }
    }
    if (hardcodedDetected.isNotEmpty()) return hardcodedDetected
    return hardcoded
}

private fun matchesPurpose(modelId: String, purpose: ModelPurpose): Boolean {
    val id = modelId.lowercase()
    return when (purpose) {
        ModelPurpose.TRANSCRIPTION -> TRANSCRIPTION_MODEL_KEYWORDS.any { id.contains(it) }
        ModelPurpose.OCR, ModelPurpose.VISION -> VISION_MODEL_KEYWORDS.any { id.contains(it) }
        ModelPurpose.TEXT -> TEXT_EXCLUDED_KEYWORDS.none { id.contains(it) }
    }
}

private val TRANSCRIPTION_MODEL_KEYWORDS =
    listOf("whisper", "transcri", "speech", "audio", "asr", "stt")
private val VISION_MODEL_KEYWORDS =
    listOf("vision", "vl", "multimodal", "image", "gpt-4o", "gpt-4.1", "gemini", "claude", "4v", "ocr")
private val TEXT_EXCLUDED_KEYWORDS =
    listOf("whisper", "transcri", "speech", "audio", "asr", "stt", "vision", "vl", "multimodal", "embed", "rerank", "tts", "dall", "image", "ocr")

fun defaultAssistants(): List<AssistantPreset> = listOf(defaultAssistant())

fun defaultAssistant(): AssistantPreset = problemSolvingAssistantPreset()

private fun problemSolvingAssistantPreset(): AssistantPreset = AssistantPreset(
    name = "题目解答助手",
    ocrPrompt = "请准确提取图片中的题目、选项、公式和注释，尽量保持原有结构，不要解释。",
    textPrompt = "你是题目解答助手。请先识别题目内容，再给出解题思路、关键知识点和答案。",
    visionPrompt = "你是题目解答助手。请直接阅读图片中的题目内容，给出解题思路、关键知识点和答案。"
)

private fun legacyChatSummaryAssistantPreset(): AssistantPreset = AssistantPreset(
    name = "聊天记录总结助手",
    ocrPrompt = "请准确提取图片中的全部文字，按原有结构输出，不要解释。",
    textPrompt = "你是聊天记录总结助手。请提炼重点、待办、情绪倾向，并用简洁中文输出。",
    visionPrompt = "你是聊天记录总结助手。请直接阅读图片内容，提炼重点、待办、情绪倾向，并用简洁中文输出。"
)

private fun legacyDefaultAssistants(): List<AssistantPreset> = listOf(
    legacyChatSummaryAssistantPreset(),
    problemSolvingAssistantPreset()
)

fun AssistantPreset.previewPrompt(): String {
    return textPrompt.ifBlank {
        visionPrompt.ifBlank {
            ocrPrompt
        }
    }
}

val ModelPurpose.displayName: String
    get() = when (this) {
        ModelPurpose.OCR -> "OCR"
        ModelPurpose.TEXT -> "文本"
        ModelPurpose.VISION -> "多模态"
        ModelPurpose.TRANSCRIPTION -> "语音转写"
    }

val ScreenCaptureMethod.displayName: String
    get() = when (this) {
        ScreenCaptureMethod.MEDIA_PROJECTION -> "系统屏幕录制"
        ScreenCaptureMethod.SHIZUKU_ADB -> "Shizuku + adb 截屏"
    }

val ScreenCaptureMethod.description: String
    get() = when (this) {
        ScreenCaptureMethod.MEDIA_PROJECTION -> "通过系统屏幕录制权限建立截图会话，兼容当前悬浮球流程。"
        ScreenCaptureMethod.SHIZUKU_ADB -> "通过 Shizuku 授权后调用 adb 截屏，避免每次启动都请求屏幕录制。"
    }

fun AppSettings.modelSelectionFor(purpose: ModelPurpose): ModelSelection = when (purpose) {
    ModelPurpose.OCR -> ocrModelSelection
    ModelPurpose.TEXT -> textModelSelection
    ModelPurpose.VISION -> visionModelSelection
    ModelPurpose.TRANSCRIPTION -> transcriptionModelSelection
}

/** 对外可见的提供方：只含用户自己添加的自定义提供方，不含 Kirari 网关。 */
fun AppSettings.availableProviders(): List<ModelProviderConfig> {
    return providers.filterNot { it.id == KIRARI_PROVIDER_ID }
}

/** 是否 DeepSeek 官方地址（旧数据迁移用：该预设已下架，normalize 时清掉）。 */
private fun ModelProviderConfig.isDeepSeekOfficial(): Boolean =
    runCatching { java.net.URI(baseUrl.trim()).host }.getOrNull() == "api.deepseek.com"

fun AppSettings.resolveModelProvider(purpose: ModelPurpose): ModelProviderConfig? {
    val selection = modelSelectionFor(purpose)
    if (purpose == ModelPurpose.OCR && selection.isLocalOcrSelection()) return null
    return availableProviders().firstOrNull { it.id == selection.providerId }
}

fun AppSettings.resolveModelName(purpose: ModelPurpose): String {
    val selection = modelSelectionFor(purpose)
    return if (purpose == ModelPurpose.OCR && selection.isLocalOcrSelection()) {
        localOcr.displayName
    } else {
        selection.model
    }
}

fun AppSettings.normalize(): AppSettings {
    // 旧数据迁移：Kirari 网关与 DeepSeek 官方预设已下架，清掉，不再出现在提供方列表里。
    val normalizedProviders = providers.filterNot { it.id == KIRARI_PROVIDER_ID || it.isDeepSeekOfficial() }
    val normalizedAssistants = normalizeAssistants(
        assistants = assistants,
        selectedAssistantId = selectedAssistantId
    )
    val availableProviders = copy(
        providers = normalizedProviders
    ).availableProviders()
    val fallbackProvider = availableProviders.firstOrNull { it.id == selectedProviderId } ?: availableProviders.firstOrNull()
    val normalizedGroups = historyGroups
        .map { it.copy(name = it.name.normalizedHistoryGroupName()) }
        .filter { it.name.isNotBlank() }
        .distinctBy { it.name.lowercase() }
    val normalizedHistoryResults = history.map { it.withStableAnswerVersionIds() }
    val normalizedLastResult = lastResult?.withStableAnswerVersionIds()
    val canonicalHistory = (listOfNotNull(normalizedLastResult) + normalizedHistoryResults)
        .distinctBy { it.id }
    val normalizedHistory = copy(
        history = canonicalHistory,
        lastResult = canonicalHistory.firstOrNull(),
        historyGroups = normalizedGroups
    )
        .normalizedHistoryMetadata()
    return copy(
        schemaVersion = maxOf(schemaVersion, StorageSchema.CURRENT_APP_DATA_VERSION),
        providers = normalizedProviders,
        automation = automation.normalize(),
        selectedProviderId = selectedProviderId
            ?.takeIf { candidate -> availableProviders.any { it.id == candidate } }
            ?: fallbackProvider?.id,
        assistants = normalizedAssistants.assistants,
        selectedAssistantId = normalizedAssistants.selectedAssistantId,
        textModelSelection = textModelSelection.normalize(
            providers = availableProviders,
            fallbackProvider = fallbackProvider,
            fallbackModel = fallbackProvider?.chatModel.orEmpty()
        ),
        visionModelSelection = visionModelSelection.normalize(
            providers = availableProviders,
            fallbackProvider = fallbackProvider,
            fallbackModel = fallbackProvider?.visionModel.orEmpty()
        ),
        ocrModelSelection = ocrModelSelection.normalize(
            providers = availableProviders,
            fallbackProvider = fallbackProvider,
            fallbackModel = fallbackProvider?.ocrModel?.ifBlank {
                fallbackProvider.visionModel
            } ?: fallbackProvider?.visionModel.orEmpty()
        ),
        // 转写模型为空是合法的（服务端用默认模型），只纠正提供方指向，不补填模型名。
        transcriptionModelSelection = transcriptionModelSelection.normalizeTranscription(
            providers = availableProviders,
            fallbackProvider = fallbackProvider
        ),
        lastResult = canonicalHistory.firstOrNull(),
        history = canonicalHistory,
        historyGroups = normalizedGroups,
        historyMetadata = normalizedHistory
    )
}

private fun AutomationSettings.normalize(): AutomationSettings {
    return copy(
        autoModeTimeoutSeconds = autoModeTimeoutSeconds.coerceAtLeast(1),
        bubbleAppearance = bubbleAppearance.normalize()
    )
}

private fun BubbleAppearanceSettings.normalize(): BubbleAppearanceSettings {
    return copy(
        bubbleDiameterDp = bubbleDiameterDp.coerceIn(MIN_BUBBLE_DIAMETER_DP, MAX_BUBBLE_DIAMETER_DP),
        spinnerDiameterDp = spinnerDiameterDp.coerceIn(MIN_SPINNER_DIAMETER_DP, MAX_SPINNER_DIAMETER_DP),
        letterTextSizeDp = letterTextSizeDp.coerceIn(
            MIN_BUBBLE_LETTER_TEXT_SIZE_DP,
            MAX_BUBBLE_LETTER_TEXT_SIZE_DP
        ),
        letterOpacity = letterOpacity.coerceIn(0f, 100f),
        overallOpacity = overallOpacity.coerceIn(0f, 100f)
    )
}

private data class NormalizedAssistants(
    val assistants: List<AssistantPreset>,
    val selectedAssistantId: String?
)

private fun normalizeAssistants(
    assistants: List<AssistantPreset>,
    selectedAssistantId: String?
): NormalizedAssistants {
    val normalizedAssistants = when {
        assistants.isEmpty() -> defaultAssistants()
        assistants.matchesLegacyDefaultAssistants() -> defaultAssistants()
        else -> assistants
    }
    val normalizedSelectedAssistantId = normalizedAssistants.firstOrNull { it.id == selectedAssistantId }?.id
        ?: normalizedAssistants.firstOrNull()?.id
    return NormalizedAssistants(
        assistants = normalizedAssistants,
        selectedAssistantId = normalizedSelectedAssistantId
    )
}

private fun List<AssistantPreset>.matchesLegacyDefaultAssistants(): Boolean {
    val legacyDefaults = legacyDefaultAssistants()
    return size == legacyDefaults.size && zip(legacyDefaults).all { (current, legacy) ->
        current.samePromptProfileAs(legacy)
    }
}

private fun AssistantPreset.samePromptProfileAs(other: AssistantPreset): Boolean {
    return name == other.name &&
        ocrPrompt == other.ocrPrompt &&
        textPrompt == other.textPrompt &&
        visionPrompt == other.visionPrompt
}

private fun ModelSelection.normalize(
    providers: List<ModelProviderConfig>,
    fallbackProvider: ModelProviderConfig?,
    fallbackModel: String
): ModelSelection {
    if (isLocalOcrSelection()) {
        return copy(
            providerId = LOCAL_OCR_PROVIDER_ID,
            model = model.ifBlank { LOCAL_OCR_MODEL_ID }
        )
    }
    val currentProvider = providers.firstOrNull { it.id == providerId }
    return when {
        currentProvider != null && model.isNotBlank() -> this
        currentProvider != null -> copy(model = fallbackModelFrom(currentProvider, fallbackModel))
        fallbackProvider != null -> ModelSelection(
            providerId = fallbackProvider.id,
            model = model.ifBlank { fallbackModel }
        )
        else -> this
    }
}

private fun fallbackModelFrom(provider: ModelProviderConfig, fallbackModel: String): String {
    return fallbackModel.ifBlank { provider.chatModel.ifBlank { provider.visionModel.ifBlank { provider.ocrModel } } }
}

/**
 * 转写选择的归一化：模型名为空是合法的（不发 model 字段），所以只纠正提供方指向，
 * 不像 OCR/文本/多模态那样补填一个默认模型名。
 */
private fun ModelSelection.normalizeTranscription(
    providers: List<ModelProviderConfig>,
    fallbackProvider: ModelProviderConfig?
): ModelSelection {
    if (isLocalOcrSelection()) return this
    if (providers.any { it.id == providerId }) return this
    return if (fallbackProvider != null) copy(providerId = fallbackProvider.id) else this
}

fun ModelSelection.isLocalOcrSelection(): Boolean = providerId == LOCAL_OCR_PROVIDER_ID
