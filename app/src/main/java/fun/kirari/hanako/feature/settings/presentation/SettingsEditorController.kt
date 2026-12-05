package `fun`.kirari.hanako.feature.settings.presentation

import `fun`.kirari.hanako.core.data.AssistantPreset
import `fun`.kirari.hanako.core.data.AutomationSettings
import `fun`.kirari.hanako.core.data.ImportedProviderConfig
import `fun`.kirari.hanako.core.data.ModelPurpose
import `fun`.kirari.hanako.core.data.ModelProviderConfig
import `fun`.kirari.hanako.core.data.ModelSelection
import `fun`.kirari.hanako.core.data.ProviderPreset
import `fun`.kirari.hanako.core.model.ProcessingRoute
import `fun`.kirari.hanako.core.data.ScreenCaptureMethod
import `fun`.kirari.hanako.core.data.SettingsRepository
import `fun`.kirari.hanako.core.data.TranscriptionSettings
import `fun`.kirari.hanako.core.data.availableProviders
import `fun`.kirari.hanako.core.data.creatableProviderKinds
import `fun`.kirari.hanako.core.data.defaultAssistant
import `fun`.kirari.hanako.core.data.defaultProvider
import `fun`.kirari.hanako.core.data.isProtectedKirariProvider
import `fun`.kirari.hanako.core.data.modelSelectionFor
import `fun`.kirari.hanako.core.data.normalizeProviderBaseUrl
import `fun`.kirari.llm.core.ProviderKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.UUID

/** 粘贴导入的结果：导入（新建或更新）的提供方，以及是否为更新已有提供方。 */
data class ProviderImportOutcome(val provider: ModelProviderConfig, val updatedExisting: Boolean)

