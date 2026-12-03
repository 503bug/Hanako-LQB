package `fun`.kirari.hanako.core.data.document

import android.content.Context
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.util.PDFBoxResourceLoader
import org.apache.poi.hwpf.HWPFDocument
import org.apache.poi.hwpf.extractor.WordExtractor
import org.apache.poi.xwpf.usermodel.XWPFDocument
import java.io.ByteArrayInputStream
import java.io.InputStream

/** 文档解析失败时抛出的异常。 */
class DocumentExtractException(message: String) : Exception(message)

/** 单个上传文件读取上限（20MB），超了直接报错，避免大文件把内存撑爆。 */
const val DOCUMENT_MAX_FILE_BYTES = 20 * 1024 * 1024

/**
 * PDFBox 的懒初始化兜底（幂等）。
 *
 * PDFBox Android 版要求先调 PDFBoxResourceLoader.init(context)，否则首次
 * 解析 PDF 时 GlyphList 类初始化失败（glyphlist.txt not found →
 * ExceptionInInitializerError），此后 PDFTextStripper 类被标记失败，再解析
 * 只报 NoClassDefFoundError。HanakoApplication.onCreate 里已初始化一次，
 * 这里再兜底一次，覆盖 Application 初始化被跳过 / 进程内首次调用即 PDF 的情况。
 */
@Volatile
private var pdfBoxInitialized = false

fun ensurePdfBoxInitialized(context: Context?) {
    if (pdfBoxInitialized || context == null) return
    synchronized(DocumentExtractException::class.java) {
        if (pdfBoxInitialized) return
        runCatching { PDFBoxResourceLoader.init(context) }.onSuccess { pdfBoxInitialized = true }
    }
}

/**
 * 从上传的文件流里读出正文。
 *
 * 支持：docx（段落 + 表格）、doc（旧版 Word）、pdf、txt / md / csv。
 * 注意：不要在文件顶层直接创建 POI / PDFBox 的对象——它们的类初始化
 * （log4j 等）一旦失败，整个文件类会被标记失败，此后只报 NoClassDefFoundError。
 * 所有解析都在函数里现用现建。
 *
 * @param context 用于 PDFBox 懒初始化；传 null 时跳过兜底（仍可解析非 PDF）。
 */
fun extractDocumentText(input: InputStream, fileName: String, context: Context? = null): String {
    val bytes = readCapped(input)
    val ext = fileName.substringAfterLast('.', "").lowercase()
    val text = when (ext) {
        "docx" -> extractDocx(ByteArrayInputStream(bytes))
        "doc" -> extractDoc(ByteArrayInputStream(bytes))
        "pdf" -> extractPdf(ByteArrayInputStream(bytes), context)
        "txt", "md", "csv" -> bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
        else -> throw DocumentExtractException(
            "不支持的文件格式：${ext.ifBlank { "（无扩展名）" }}（支持 docx、doc、pdf、txt、md、csv）"
        )
    }
    val cleaned = text.trim()
    if (cleaned.isBlank()) {
        throw DocumentExtractException("文件里没有读到文字（可能是扫描版 PDF 或空文件）")
    }
    return if (cleaned.length > DOCUMENT_MAX_CHARS) {
        cleaned.substring(0, DOCUMENT_MAX_CHARS)
    } else {
        cleaned
    }
}

private fun readCapped(input: InputStream): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(8192)
    var total = 0
    while (true) {
        val n = input.read(buf)
        if (n < 0) break
        total += n
        if (total > DOCUMENT_MAX_FILE_BYTES) {
            throw DocumentExtractException("文件过大（超过 20MB），请拆小后上传")
        }
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}

private fun extractDocx(input: InputStream): String {
    XWPFDocument(input).use { doc ->
        val parts = mutableListOf<String>()
        for (paragraph in doc.paragraphs) {
            val text = paragraph.text.trim()
            if (text.isNotEmpty()) parts.add(text)
        }
        for (table in doc.tables) {
            for (row in table.rows) {
                val cells = row.tableCells.map { cell ->
                    cell.paragraphs.joinToString(" ") { it.text.trim() }
                }.filter { it.isNotBlank() }
                if (cells.isNotEmpty()) parts.add(cells.joinToString("\t"))
            }
        }
        return parts.joinToString("\n")
    }
}

private fun extractDoc(input: InputStream): String {
    HWPFDocument(input).use { doc ->
        WordExtractor(doc).use { extractor ->
            return extractor.text
                .replace('\r', '\n')
        }
    }
}

private fun extractPdf(input: InputStream, context: Context?): String {
    ensurePdfBoxInitialized(context)
    try {
        PDDocument.load(input).use { doc ->
            return PDFTextStripper().getText(doc)
        }
    } catch (e: ExceptionInInitializerError) {
        // GlyphList 类初始化失败（资源未找到）：PDFBox 未正确初始化。
        // 类已被标记失败，本次进程内再试也只会报 NoClassDefFoundError，
        // 转成可读错误，让用户重启应用后重试。
        throw DocumentExtractException("PDF 解析组件未初始化，请重启应用后重试")
    } catch (e: NoClassDefFoundError) {
        throw DocumentExtractException("PDF 解析组件未初始化，请重启应用后重试")
    }
}
