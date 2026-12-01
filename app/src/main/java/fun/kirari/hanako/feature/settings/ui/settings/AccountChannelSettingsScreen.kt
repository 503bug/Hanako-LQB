package `fun`.kirari.hanako.feature.settings.ui.settings

import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import `fun`.kirari.hanako.core.data.account.AccountChannelSettings
import `fun`.kirari.hanako.core.data.account.AccountVendor
import `fun`.kirari.hanako.core.data.account.ConnectivityTestResult
import `fun`.kirari.hanako.core.data.account.DetectedVendor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONTokener
import kotlin.coroutines.resume

/**
 * 账号登录设置页（设置菜单 → 账号登录）。
 *
 * 用法：没有 API Key 时，先在这里添加对应 App 的通道（自动检测已安装的 AI App），
 * 用 App 内同一账号登录一次，再点“测试连通性”。四步全过后，作答时若对应 API 未配置
 * （或勾选了“优先使用账号通道”），截图会直接发给该账号的网页会话，答案回读后显示在悬浮球里。
 *
 * 硬性要求：正式答题全程不切换屏幕。通道跑在本进程后台 WebView 里，不启动任何外部
 * Activity；登录页本身只在设置里打开一次，答题时不再出现。
 */
@Composable
fun AccountChannelSettingsScreen(
    settings: AccountChannelSettings,
    detected: List<DetectedVendor>,
    testResult: ConnectivityTestResult?,
    testing: Boolean,
    lastMessage: String?,
    onRefreshDetection: () -> Unit,
    onAddChannel: (AccountVendor) -> Unit,
    onRemoveChannel: (String) -> Unit,
    onSelectChannel: (String) -> Unit,
    onSetEnabled: (Boolean) -> Unit,
    onSetPrefer: (Boolean) -> Unit,
    onMarkLoggedIn: (String, Boolean) -> Unit,
    onTestConnectivity: (String) -> Unit,
    onConsumeMessage: () -> Unit
) {
    var loginVendor by remember { mutableStateOf<AccountVendor?>(null) }
    var loginChannelId by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        "无 API Key 时用 App 账号答题",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        "先在手机上登录对应 App（例如豆包），并让它留在后台；再在下面用同一账号登录一次，" +
                            "通过连通性测试后即可答题。答题时不切换屏幕：截图发给该账号的网页会话，" +
                            "答案回读后直接显示在悬浮球里，不会跳到其他 App。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("启用账号通道", style = MaterialTheme.typography.titleSmall)
                        Switch(checked = settings.enabled, onCheckedChange = onSetEnabled)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("优先使用账号通道", style = MaterialTheme.typography.titleSmall)
                        Switch(checked = settings.preferAccountChannel, onCheckedChange = onSetPrefer)
                    }
                    Text(
                        "关闭“优先”时，只有对应 API 未配置才走账号通道；本地题库命中时仍优先用题库答案。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "检测到的 AI App",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                TextButton(onClick = onRefreshDetection) { Text("重新检测") }
            }
        }
        items(detected.chunked(2)) { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                pair.forEach { item ->
                    VendorChannelCard(
                        modifier = Modifier.weight(1f),
                        detected = item,
                        selected = settings.selectedChannelId == item.channel?.id,
                        testing = testing,
                        onAdd = { onAddChannel(item.vendor) },
                        onLogin = {
                            loginVendor = item.vendor
                            loginChannelId = item.channel?.id
                        },
                        onTest = { item.channel?.let { onTestConnectivity(it.id) } },
                        onSelect = { item.channel?.let { onSelectChannel(it.id) } },
                        onRemove = { item.channel?.let { onRemoveChannel(it.id) } }
                    )
                }
                if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
            }
        }
        if (testResult != null) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            "连通性测试：${testResult.vendor.displayName}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        testResult.steps.forEach { step ->
                            Text(
                                "${if (step.passed) "✓" else "✗"} ${step.label}" +
                                    step.detail.takeIf { it.isNotBlank() }?.let { "（$it）" }.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (step.passed) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.error
                                }
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            testResult.summary,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (testResult.passed) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                        )
                    }
                }
            }
        }
        if (lastMessage != null) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            lastMessage,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall
                        )
                        TextButton(onClick = onConsumeMessage) { Text("知道了") }
                    }
                }
            }
        }
        item { Spacer(modifier = Modifier.height(80.dp)) }
    }

    loginVendor?.let { vendor ->
        val channelId = loginChannelId
        if (channelId != null) {
            AccountLoginWebViewDialog(
                vendor = vendor,
                onLoggedIn = {
                    onMarkLoggedIn(channelId, true)
                    loginVendor = null
                    loginChannelId = null
                },
                onDismiss = {
                    loginVendor = null
                    loginChannelId = null
                }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VendorChannelCard(
    modifier: Modifier = Modifier,
    detected: DetectedVendor,
    selected: Boolean,
    testing: Boolean,
    onAdd: () -> Unit,
    onLogin: () -> Unit,
    onTest: () -> Unit,
    onSelect: () -> Unit,
    onRemove: () -> Unit
) {
    val channel = detected.channel
    val status = buildList {
        add(if (detected.installed) "已安装" else "未安装")
        if (detected.installed) add(if (detected.runningInBackground) "后台运行中" else "未在后台")
        if (channel != null) {
            add(if (channel.loggedIn) "已登录" else "未登录")
            if (selected) add("答题通道")
        }
    }.joinToString(" · ")
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                detected.vendor.displayName,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                status,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (channel == null) {
                    Button(onClick = onAdd, enabled = detected.installed) { Text("添加") }
                    if (!detected.installed) {
                        Text(
                            "未安装该 App，无法添加",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    Button(onClick = onLogin) { Text("登录") }
                    OutlinedButton(onClick = onTest, enabled = !testing) {
                        if (testing) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp))
                        } else {
                            Text("测试连通性")
                        }
                    }
                    if (!selected) {
                        OutlinedButton(onClick = onSelect) { Text("设为答题通道") }
                    }
                    TextButton(onClick = onRemove) { Text("删除") }
                }
            }
        }
    }
}

