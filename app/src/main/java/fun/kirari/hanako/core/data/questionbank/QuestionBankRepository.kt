package `fun`.kirari.hanako.core.data.questionbank

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** 应用内部题库文件（不引入 Room，直接存 JSON）。 */
const val QUESTION_BANK_FILE_NAME = "question_bank.json"

/**
 * 本地题库仓库：读写应用内部文件 question_bank.json。
 *
 * 导入语义：[replace] 全量覆盖（默认），[append] 追加并按归一化题目去重。
 * 检索不调 LLM，[find] 是纯内存匹配。
 */
class QuestionBankRepository(appContext: Context) {
    private val file: File = File(appContext.filesDir, QUESTION_BANK_FILE_NAME)
    private val mutex = Mutex()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    suspend fun load(): QuestionBankData = withContext(Dispatchers.IO) {
        mutex.withLock { readLocked() }
    }

    suspend fun stats(): QuestionBankStats = withContext(Dispatchers.IO) {
        mutex.withLock {
            val data = readLocked()
            QuestionBankStats(
                count = data.entries.size,
                fileName = data.fileName,
                importedAtMillis = data.importedAtMillis
            )
        }
    }

    /** 全量覆盖导入，返回导入后的总条数。 */
    suspend fun replace(entries: List<QuestionBankEntry>, fileName: String): Int =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val deduped = entries.distinctBy { normalizeQuestionText(it.question) }
                val data = QuestionBankData(
                    entries = deduped,
                    importedAtMillis = System.currentTimeMillis(),
                    fileName = fileName
                )
                writeLocked(data)
                deduped.size
            }
        }

    /** 追加导入：按归一化题目去重，已存在的题目不重复写入。返回新增条数。 */
    suspend fun append(entries: List<QuestionBankEntry>, fileName: String): Int =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val current = readLocked()
                val existing = current.entries
                    .map { normalizeQuestionText(it.question) }
                    .toMutableSet()
                val fresh = entries.filter { existing.add(normalizeQuestionText(it.question)) }
                val data = current.copy(
                    entries = current.entries + fresh,
                    importedAtMillis = System.currentTimeMillis(),
                    fileName = fileName
                )
                writeLocked(data)
                fresh.size
            }
        }

    /** 清空题库（保留文件，条目置空）。 */
    suspend fun clear() = withContext(Dispatchers.IO) {
        mutex.withLock {
            writeLocked(QuestionBankData(entries = emptyList(), importedAtMillis = 0L, fileName = ""))
        }
    }

    /** 本地检索：精确 → 包含 → 模糊（阈值见 [QUESTION_BANK_FUZZY_THRESHOLD]）。 */
    suspend fun find(query: String): QuestionBankHit? = withContext(Dispatchers.IO) {
        mutex.withLock { readLocked().entries.findBestMatch(query) }
    }

    private fun readLocked(): QuestionBankData {
        if (!file.exists()) return QuestionBankData()
        return runCatching { json.decodeFromString<QuestionBankData>(file.readText()) }
            .getOrElse { QuestionBankData() }
    }

    private fun writeLocked(data: QuestionBankData) {
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString(data))
    }
}
