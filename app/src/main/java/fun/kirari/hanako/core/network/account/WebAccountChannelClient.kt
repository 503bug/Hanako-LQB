package `fun`.kirari.hanako.core.network.account

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import `fun`.kirari.hanako.core.debug.AppDebugLogStore
import `fun`.kirari.hanako.core.data.account.AccountChannel
import `fun`.kirari.hanako.core.data.account.AccountChannelDetector
import `fun`.kirari.hanako.core.data.account.AccountVendor
import `fun`.kirari.hanako.core.data.account.ConnectivityTestResult
import `fun`.kirari.hanako.core.data.account.ConnectivityTestStep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONTokener
import kotlin.coroutines.resume

/**
 * 账号通道传输层接口。
 *
 * 硬性约束：[ask] 全程不得启动任何外部 Activity、不得切屏。实现只能用本进程内的
 * WebView/网络会话完成“发图 → 等答案 → 回读”。
 */
interface AccountChannelClient {
    /** 把截图与题目发给已登录的厂商会话，返回回答正文。 */
    suspend fun ask(
        channel: AccountChannel,
        imageBase64Jpeg: String,
        prompt: String,
        timeoutMillis: Long = 120_000L
    ): String

    /** 设置页连通性测试：安装 → 后台运行 → 网页会话 → 对话页登录态，四步全过才算就绪。 */
    suspend fun testConnectivity(channel: AccountChannel): ConnectivityTestResult

    /** 网页会话是否有效（Cookie 非空）。 */
    suspend fun hasValidSession(channel: AccountChannel): Boolean
}

class AccountChannelException(message: String) : Exception(message)

/**
 * 网页版会话实现：用本进程后台 WebView 打开厂商对话页（与 App 内同一账号登录一次后
 * 会话常驻），JS 注入上传截图、填写题目、点发送，再轮询读取最新回答。
 *
 * 注意：各厂商页面结构会变，[AccountVendor.loggedInCheckJs] /
 * [AccountVendor.answerTextJs] 与下方发图/发送选择器需对照线上页面核对；失效时
 * [testConnectivity] 与 [ask] 会直接报错，不会静默返回空答案。
 */
