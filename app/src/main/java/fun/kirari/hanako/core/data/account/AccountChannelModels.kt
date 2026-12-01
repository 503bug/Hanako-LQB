package `fun`.kirari.hanako.core.data.account

import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * 账号通道：无 API Key 时的答题通道。
 *
 * 平台限制说明：Android 没有公开接口能让第三方 App（豆包、Kimi 等）在后台接图并把答案
 * 回传给我们；无障碍自动化又必须把对方 App 切到前台，违反“正式答题不切换屏幕”的硬性要求。
 * 所以通道的传输层走厂商网页版会话（与 App 内同一账号），跑在我们自己进程内的后台 WebView 里，
 * 全程不启动任何外部 Activity、不切屏；App 本体只用于自动检测“装了哪个、是否在后台运行”。
 * [AccountChannelClient] 是传输层接口，以后如需换传输方式（如厂商开放官方接口）只需换实现。
 */

/** 账号登录态。 */
enum class AccountLoginState {
    NOT_LOGGED_IN,
    LOGGED_IN,
    EXPIRED,
    UNKNOWN
}

/**
 * 支持的 AI 厂商档案。
 *
 * [loginUrl]/[chatUrl] 是网页版登录与对话地址；[cookieDomains] 用于判断网页会话是否有效；
 * [loggedInCheckJs] 是在对话页执行的 JS 表达式，返回 true 表示处于登录态；
 * [answerTextJs] 是读取最新一条回答正文的 JS 表达式。
 * 注意：各厂商页面结构会变，这两段 JS 需对照线上页面核对，失效时连通性测试会直接报出来。
 */
enum class AccountVendor(
    val displayName: String,
    val packageName: String,
    val loginUrl: String,
    val chatUrl: String,
    val cookieDomains: List<String>,
    val loggedInCheckJs: String,
    val answerTextJs: String
) {
    DOUBAO(
        displayName = "豆包",
        packageName = "com.larus.nova",
        loginUrl = "https://www.doubao.com/chat/",
        chatUrl = "https://www.doubao.com/chat/",
        cookieDomains = listOf("doubao.com"),
        loggedInCheckJs = "(function(){var t=document.body.innerText.slice(0,3000);return !!document.querySelector('textarea') && t.indexOf('登录')<0;})()",
        answerTextJs = "(function(){var els=document.querySelectorAll('[class*=\"message-content\"],[data-role=\"assistant\"]');if(!els.length)return '';return els[els.length-1].innerText||'';})()"
    ),
    KIMI(
        displayName = "Kimi",
        packageName = "com.moonshot.kimi",
        loginUrl = "https://kimi.moonshot.cn/",
        chatUrl = "https://kimi.moonshot.cn/",
        cookieDomains = listOf("kimi.moonshot.cn"),
        loggedInCheckJs = "(function(){return !!document.querySelector('textarea') && document.body.innerText.indexOf('登录')<0;})()",
        answerTextJs = "(function(){var els=document.querySelectorAll('[class*=\"content\"],[data-role=\"assistant\"]');if(!els.length)return '';return els[els.length-1].innerText||'';})()"
    ),
    DEEPSEEK(
        displayName = "DeepSeek",
        packageName = "com.deepseek.chat",
        loginUrl = "https://chat.deepseek.com/",
        chatUrl = "https://chat.deepseek.com/",
        cookieDomains = listOf("chat.deepseek.com"),
        loggedInCheckJs = "(function(){return !!document.querySelector('textarea') && document.body.innerText.indexOf('登录')<0;})()",
        answerTextJs = "(function(){var els=document.querySelectorAll('[class*=\"message\"],[data-role=\"assistant\"]');if(!els.length)return '';return els[els.length-1].innerText||'';})()"
    ),
    YUANBAO(
        displayName = "元宝",
        packageName = "com.tencent.hunyuan",
        loginUrl = "https://yuanbao.tencent.com/chat/",
        chatUrl = "https://yuanbao.tencent.com/chat/",
        cookieDomains = listOf("yuanbao.tencent.com"),
        loggedInCheckJs = "(function(){return !!document.querySelector('textarea') && document.body.innerText.indexOf('登录')<0;})()",
        answerTextJs = "(function(){var els=document.querySelectorAll('[class*=\"message\"],[data-role=\"assistant\"]');if(!els.length)return '';return els[els.length-1].innerText||'';})()"
    ),
    WENXIN(
        displayName = "文心一言",
        packageName = "com.baidu.newapp",
        loginUrl = "https://yiyan.baidu.com/",
        chatUrl = "https://yiyan.baidu.com/",
        cookieDomains = listOf("yiyan.baidu.com"),
        loggedInCheckJs = "(function(){return !!document.querySelector('textarea') && document.body.innerText.indexOf('登录')<0;})()",
        answerTextJs = "(function(){var els=document.querySelectorAll('[class*=\"message\"],[data-role=\"assistant\"]');if(!els.length)return '';return els[els.length-1].innerText||'';})()"
    ),
    QIANWEN(
        displayName = "千问",
        packageName = "com.aliyun.tongyi",
        loginUrl = "https://tongyi.aliyun.com/qianwen/",
        chatUrl = "https://tongyi.aliyun.com/qianwen/",
        cookieDomains = listOf("tongyi.aliyun.com"),
        loggedInCheckJs = "(function(){return !!document.querySelector('textarea') && document.body.innerText.indexOf('登录')<0;})()",
        answerTextJs = "(function(){var els=document.querySelectorAll('[class*=\"message\"],[data-role=\"assistant\"]');if(!els.length)return '';return els[els.length-1].innerText||'';})()"
    ),
    ZHIPU(
        displayName = "智谱清言",
        packageName = "com.zhipuai.qingyan",
        loginUrl = "https://chatglm.cn/",
        chatUrl = "https://chatglm.cn/",
        cookieDomains = listOf("chatglm.cn"),
        loggedInCheckJs = "(function(){return !!document.querySelector('textarea') && document.body.innerText.indexOf('登录')<0;})()",
        answerTextJs = "(function(){var els=document.querySelectorAll('[class*=\"message\"],[data-role=\"assistant\"]');if(!els.length)return '';return els[els.length-1].innerText||'';})()"
    ),
    XINGHUO(
        displayName = "讯飞星火",
        packageName = "com.iflytek.spark",
        loginUrl = "https://xinghuo.xfyun.cn/",
        chatUrl = "https://xinghuo.xfyun.cn/",
        cookieDomains = listOf("xinghuo.xfyun.cn"),
        loggedInCheckJs = "(function(){return !!document.querySelector('textarea') && document.body.innerText.indexOf('登录')<0;})()",
        answerTextJs = "(function(){var els=document.querySelectorAll('[class*=\"message\"],[data-role=\"assistant\"]');if(!els.length)return '';return els[els.length-1].innerText||'';})()"
    ),
    METASO(
        displayName = "秘塔AI搜索",
        packageName = "com.metaso",
        loginUrl = "https://metaso.cn/",
        chatUrl = "https://metaso.cn/",
        cookieDomains = listOf("metaso.cn"),
        loggedInCheckJs = "(function(){return !!(document.querySelector('textarea,input[type=\"text\"]')) && document.body.innerText.indexOf('登录')<0;})()",
        answerTextJs = "(function(){var els=document.querySelectorAll('[class*=\"message\"],[class*=\"answer\"],[data-role=\"assistant\"]');if(!els.length)return '';return els[els.length-1].innerText||'';})()"
    ),
    CHATGPT(
        displayName = "ChatGPT",
        packageName = "com.openai.chatgpt",
        loginUrl = "https://chatgpt.com/",
        chatUrl = "https://chatgpt.com/",
        cookieDomains = listOf("chatgpt.com", "openai.com"),
        loggedInCheckJs = "(function(){return !!document.querySelector('textarea') && document.body.innerText.indexOf('Log in')<0;})()",
        answerTextJs = "(function(){var els=document.querySelectorAll('[data-message-author-role=\"assistant\"]');if(!els.length)return '';return els[els.length-1].innerText||'';})()"
    );

    companion object {
        /** 按网页地址反查厂商（登录页加载完成后自动检测账号所属）。 */
        fun vendorForUrl(url: String): AccountVendor? {
            val host = runCatching { java.net.URI(url).host }.getOrNull()?.lowercase().orEmpty()
            if (host.isBlank()) return null
            return entries.firstOrNull { vendor ->
                vendor.cookieDomains.any { domain -> host == domain || host.endsWith(".$domain") }
            }
        }
    }
}

