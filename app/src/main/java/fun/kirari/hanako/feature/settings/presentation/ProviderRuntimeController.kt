package `fun`.kirari.hanako.feature.settings.presentation

import `fun`.kirari.hanako.core.data.AppSettings
import `fun`.kirari.hanako.core.data.ModelProviderConfig
import `fun`.kirari.hanako.core.debug.AppDebugLogStore
import `fun`.kirari.hanako.core.network.ProviderModelsApi
import `fun`.kirari.llm.core.RemoteModelOption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class ConnectionTestStatus {
    IDLE, TESTING, SUCCESS, FAILED
}

data class ConnectionTestState(
    val status: ConnectionTestStatus = ConnectionTestStatus.IDLE,
    val latencyMs: Long = 0,
    val errorMessage: String = ""
)

/** 模型检测状态：拉取提供方 /models 列表的结果。 */
enum class ModelDetectionStatus {
    IDLE, DETECTING, SUCCESS, FAILED
}

data class ModelDetectionState(
    val status: ModelDetectionStatus = ModelDetectionStatus.IDLE,
    val modelCount: Int = 0,
    val errorMessage: String = ""
)

internal class ProviderRuntimeController(
    private val scope: CoroutineScope,
    private val settings: StateFlow<AppSettings>,
    private val providerModelsApi: ProviderModelsApi
) {
    val connectionTestManager = ConnectionTestManager()
    private val connectionTestJobs = mutableMapOf<String, Job>()

    /** 按 providerId 存的已检测模型列表（本会话内有效，供模型设置页的推荐模型使用）。 */
    private val _detectedModels = MutableStateFlow<Map<String, List<RemoteModelOption>>>(emptyMap())
    val detectedModels: StateFlow<Map<String, List<RemoteModelOption>>> = _detectedModels.asStateFlow()

    private val _detectionStates = MutableStateFlow<Map<String, ModelDetectionState>>(emptyMap())
    val detectionStates: StateFlow<Map<String, ModelDetectionState>> = _detectionStates.asStateFlow()

    private val detectionJobs = mutableMapOf<String, Job>()

    fun testProviderConnection(provider: ModelProviderConfig) {
        val providerId = provider.id
        connectionTestJobs[providerId]?.cancel()
        connectionTestManager.setState(providerId, ConnectionTestState(status = ConnectionTestStatus.TESTING))
        connectionTestJobs[providerId] = scope.launch {
            val trustAll = settings.value.trustAllHttpsCertificates
            val result = runCatching {
                providerModelsApi.testConnection(provider, trustAll)
            }
            if (!isActive) return@launch
            result.fold(
                onSuccess = { testResult ->
                    if (testResult.success) {
                        AppDebugLogStore.i("ProviderTest", "连通性测试通过 ${provider.id} ${testResult.latencyMs}ms")
                    } else {
                        AppDebugLogStore.e("ProviderTest", "连通性测试失败 ${provider.id}：${testResult.errorMessage}")
                    }
                },
                onFailure = { error ->
                    AppDebugLogStore.e("ProviderTest", "连通性测试异常 ${provider.id}", error)
                }
            )
            connectionTestManager.setState(
                providerId,
                result.fold(
                    onSuccess = { testResult ->
                        if (testResult.success) {
                            ConnectionTestState(
                                status = ConnectionTestStatus.SUCCESS,
                                latencyMs = testResult.latencyMs
                            )
                        } else {
                            ConnectionTestState(
                                status = ConnectionTestStatus.FAILED,
                                latencyMs = testResult.latencyMs,
                                errorMessage = testResult.errorMessage
                            )
                        }
                    },
                    onFailure = { error ->
                        ConnectionTestState(
                            status = ConnectionTestStatus.FAILED,
                            errorMessage = error.message ?: "连接测试失败"
                        )
                    }
                )
            )
        }
    }

    fun resetConnectionTest(providerId: String) {
        connectionTestJobs[providerId]?.cancel()
        connectionTestJobs.remove(providerId)
        connectionTestManager.reset(providerId)
    }

    /**
     * 检测提供方的可用模型：拉 /models 列表并存下来，供模型设置页的推荐模型使用。
     * 未填 Key 或地址时不发请求，直接记失败，避免无意义的网络调用。
     */
    fun detectProviderModels(provider: ModelProviderConfig) {
        val providerId = provider.id
        if (provider.apiKey.isBlank() || provider.baseUrl.isBlank()) {
            AppDebugLogStore.i("ProviderTest", "检测模型跳过 $providerId：未填 API Key 或 Base URL")
            _detectionStates.update {
                it + (providerId to ModelDetectionState(
                    status = ModelDetectionStatus.FAILED,
                    errorMessage = "请先填写 API Key 与 Base URL"
                ))
            }
            return
        }
        detectionJobs[providerId]?.cancel()
        _detectionStates.update {
            it + (providerId to ModelDetectionState(status = ModelDetectionStatus.DETECTING))
        }
        detectionJobs[providerId] = scope.launch {
            val trustAll = settings.value.trustAllHttpsCertificates
            val result = runCatching {
                providerModelsApi.listModels(provider, trustAll)
            }
            if (!isActive) return@launch
            result.fold(
                onSuccess = { models ->
                    AppDebugLogStore.i("ProviderTest", "检测到 ${models.size} 个模型 $providerId")
                    _detectedModels.update { it + (providerId to models) }
                    _detectionStates.update {
                        it + (providerId to ModelDetectionState(
                            status = ModelDetectionStatus.SUCCESS,
                            modelCount = models.size
                        ))
                    }
                },
                onFailure = { error ->
                    AppDebugLogStore.e("ProviderTest", "检测模型失败 $providerId", error)
                    _detectionStates.update {
                        it + (providerId to ModelDetectionState(
                            status = ModelDetectionStatus.FAILED,
                            errorMessage = error.message ?: "检测失败"
                        ))
                    }
                }
            )
        }
    }

    fun resetModelDetection(providerId: String) {
        detectionJobs[providerId]?.cancel()
        detectionJobs.remove(providerId)
        _detectionStates.update { it - providerId }
    }
}
