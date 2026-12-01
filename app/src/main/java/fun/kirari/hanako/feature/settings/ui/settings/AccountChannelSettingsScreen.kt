package `fun`.kirari.hanako.feature.settings.ui.settings

import android.graphics.Bitmap
import android.os.Message
import android.webkit.CookieManager
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import `fun`.kirari.hanako.core.debug.AppDebugLogStore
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
import androidx.compose.runtime.LaunchedEffect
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONTokener
import kotlin.coroutines.resume

/**
 * 账号登录设置页（设置菜单 → 账号登录）。
 *
 * 用法：没有 API Key 时，先在这里添加对应 App 的通道（自动检测已安装的 AI App），
 * 用 App 内同一账号登录一次，再点“测试连通性”。必查步骤全过后，作答时若对应 API 未配置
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
                            val mark = if (!step.required) "○" else if (step.passed) "✓" else "✗"
                            Text(
                                "$mark ${step.label}" +
                                    step.detail.takeIf { it.isNotBlank() }?.let { "（$it）" }.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (step.passed || !step.required) {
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
    var loadError by remember { mutableStateOf<String?>(null) }
    var loadProgress by remember { mutableStateOf(0) }
    var consoleError by remember { mutableStateOf<String?>(null) }

    /** 查一次登录态：Cookie 非空，且对话页检测通过。 */
    suspend fun checkLoginOnce(): Boolean {
        val view = webView ?: return false
        return withContext(Dispatchers.Main) {
            runCatching {
                val cookies = CookieManager.getInstance()
                    .getCookie("https://${vendor.cookieDomains.first()}").orEmpty()
                val cookieOk = cookies.isNotBlank()
                val pageOk = view.evalJsSuspend(vendor.loggedInCheckJs).trim() == "true"
                cookieOk && pageOk
            }.getOrDefault(false)
        }
    }

    /** 把当前页面的 DOM 状态记进日志：区分“壳子没加载”“脚本没跑”“已渲染但未登录”。 */
    fun logDomState(tag: String) {
        val view = webView ?: return
        scope.launch {
            val info = runCatching {
                view.evalJsSuspend(
                    "(function(){var t=document.title||'';" +
                        "var s=document.querySelectorAll('script').length;" +
                        "var ta=document.querySelectorAll('textarea').length;" +
                        "var inp=document.querySelectorAll('input').length;" +
                        "var lb=0;document.querySelectorAll('button,a').forEach(function(b){" +
                        "var x=(b.textContent||'').trim();" +
                        "if(x==='登录'||x==='去登录'||x==='Log in'||x==='Sign in')lb++;});" +
                        "return 'title='+t+' scripts='+s+' textarea='+ta+' input='+inp+' loginBtns='+lb+' href='+location.href;})()"
                )
            }.getOrDefault("取不到")
            AppDebugLogStore.i("AccountLogin", "DOM 状态[$tag] ${vendor.displayName}：$info")
            // 资源加载情况：看 JS/CSS 文件到底回来没有、用了多久、传了多少字节。
            // 列表里没有某个 JS = 还在等（卡住）；transferSize=0 = 没下下来。
            val resources = runCatching {
                view.evalJsSuspend(
                    "(function(){var rs=performance.getEntriesByType('resource');" +
                        "var out=[];for(var i=0;i<rs.length;i++){var r=rs[i];" +
                        "if(r.name.indexOf('.js')<0&&r.name.indexOf('.css')<0)continue;" +
                        "out.push(r.name.split('/').pop()+':'+Math.round(r.duration)+'ms/'+r.transferSize+'B');}" +
                        "return 'js/css['+out.length+'] '+out.join(' | ');})()"
                )
            }.getOrDefault("取不到")
            AppDebugLogStore.i("AccountLogin", "资源[$tag] ${vendor.displayName}：$resources")
        }
    }

    fun checkLogin(onResult: (Boolean) -> Unit) {
        scope.launch {
            checking = true
            onResult(checkLoginOnce())
            checking = false
        }
    }

    // 页面是 React 应用，onPageFinished 时输入框可能还没渲染出来：每 2 秒复查一次，最多 30 秒。
    LaunchedEffect(Unit) {
        repeat(15) {
            delay(2000L)
            if (loginDetected) return@LaunchedEffect
            if (checkLoginOnce()) {
                loginDetected = true
                onLoggedIn()
                return@LaunchedEffect
            }
        }
        logDomState("轮询结束")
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
                            settings.databaseEnabled = true
                            CookieManager.getInstance().setAcceptCookie(true)
                            // 厂商登录常在第三方域名完成，须放行第三方 Cookie 否则会话立不起来。
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            // 去掉 WebView 标识（; wv）：部分厂商站对内嵌 WebView 会给降级页或 App 跳转页，
                            // 伪装成普通 Chrome 才能拿到正常网页。
                            settings.userAgentString = settings.userAgentString
                                ?.replace("; wv", "")
                                ?.replace(" Version/4.0", "")
                            // 不读缓存：坏缓存会让页面一直白屏。
                            settings.cacheMode = WebSettings.LOAD_NO_CACHE
                            settings.setSupportMultipleWindows(true)
                            settings.javaScriptCanOpenWindowsAutomatically = true
                            // 每次打开都清一次缓存：坏缓存会让页面一直白屏。
                            clearCache(true)
                            webViewClient = object : WebViewClient() {
                                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                                    loadError = null
                                    consoleError = null
                                    loadProgress = 0
                                    AppDebugLogStore.i("AccountLogin", "开始加载 ${vendor.displayName} $url")
                                }

                                override fun onPageFinished(view: WebView, url: String) {
                                    AppDebugLogStore.i("AccountLogin", "加载完成 ${vendor.displayName} $url")
                                    checkLogin { loggedIn ->
                                        if (loggedIn && !loginDetected) {
                                            loginDetected = true
                                            AppDebugLogStore.i("AccountLogin", "检测到已登录 ${vendor.displayName}")
                                            onLoggedIn()
                                        }
                                    }
                                    logDomState("加载完成")
                                }

                                // 只放 http(s) 在 WebView 内打开：厂商页常在移动端跳 App 深链
                                // （doubao:// 等），WebView 打不开会直接白屏，拦下来留在网页上。
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    val scheme = request.url.scheme?.lowercase()
                                    val blocked = scheme != "http" && scheme != "https"
                                    if (blocked) {
                                        AppDebugLogStore.i("AccountLogin", "拦截非 http(s) 跳转 ${vendor.displayName} ${request.url}")
                                    }
                                    return blocked
                                }

                                // 主页面加载失败时别静默白屏：把错误打出来，方便定位。
                                override fun onReceivedError(
                                    view: WebView,
                                    request: WebResourceRequest,
                                    error: WebResourceError
                                ) {
                                    if (request.isForMainFrame) {
                                        loadError = "页面加载失败：${error.errorCode} ${error.description}"
                                        AppDebugLogStore.e(
                                            "AccountLogin",
                                            "页面加载失败 ${vendor.displayName} ${error.errorCode} ${error.description} ${request.url}"
                                        )
                                    } else {
                                        // 子资源（JS/CSS/图片）失败不会触发主页面错误，但会让页面一直白屏，单独记下来。
                                        AppDebugLogStore.e(
                                            "AccountLogin",
                                            "子资源加载失败 ${vendor.displayName} ${error.errorCode} ${error.description} ${request.url}"
                                        )
                                    }
                                }

                                @Suppress("DEPRECATION")
                                override fun onReceivedError(
                                    view: WebView,
                                    errorCode: Int,
                                    description: String,
                                    failingUrl: String
                                ) {
                                    loadError = "页面加载失败：$errorCode $description"
                                    AppDebugLogStore.e("AccountLogin", "页面加载失败 ${vendor.displayName} $errorCode $description $failingUrl")
                                }

                                override fun onReceivedHttpError(
                                    view: WebView,
                                    request: WebResourceRequest,
                                    errorResponse: WebResourceResponse
                                ) {
                                    if (request.isForMainFrame && errorResponse.statusCode >= 400) {
                                        loadError = "页面加载失败：HTTP ${errorResponse.statusCode}"
                                        AppDebugLogStore.e(
                                            "AccountLogin",
                                            "页面 HTTP 错误 ${vendor.displayName} ${errorResponse.statusCode} ${request.url}"
                                        )
                                    }
                                }
                            }
                            // 部分厂商登录用 window.open 弹新窗口：没 WebChromeClient 会直接丢掉，
                            // 看起来就是登录后一片空白；接到新窗口后在当前 WebView 内打开。
                            webChromeClient = object : WebChromeClient() {
                                override fun onCreateWindow(
                                    view: WebView,
                                    isDialog: Boolean,
                                    isUserGesture: Boolean,
                                    resultMsg: Message
                                ): Boolean {
                                    val popup = WebView(view.context).apply {
                                        settings.javaScriptEnabled = true
                                        settings.domStorageEnabled = true
                                        webViewClient = object : WebViewClient() {
                                            override fun shouldOverrideUrlLoading(
                                                v: WebView,
                                                request: WebResourceRequest
                                            ): Boolean {
                                                view.loadUrl(request.url.toString())
                                                return true
                                            }

                                            override fun onPageStarted(
                                                v: WebView,
                                                url: String,
                                                favicon: Bitmap?
                                            ) {
                                                if (url.startsWith("about:")) return
                                                v.stopLoading()
                                                view.loadUrl(url)
                                            }
                                        }
                                    }
                                    (resultMsg.obj as? WebView.WebViewTransport)?.webView = popup
                                    resultMsg.sendToTarget()
                                    return true
                                }

                                override fun onProgressChanged(view: WebView, newProgress: Int) {
                                    loadProgress = newProgress
                                }

                                // 页面 JS 报错直接显示出来：白屏时能看到底是脚本挂了还是压根没加载。
                                override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                                    if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                                        consoleError = message.message()
                                        AppDebugLogStore.e("AccountLogin", "页面脚本报错 ${vendor.displayName}：${message.message()}")
                                    }
                                    return super.onConsoleMessage(message)
                                }
                            }
                            val webViewPackage = WebView.getCurrentWebViewPackage()
                            AppDebugLogStore.i(
                                "AccountLogin",
                                "打开登录 ${vendor.displayName}，WebView=${webViewPackage?.versionName}，UA=${settings.userAgentString}"
                            )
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
                if (loadProgress in 1..99) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        "加载中… $loadProgress%",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (consoleError != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        "页面脚本报错：${consoleError ?: ""}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                if (loadError != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        loadError ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(onClick = {
                        loadError = null
                        webView?.reload()
                    }) { Text("重新加载") }
                }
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