internal class SettingsEditorController(
    private val scope: CoroutineScope,
    private val repository: SettingsRepository
) {
    private val tag = "HanakoSettingsEditor"

    fun updateProvider(provider: ModelProviderConfig) {
        if (isProtectedKirariProvider(provider.id)) return
        val sanitizedProvider = if (provider.kind in creatableProviderKinds()) {
            provider
        } else {
            provider.copy(
                kind = ProviderKind.OPENAI_COMPATIBLE,
                baseUrl = "https://api.openai.com/v1"
            )
        }
        scope.launch {
            repository.update { current ->
                current.copy(
                    providers = current.providers.map { if (it.id == provider.id) sanitizedProvider else it }
                )
            }
        }
    }

    fun addProvider(preset: ProviderPreset = ProviderPreset.CUSTOM) {
        scope.launch {
            repository.update { current ->
                val provider = when (preset) {
                    ProviderPreset.CUSTOM -> ModelProviderConfig(name = "自定义提供方 ${current.providers.size + 1}")
                }
                current.copy(
                    providers = current.providers + provider,
                    selectedProviderId = provider.id
                )
            }
        }
    }

    /**
     * 粘贴导入提供方：同归一化 Base URL 的提供方已存在时只改它的 apiKey
     * （名称为空时补名字），不存在时新建一个提供方并选中它。
     * 同步返回导入结果（id 在写库前已确定），调用方可用它立即触发模型检测。
     * apiKey 只进配置，不打日志。
     * @param existing 同归一化 Base URL 的已有提供方，没有传 null。
     */
    fun importProvider(imported: ImportedProviderConfig, existing: ModelProviderConfig?): ProviderImportOutcome {
        if (existing != null) {
            val updated = existing.copy(
                apiKey = imported.apiKey,
                name = if (existing.name.isBlank()) imported.name?.takeIf { it.isNotBlank() } ?: existing.name else existing.name
            )
            scope.launch {
                repository.update { current ->
                    current.copy(
                        providers = current.providers.map { if (it.id == existing.id) updated else it }
                    )
                }
            }
            return ProviderImportOutcome(updated, true)
        }
        val host = normalizeProviderBaseUrl(imported.baseUrl)
            .substringAfter("://", "").substringBefore("/").removePrefix("www.")
        val created = ModelProviderConfig(
            name = imported.name?.takeIf { it.isNotBlank() } ?: host.ifBlank { "自定义提供方" },
            kind = imported.kind,
            baseUrl = imported.baseUrl,
            apiKey = imported.apiKey
        )
        scope.launch {
            repository.update { current ->
                current.copy(
                    providers = current.providers + created,
                    selectedProviderId = created.id
                )
            }
        }
        return ProviderImportOutcome(created, false)
    }

    fun selectProvider(providerId: String) {
        scope.launch {
            repository.update { it.copy(selectedProviderId = providerId) }
        }
    }

    fun deleteProvider(providerId: String) {
        if (isProtectedKirariProvider(providerId)) return
        scope.launch {
            repository.update { current ->
                val remaining = current.providers.filterNot { it.id == providerId }
                val providers = if (remaining.isEmpty()) listOf(defaultProvider()) else remaining
                val selectedProviderId = providers.firstOrNull()?.id
                val fallbackProvider = current.copy(providers = providers).availableProviders().firstOrNull()
                current.copy(
                    providers = providers,
                    selectedProviderId = selectedProviderId,
                    textModelSelection = remapSelection(
                        current.modelSelectionFor(ModelPurpose.TEXT),
                        providers,
                        fallbackProvider
                    ),
                    visionModelSelection = remapSelection(
                        current.modelSelectionFor(ModelPurpose.VISION),
                        providers,
                        fallbackProvider
                    ),
                    ocrModelSelection = remapSelection(
                        current.modelSelectionFor(ModelPurpose.OCR),
                        providers,
                        fallbackProvider
                    ),
                    transcriptionModelSelection = remapSelection(
                        current.modelSelectionFor(ModelPurpose.TRANSCRIPTION),
                        providers,
                        fallbackProvider
                    )
                )
            }
        }
    }

    fun updateAssistant(assistant: AssistantPreset) {
        scope.launch {
            repository.update { current ->
                current.copy(
                    assistants = current.assistants.map { if (it.id == assistant.id) assistant else it }
                )
            }
        }
    }

    fun addAssistant() {
        scope.launch {
            repository.update { current ->
                val assistant = AssistantPreset(
                    id = UUID.randomUUID().toString(),
                    name = "自定义助手 ${current.assistants.size + 1}",
                    ocrPrompt = "请准确提取图片中的全部文字，按原有结构输出，不要解释。",
                    textPrompt = "你是一个乐于助人的中文助手。",
                    visionPrompt = "你是一个乐于助人的中文助手。请直接根据图片内容完成用户任务。"
                )
                current.copy(
                    assistants = current.assistants + assistant,
                    selectedAssistantId = assistant.id
                )
            }
        }
    }

    fun selectAssistant(assistantId: String) = repository.selectAssistant(scope, assistantId)

    fun deleteAssistant(assistantId: String) {
        scope.launch {
            repository.update { current ->
                val remaining = current.assistants.filterNot { it.id == assistantId }
                val assistants = if (remaining.isEmpty()) listOf(defaultAssistant()) else remaining
                val selectedAssistantId = assistants.firstOrNull()?.id
                current.copy(
                    assistants = assistants,
                    selectedAssistantId = selectedAssistantId
                )
            }
        }
    }

    fun setRoute(route: ProcessingRoute) {
        scope.launch {
            repository.update { it.copy(processingRoute = route) }
        }
    }

    fun setScreenCaptureMethod(method: ScreenCaptureMethod) {
        scope.launch {
            repository.update { it.copy(screenCaptureMethod = method) }
        }
    }

    fun updateModelSelection(purpose: ModelPurpose, selection: ModelSelection) =
        repository.updateModelSelection(scope, purpose, selection)

    fun updateModelSelectionWithFavorite(
        purpose: ModelPurpose,
        selection: ModelSelection,
        favoriteModel: Boolean = false
    ) = repository.updateModelSelectionWithFavorite(scope, purpose, selection, favoriteModel)

    fun toggleFavoriteModel(providerId: String, modelId: String) =
        repository.toggleFavoriteModel(scope, providerId, modelId)

    fun addFavoriteModel(providerId: String, modelId: String) =
        repository.addFavoriteModel(scope, providerId, modelId)

    fun removeFavoriteModel(providerId: String, modelId: String) =
        repository.removeFavoriteModel(scope, providerId, modelId)

    fun updateAutomationSettings(transform: (AutomationSettings) -> AutomationSettings) {
        scope.launch {
            repository.update { current ->
                val next = transform(current.automation)
                current.copy(
                    automation = next.copy(autoModeTimeoutSeconds = next.autoModeTimeoutSeconds.coerceAtLeast(1))
                )
            }
        }
    }

    fun setTrustAllHttpsCertificates(enabled: Boolean) {
        scope.launch {
            repository.update { it.copy(trustAllHttpsCertificates = enabled) }
        }
    }

    fun updateTranscriptionSettings(transform: (TranscriptionSettings) -> TranscriptionSettings) {
        scope.launch {
            repository.update { current ->
                current.copy(transcription = transform(current.transcription))
            }
        }
    }

    fun setQuestionBankEnabled(enabled: Boolean) {
        scope.launch {
            repository.update { it.copy(questionBankEnabled = enabled) }
        }
    }

    fun setVerificationEnabled(enabled: Boolean) {
        scope.launch {
            repository.update { it.copy(verificationEnabled = enabled) }
        }
    }

    fun setVerificationAiModels(models: List<ModelSelection>) {
        scope.launch {
            repository.update { it.copy(verificationAiModels = models) }
        }
    }

    private fun remapSelection(
        selection: ModelSelection,
        providers: List<ModelProviderConfig>,
        fallbackProvider: ModelProviderConfig?
    ): ModelSelection {
        val providerExists = providers.any { it.id == selection.providerId }
        return when {
            providerExists -> selection
            fallbackProvider != null -> selection.copy(providerId = fallbackProvider.id)
            else -> selection.copy(providerId = null, model = "")
        }
    }
}
