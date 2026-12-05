package `fun`.kirari.hanako.solve.workflow.tools

import `fun`.kirari.hanako.core.model.ProcessingEvent

internal data class ToolResult(
    val text: String,
    val events: List<ProcessingEvent> = emptyList(),
    val hasSideEffect: Boolean = false,
    val summary: String? = null
)
