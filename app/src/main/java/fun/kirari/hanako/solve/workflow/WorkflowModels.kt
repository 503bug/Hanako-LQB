package `fun`.kirari.hanako.solve.workflow

import android.graphics.Bitmap
import `fun`.kirari.hanako.core.data.verification.SourceAnswer
import `fun`.kirari.hanako.core.data.verification.VerificationResult
import `fun`.kirari.hanako.solve.model.AutomationResult
import `fun`.kirari.hanako.core.model.ProcessingCheckpointSummary
import `fun`.kirari.hanako.solve.workflow.ProcessingPipeline
import `fun`.kirari.hanako.solve.workflow.WorkflowCheckpoint

internal data class CapturedImages(
    val historyId: String,
    val bitmaps: List<Bitmap>,
    val screenshotPaths: List<String>
)

internal data class OcrNodeInput(
    val capturedImages: CapturedImages,
    val models: ProcessingPipeline.ResolvedModels
)

internal data class OcrNodeOutput(
    val text: String,
    val pageTexts: List<String>,
    val providerInfo: String
)

internal data class AnswerNodeInput(
    val capturedImages: CapturedImages,
    val models: ProcessingPipeline.ResolvedModels,
    val ocrOutput: OcrNodeOutput?,
    /** 语音模式下已经转写好的文本；null 表示这次没有语音输入。 */
    val audioTranscript: String? = null,
    /** 文档知识库召回的参考资料（已标来源文档名）；null 表示本次没有引用文档。 */
    val documentContext: String? = null
)

internal data class AnswerNodeOutput(
    val answer: String,
    val searchOutcome: SearchOutcome?,
    val messageTraceSummary: String
)

internal data class AnswerWorkflowOutput(
    val capturedImages: CapturedImages,
    val ocrOutput: OcrNodeOutput?,
    val answerOutput: AnswerNodeOutput,
    val checkpoints: List<WorkflowCheckpoint>,
    /** 交叉验证各路独立答案（可信度已调整）；未做验证时为空。 */
    val verifiedAnswers: List<SourceAnswer> = emptyList(),
    /** 交叉验证结论；未做验证时为 null。 */
    val verification: VerificationResult? = null
)

internal data class AutomationNodeInput(
    val capturedImages: CapturedImages,
    val models: ProcessingPipeline.ResolvedModels,
    val ocrOutput: OcrNodeOutput?,
    /** 语音模式下已经转写好的文本；null 表示这次没有语音输入。 */
    val audioTranscript: String? = null
)

internal data class AutomationNodeOutput(
    val automationResult: AutomationResult,
    val searchOutcome: SearchOutcome?,
    val toolTraceSummary: String
)

internal data class AutomationWorkflowOutput(
    val capturedImages: CapturedImages,
    val ocrOutput: OcrNodeOutput?,
    val automationOutput: AutomationNodeOutput,
    val checkpoints: List<WorkflowCheckpoint>,
    /** 交叉验证各路独立答案（可信度已调整）；未做验证时为空。 */
    val verifiedAnswers: List<SourceAnswer> = emptyList(),
    /** 交叉验证结论；未做验证时为 null。 */
    val verification: VerificationResult? = null
)

internal fun List<WorkflowCheckpoint>.toProcessingCheckpointSummaries(): List<ProcessingCheckpointSummary> {
    return map { checkpoint ->
        ProcessingCheckpointSummary(
            nodeId = checkpoint.nodeId,
            inputSummary = checkpoint.inputSummary,
            outputSummary = checkpoint.outputSummary,
            artifacts = checkpoint.artifacts,
            replayable = checkpoint.replayable,
            resumable = checkpoint.resumable,
            createdAtMillis = checkpoint.createdAtMillis
        )
    }
}