/** 一条已添加的账号通道（登录态由网页会话决定，存在本地只作记录）。 */
@Serializable
data class AccountChannel(
    val id: String = UUID.randomUUID().toString(),
    val vendor: AccountVendor = AccountVendor.DOUBAO,
    val loggedIn: Boolean = false,
    val lastVerifiedAtMillis: Long = 0L,
    val lastTestPassed: Boolean = false
)

/** 账号通道总设置。 */
@Serializable
data class AccountChannelSettings(
    /** 总开关：关闭后作答链路不走账号通道。 */
    val enabled: Boolean = false,
    /** 优先使用账号通道（默认 false：只在对应 API 未配置时才走账号通道）。 */
    val preferAccountChannel: Boolean = false,
    val selectedChannelId: String? = null,
    val channels: List<AccountChannel> = emptyList()
)

/** 选中的答题通道：优先已登录的选中项，否则取第一条已登录通道。 */
fun AccountChannelSettings.selectedAccountChannel(): AccountChannel? {
    val selected = channels.firstOrNull { it.id == selectedChannelId }?.takeIf { it.loggedIn }
    if (selected != null) return selected
    return channels.firstOrNull { it.loggedIn }
}

/** 连通性测试的一步。 */
@Serializable
data class ConnectivityTestStep(
    val label: String,
    val passed: Boolean,
    val detail: String = ""
)

/** 连通性测试结果：四步全部通过才算就绪。 */
@Serializable
data class ConnectivityTestResult(
    val channelId: String,
    val vendor: AccountVendor,
    val steps: List<ConnectivityTestStep> = emptyList(),
    val testedAtMillis: Long = System.currentTimeMillis()
) {
    val passed: Boolean get() = steps.isNotEmpty() && steps.all { it.passed }
    val summary: String
        get() = if (passed) "连通性正常，可以答题" else {
            val failed = steps.firstOrNull { !it.passed }
            "未就绪：${failed?.label ?: "未知原因"}${failed?.detail?.takeIf { it.isNotBlank() }?.let { "（$it）" } ?: ""}"
        }
}

/** 检测到的厂商状态（安装 + 后台运行 + 是否已添加通道）。 */
data class DetectedVendor(
    val vendor: AccountVendor,
    val installed: Boolean,
    val runningInBackground: Boolean,
    val channel: AccountChannel?
)