class WebAccountChannelClient(
    private val appContext: Context
) : AccountChannelClient {

    private var webView: WebView? = null

    private suspend fun ensureWebView(): WebView = withContext(Dispatchers.Main) {
        webView?.let { return@withContext it }
        WebView(appContext).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.allowFileAccess = false
            // 与登录弹窗一致：去掉 wv 标识、不读缓存，避免厂商站给降级页。
            settings.userAgentString = settings.userAgentString
                ?.replace("; wv", "")
                ?.replace(" Version/4.0", "")
            settings.cacheMode = WebSettings.LOAD_NO_CACHE
            CookieManager.getInstance().setAcceptCookie(true)
            // 厂商登录常在第三方域名（如统一账号域）完成，须放行第三方 Cookie 否则会话立不起来。
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webViewClient = object : WebViewClient() {}
            webView = this
        }
    }

    /** evaluateJavascript 的返回值是 JSON 编码字符串，这里解码回原始字符串。 */
    private fun decodeJsResult(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null") return ""
        return runCatching { (JSONTokener(raw).nextValue() as? String).orEmpty() }.getOrDefault(raw)
    }

    private suspend fun evalJs(js: String): String = withContext(Dispatchers.Main) {
        val view = ensureWebView()
        suspendCancellableCoroutine { cont ->
            view.evaluateJavascript(js) { raw ->
                if (cont.isActive) cont.resume(decodeJsResult(raw))
            }
        }
    }

    private suspend fun loadUrlAndWait(url: String, timeoutMillis: Long = 30_000L): Boolean {
        val view = ensureWebView()
        return withContext(Dispatchers.Main) {
            val loaded = withTimeoutOrNull(timeoutMillis) {
                suspendCancellableCoroutine { cont ->
                    view.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String) {
                            if (cont.isActive) cont.resume(true)
                        }

                        // 只放 http(s) 在 WebView 内打开：厂商页跳 App 深链时 WebView 打不开会白屏。
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            val scheme = request.url.scheme?.lowercase()
                            return scheme != "http" && scheme != "https"
                        }
                    }
                    view.loadUrl(url)
                }
            } ?: false
            if (loaded) {
                AppDebugLogStore.i("AccountChannel", "页面加载完成 $url")
            } else {
                AppDebugLogStore.e("AccountChannel", "页面加载超时 ${timeoutMillis}ms $url")
            }
            loaded
        }
    }

    override suspend fun hasValidSession(channel: AccountChannel): Boolean =
        withContext(Dispatchers.Main) {
            ensureWebView()
            val cookies = CookieManager.getInstance()
            channel.vendor.cookieDomains.any { domain ->
                cookies.getCookie("https://$domain").orEmpty().isNotBlank()
            }
        }

    override suspend fun testConnectivity(channel: AccountChannel): ConnectivityTestResult {
        val vendor = channel.vendor
        val steps = mutableListOf<ConnectivityTestStep>()
        val installed = AccountChannelDetector.isVendorAppInstalled(appContext, vendor)
        steps += ConnectivityTestStep(
            label = "已安装${vendor.displayName} App",
            passed = installed,
            detail = if (installed) "" else "未检测到 ${vendor.packageName}，请先安装对应 App"
        )
        val running = if (installed) {
            AccountChannelDetector.isVendorAppRunning(appContext, vendor)
        } else {
            false
        }
        steps += ConnectivityTestStep(
            label = "${vendor.displayName} App 在后台运行中",
            passed = running,
            detail = if (running) "" else "系统限制：新版 Android 不返回其他 App 的进程状态，查不到不代表没运行，仅供参考",
            required = false
        )
        val sessionOk = hasValidSession(channel)
        steps += ConnectivityTestStep(
            // 只看 Cookie 是否存在，不代表已登录：厂商首次打开就会写 Cookie，没登录也算通过。
            label = "网页 Cookie 已保存",
            passed = sessionOk,
            detail = if (sessionOk) "" else "请在账号登录页用同一账号登录一次"
        )
        var pageOk = false
        var pageDetail = ""
        if (sessionOk) {
            pageOk = loadUrlAndWait(vendor.chatUrl) &&
                evalJs(vendor.loggedInCheckJs).trim() == "true"
            if (!pageOk) pageDetail = "对话页未处于登录态，或页面结构已变化"
        }
        steps += ConnectivityTestStep(
            label = "对话页可达且处于登录态",
            passed = pageOk,
            detail = pageDetail
        )
        AppDebugLogStore.i(
            "AccountChannel",
            "连通性测试 ${vendor.displayName}：" + steps.joinToString("；") {
                "${it.label}=${if (it.passed) "通过" else "失败"}"
            }
        )
        return ConnectivityTestResult(
            channelId = channel.id,
            vendor = vendor,
            steps = steps
        )
    }

    override suspend fun ask(
        channel: AccountChannel,
        imageBase64Jpeg: String,
        prompt: String,
        timeoutMillis: Long
    ): String {
        val vendor = channel.vendor
        if (!hasValidSession(channel)) {
            throw AccountChannelException("${vendor.displayName} 账号未登录，请先在设置 → 账号登录里登录")
        }
        if (!loadUrlAndWait(vendor.chatUrl)) {
            throw AccountChannelException("打不开${vendor.displayName}对话页，请检查网络后重试")
        }
        if (evalJs(vendor.loggedInCheckJs).trim() != "true") {
            throw AccountChannelException("${vendor.displayName} 网页会话已过期，请重新登录")
        }
        val sendResult = evalJs(buildAskJs(imageBase64Jpeg, prompt))
        if (sendResult.startsWith("error:")) {
            throw AccountChannelException("发送题目失败：${sendResult.removePrefix("error:")}")
        }
        val deadline = System.currentTimeMillis() + timeoutMillis
        var lastText = ""
        var stableCount = 0
        while (System.currentTimeMillis() < deadline) {
            delay(2000L)
            val text = evalJs(vendor.answerTextJs).trim()
            if (text.isNotBlank() && text == lastText) {
                stableCount++
                if (stableCount >= 2) return text
            } else {
                stableCount = 0
                lastText = text
            }
        }
        return lastText.ifBlank {
            throw AccountChannelException("${vendor.displayName} 长时间没有返回答案，请在对应 App 里确认问题已发出")
        }
    }

    /**
     * 发图 + 填题 + 发送的 JS：
     * 先把图片塞进页面的 file input（DataTransfer 方式），再用原生 setter 填题目触发
     * React/Vue 的 input 事件，最后点发送按钮（无发送按钮时回车发送）。
     */
    private fun buildAskJs(imageBase64Jpeg: String, prompt: String): String {
        val dataUrl = org.json.JSONObject.quote("data:image/jpeg;base64,$imageBase64Jpeg")
        val promptJson = org.json.JSONObject.quote(prompt)
        return """
            (function(){
              try {
                var dataUrl = $dataUrl;
                var prompt = $promptJson;
                var fileInput = document.querySelector('input[type=file]');
                if (fileInput) {
                  fetch(dataUrl).then(function(r){return r.blob();}).then(function(b){
                    var f = new File([b], 'screenshot.jpg', {type:'image/jpeg'});
                    var dt = new DataTransfer(); dt.items.add(f);
                    fileInput.files = dt.files;
                    fileInput.dispatchEvent(new Event('change', {bubbles:true}));
                  });
                }
                var ta = document.querySelector('textarea') || document.querySelector('[contenteditable="true"]');
                if (!ta) return 'error:找不到输入框，页面结构可能已变化';
                if (ta.tagName === 'TEXTAREA') {
                  var setter = Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype, 'value').set;
                  setter.call(ta, prompt);
                } else {
                  ta.innerText = prompt;
                }
                ta.dispatchEvent(new Event('input', {bubbles:true}));
                setTimeout(function(){
                  var btn = document.querySelector('button[type=submit], form button[type=submit]');
                  if (btn) { btn.click(); }
                  else { ta.dispatchEvent(new KeyboardEvent('keydown', {key:'Enter', bubbles:true})); }
                }, 1500);
                return 'ok';
              } catch (e) { return 'error:' + e.message; }
            })()
        """.trimIndent()
    }
}
