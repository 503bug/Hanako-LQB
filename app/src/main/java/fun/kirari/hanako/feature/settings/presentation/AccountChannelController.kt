package `fun`.kirari.hanako.feature.settings.presentation

import android.content.Context
import `fun`.kirari.hanako.core.data.SettingsRepository
import `fun`.kirari.hanako.core.data.account.AccountChannel
import `fun`.kirari.hanako.core.data.account.AccountChannelDetector
import `fun`.kirari.hanako.core.data.account.AccountChannelSettings
import `fun`.kirari.hanako.core.data.account.AccountVendor
import `fun`.kirari.hanako.core.data.account.ConnectivityTestResult
import `fun`.kirari.hanako.core.data.account.DetectedVendor
import `fun`.kirari.hanako.core.network.account.AccountChannelClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 账号登录设置控制器：自动检测已安装的 AI App、添加/删除通道、登录态记录、连通性测试。
 *
 * 登录本身在设置页的 WebView 里完成（与 App 内同一账号），登录页检出登录态后调
 * [markLoggedIn]；登出（App 内退出或网页会话过期）后连通性测试会报“会话无效”，需重新登录。
 */
internal class AccountChannelController(
    private val scope: CoroutineScope,
    private val appContext: Context,
    private val repository: SettingsRepository,
    private val client: AccountChannelClient
) {
    private val _settings = MutableStateFlow(AccountChannelSettings())
    val settings: StateFlow<AccountChannelSettings> = _settings.asStateFlow()

    private val _detected = MutableStateFlow<List<DetectedVendor>>(emptyList())
    val detected: StateFlow<List<DetectedVendor>> = _detected.asStateFlow()

    private val _testResult = MutableStateFlow<ConnectivityTestResult?>(null)
    val testResult: StateFlow<ConnectivityTestResult?> = _testResult.asStateFlow()

    private val _testing = MutableStateFlow(false)
    val testing: StateFlow<Boolean> = _testing.asStateFlow()

    private val _lastMessage = MutableStateFlow<String?>(null)
    val lastMessage: StateFlow<String?> = _lastMessage.asStateFlow()

    init {
        scope.launch {
            repository.settings.collect { _settings.value = it.accountChannels }
        }
        refreshDetection()
    }

    fun consumeMessage() {
        _lastMessage.value = null
    }

    /** 重新检测已安装的 AI App 与后台运行状态。 */
    fun refreshDetection() {
        scope.launch {
            _detected.value = AccountChannelDetector.detectVendorStates(
                appContext,
                _settings.value.channels
            )
        }
    }

    /** 添加一条通道（同一厂商只保留一条）。 */
    fun addChannel(vendor: AccountVendor) {
        val current = _settings.value
        if (current.channels.any { it.vendor == vendor }) {
            _lastMessage.value = "${vendor.displayName} 已添加"
            return
        }
        val channel = AccountChannel(vendor = vendor)
        updateSettings {
            it.copy(
                channels = it.channels + channel,
                selectedChannelId = it.selectedChannelId ?: channel.id,
                enabled = true
            )
        }
        _lastMessage.value = "已添加${vendor.displayName}，请登录后测试连通性"
        refreshDetection()
    }

    fun removeChannel(channelId: String) {
        updateSettings {
            val remaining = it.channels.filterNot { c -> c.id == channelId }
            it.copy(
                channels = remaining,
                selectedChannelId = if (it.selectedChannelId == channelId) {
                    remaining.firstOrNull()?.id
                } else {
                    it.selectedChannelId
                }
            )
        }
        _testResult.value = null
        refreshDetection()
    }

    fun selectChannel(channelId: String) {
        updateSettings { it.copy(selectedChannelId = channelId) }
    }

    fun setEnabled(enabled: Boolean) {
        updateSettings { it.copy(enabled = enabled) }
    }

    fun setPreferAccountChannel(prefer: Boolean) {
        updateSettings { it.copy(preferAccountChannel = prefer) }
    }

    /** WebView 登录页检出登录态后调用。 */
    fun markLoggedIn(channelId: String, loggedIn: Boolean) {
        updateSettings {
            it.copy(
                channels = it.channels.map { c ->
                    if (c.id == channelId) {
                        c.copy(
                            loggedIn = loggedIn,
                            lastVerifiedAtMillis = System.currentTimeMillis()
                        )
                    } else {
                        c
                    }
                }
            )
        }
        _lastMessage.value = if (loggedIn) "登录成功" else "未检测到登录态"
        refreshDetection()
    }

    /** 连通性测试：安装 → 后台运行 → 网页会话 → 对话页登录态。 */
    fun testConnectivity(channelId: String) {
        val channel = _settings.value.channels.firstOrNull { it.id == channelId } ?: return
        if (_testing.value) return
        scope.launch {
            _testing.value = true
            try {
                val result = client.testConnectivity(channel)
                _testResult.value = result
                updateSettings {
                    it.copy(
                        channels = it.channels.map { c ->
                            if (c.id == channelId) {
                                c.copy(
                                    loggedIn = result.steps.getOrNull(2)?.passed == true,
                                    lastVerifiedAtMillis = System.currentTimeMillis(),
                                    lastTestPassed = result.passed
                                )
                            } else {
                                c
                            }
                        }
                    )
                }
                _lastMessage.value = result.summary
            } catch (e: Exception) {
                _lastMessage.value = "测试失败：${e.message ?: "未知错误"}"
            } finally {
                _testing.value = false
            }
            refreshDetection()
        }
    }

    private fun updateSettings(transform: (AccountChannelSettings) -> AccountChannelSettings) {
        scope.launch {
            repository.update { it.copy(accountChannels = transform(it.accountChannels)) }
        }
    }
}
