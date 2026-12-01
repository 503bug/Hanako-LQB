package `fun`.kirari.hanako.solve.workflow

import `fun`.kirari.hanako.core.model.ProcessingEvent

/**
 * 搜索输出结果（联网搜索已下架后只作历史记录的载体，正常流程下始终为 null）。
 *
 * @param performed     是否实际执行了搜索 API 调用
 * @param results       搜索结果列表（空列表 = 搜索失败或无结果）
 * @param formattedText 格式化后可注入 prompt 的文本，null 表示无可用搜索结果
 * @param keywords      提取的关键词
 * @param skipReason    未搜索的原因，null 表示搜索已执行
 */
internal data class SearchOutcome(
    val performed: Boolean,
    val results: List<SearchHit>,
    val formattedText: String?,
    val keywords: String?,
    val skipReason: SearchSkipReason?
)

/** 单条搜索结果。 */
internal data class SearchHit(
    val title: String,
    val content: String
)

/** 搜索被跳过的原因。 */
internal enum class SearchSkipReason(val displayText: String) {
    DISABLED("开关未开启"),
    AUTOMATION_DISABLED("自动模式未开启搜索"),
    API_KEY_MISSING("API Key 未配置"),
    API_URL_MISSING("API URL 未配置"),
    LLM_NO_TOOL_CALL("模型未调用搜索工具"),
    LLM_NO_KEYWORDS("模型未提供搜索关键词"),
    SEARCH_NO_RESULTS("搜索无结果"),
    SEARCH_API_ERROR("搜索 API 错误")
}

internal fun buildSearchEvent(outcome: SearchOutcome?): ProcessingEvent? {
    if (outcome == null) return null
    return if (outcome.performed && outcome.results.isNotEmpty()) {
        ProcessingEvent(
            title = "联网搜索完成",
            detail = "关键词：${outcome.keywords}，获取 ${outcome.results.size} 条结果"
        )
    } else {
        outcome.skipReason?.let {
            ProcessingEvent(
                title = "联网搜索已跳过",
                detail = it.displayText
            )
        }
    }
}
