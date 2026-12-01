package `fun`.kirari.hanako.core.data.questionbank

import kotlinx.serialization.Serializable
import java.text.Normalizer
import kotlin.math.max

/** 本地题库单条题目。 */
@Serializable
data class QuestionBankEntry(
/** 题目干（必填）。 */
val question: String,
/** 题型（不校验，可空，A 列）：单选 / 多选 / 判断 / 填空 / 简答。 */
val questionType: String = "",
/** 选项列表，不限个数：选项A、选项B……按列顺序填，一直填到“答案”列为止。 */
val options: List<String> = emptyList(),
/** 答案（必填）：单选填 A；多选填 AB / A,B（不限选项个数）；判断填 对 / 错；填空/简答填答案文本。 */
val answer: String,
val explanation: String = "",
val category: String = "",
val difficulty: String = "",
/** 来源行号（Excel 里的行号，1 起；手动条目为 0）。 */
val sourceRow: Int = 0
) {
/** 是否选择题（至少有一个选项）。 */
val isChoice: Boolean
    get() = options.any { it.isNotBlank() }

/** 兼容旧字段：选项A-F（按列表顺序取）。 */
val optionA: String get() = options.getOrElse(0) { "" }
val optionB: String get() = options.getOrElse(1) { "" }
val optionC: String get() = options.getOrElse(2) { "" }
val optionD: String get() = options.getOrElse(3) { "" }
val optionE: String get() = options.getOrElse(4) { "" }
val optionF: String get() = options.getOrElse(5) { "" }

/** 作答面板里展示的答案文本，带来源标记。 */
fun formattedAnswer(): String = buildString {
if (questionType.isNotBlank()) {
append("【本地题库·")
append(questionType.trim())
append("】\n")
} else {
append("【本地题库】\n")
}
append("答案：")
append(answer.trim())
if (explanation.isNotBlank()) {
append("\n解析：")
append(explanation.trim())
}
}
}

/** 题库文件内容（存在应用内部文件 question_bank.json）。 */
@Serializable
data class QuestionBankData(
val entries: List<QuestionBankEntry> = emptyList(),
/** 最近一次导入时间（毫秒时间戳）。 */
val importedAtMillis: Long = 0L,
/** 最近一次导入的文件名。 */
val fileName: String = ""
)

/** 题库统计（设置页展示用）。 */
data class QuestionBankStats(
val count: Int = 0,
val fileName: String = "",
val importedAtMillis: Long = 0L
)

/** 匹配方式。 */
enum class QuestionBankMatchKind(val displayName: String) {
EXACT("精确匹配"),
CONTAINS("包含匹配"),
FUZZY("模糊匹配")
}

/** 一次本地检索的命中结果。 */
data class QuestionBankHit(
val entry: QuestionBankEntry,
/** 0.72 ~ 1.0。 */
val score: Double,
val matchKind: QuestionBankMatchKind
)

/** 模糊匹配阈值：低于该分不算命中。 */
const val QUESTION_BANK_FUZZY_THRESHOLD = 0.72

/**
* 归一化题目文本，供匹配使用：
* 全半角统一（NFKC）→ 小写 → 去掉选项字母标记（A. / （A） 这类）→ 去空白 → 去标点符号。
* 这样 OCR 漏标点、多空格、全角半角混用都不会影响匹配。
*/
fun normalizeQuestionText(raw: String): String {
var text = Normalizer.normalize(raw, Normalizer.Form.NFKC).lowercase()
// 去选项字母干扰：A. / A、 / (A) / （A） 这类标记，字母后面紧跟标点或括号。
text = text.replace(Regex("[(（\\[]\\s*[a-z]\\s*[)）\\]]"), "")
text = text.replace(Regex("(?<![a-z0-9])[a-z][.、．)）:]"), "")
text = text.replace(Regex("\\s+"), "")
text = text.replace(Regex("[\\p{P}\\p{S}]"), "")
return text
}

/** 字符 bigram 集合（中文按字切，英文按字符切；过短文本直接用字符集）。 */
private fun tokenSet(normalized: String): Set<String> {
if (normalized.length < 4) return normalized.toSet().map { it.toString()}.toSet()
return (0 until normalized.length - 1)
.map { normalized.substring(it, it + 2)}
.toSet()
}

private fun jaccard(a: Set<String>, b: Set<String>): Double {
if (a.isEmpty() || b.isEmpty()) return 0.0
val intersection = a.intersect(b).size.toDouble()
val union = a.union(b).size.toDouble()
return if (union == 0.0) 0.0 else intersection / union
}

/**
* 在题库里检索题目。
*
* 优先级：精确匹配（1.0）→ 包含匹配（0.95）→ token Jaccard 模糊匹配（≥ 0.72 取最高分）。
* 返回最佳命中，未命中返回 null。
*/
fun List<QuestionBankEntry>.findBestMatch(query: String): QuestionBankHit? {
val normalizedQuery = normalizeQuestionText(query)
if (normalizedQuery.isBlank()) return null

// 1. 精确匹配
firstOrNull { normalizeQuestionText(it.question) == normalizedQuery}?.let {
return QuestionBankHit(it, 1.0, QuestionBankMatchKind.EXACT)
}

// 2. 包含匹配：题干包含在查询里，或查询包含在题干里（OCR 常带多余选项/说明文字）。
// 取题干更长的那个优先，避免短题干误撞长文本。
val containsHits = filter {
val normalizedEntry = normalizeQuestionText(it.question)
normalizedEntry.isNotBlank() &&
(normalizedQuery.contains(normalizedEntry) || normalizedEntry.contains(normalizedQuery))
}
if (containsHits.isNotEmpty()) {
val best = containsHits.maxByOrNull { normalizeQuestionText(it.question).length}!!
return QuestionBankHit(best, 0.95, QuestionBankMatchKind.CONTAINS)
}

// 3. 模糊匹配：字符 bigram Jaccard。
val queryTokens = tokenSet(normalizedQuery)
var bestEntry: QuestionBankEntry? = null
var bestScore = 0.0
for (entry in this) {
val score = jaccard(queryTokens, tokenSet(normalizeQuestionText(entry.question)))
if (score > bestScore) {
bestScore = score
bestEntry = entry
}
}
val hit = bestEntry?: return null
if (bestScore < QUESTION_BANK_FUZZY_THRESHOLD) return null
return QuestionBankHit(hit, max(bestScore, QUESTION_BANK_FUZZY_THRESHOLD), QuestionBankMatchKind.FUZZY)
}