/**
 * 账号登录弹窗：内置 WebView 打开厂商登录页。Cookie 与作答用的后台 WebView 共享，
 * 登录成功后会话常驻，答题时不再弹登录页。
 */
@Composable
private fun AccountLoginWebViewDialog(
    vendor: AccountVendor,
    onLoggedIn: () -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var loginDetected by remember { mutableStateOf(false) }

    fun checkLogin(onResult: (Boolean) -> Unit) {
        val view = webView ?: return onResult(false)
        scope.launch {
            checking = true
            val loggedIn = withContext(Dispatchers.Main) {
                runCatching {
                    val cookies = CookieManager.getInstance()
                        .getCookie("https://${vendor.cookieDomains.first()}").orEmpty()
                    val cookieOk = cookies.isNotBlank()
                    val pageOk = view.evalJsSuspend(vendor.loggedInCheckJs).trim() == "true"
                    cookieOk && pageOk
                }.getOrDefault(false)
            }
            checking = false
            onResult(loggedIn)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("登录${vendor.displayName}（与 App 内同一账号）") },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                AndroidView(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(420.dp),
                    factory = { context ->
                        WebView(context).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            CookieManager.getInstance().setAcceptCookie(true)
                            webViewClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView, url: String) {
                                    checkLogin { loggedIn ->
                                        if (loggedIn && !loginDetected) {
                                            loginDetected = true
                                            onLoggedIn()
                                        }
                                    }
                                }
                            }
                            loadUrl(vendor.loginUrl)
                            webView = this
                        }
                    }
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    "登录完成后会自动检测并关闭；若未自动关闭，点“检测登录状态”。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    checkLogin { loggedIn ->
                        if (loggedIn) onLoggedIn() else loginDetected = false
                    }
                },
                enabled = !checking
            ) { Text(if (checking) "检测中…" else "检测登录状态") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )

    DisposableEffect(Unit) {
        onDispose { webView?.destroy() }
    }
}

private suspend fun WebView.evalJsSuspend(js: String): String =
    withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            evaluateJavascript(js) { raw ->
                if (!cont.isActive) return@evaluateJavascript
                val decoded = if (raw.isNullOrBlank() || raw == "null") {
                    ""
                } else {
                    runCatching { (JSONTokener(raw).nextValue() as? String).orEmpty() }
                        .getOrDefault(raw)
                }
                cont.resume(decoded)
            }
        }
    }
