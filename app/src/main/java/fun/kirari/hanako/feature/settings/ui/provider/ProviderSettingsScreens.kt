package `fun`.kirari.hanako.feature.settings.ui.provider

import `fun`.kirari.hanako.feature.settings.ui.settings.DeleteConfirmDialog


import android.content.ClipDescription
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import `fun`.kirari.hanako.core.data.AppSettings
import `fun`.kirari.hanako.core.data.ImportedProviderConfig
import `fun`.kirari.hanako.core.data.ModelProviderConfig
import `fun`.kirari.hanako.core.data.ProviderPreset
import `fun`.kirari.hanako.core.data.availableProviders
import `fun`.kirari.hanako.core.data.displayName
import `fun`.kirari.hanako.core.data.isProtectedKirariProvider
import `fun`.kirari.hanako.core.data.parseImportedProviderConfig
import `fun`.kirari.hanako.feature.home.presentation.RegisterScrollToTopHandler
import `fun`.kirari.hanako.feature.settings.presentation.ConnectionTestState
import `fun`.kirari.hanako.feature.settings.presentation.ModelDetectionState
import `fun`.kirari.hanako.feature.settings.presentation.ModelDetectionStatus
import `fun`.kirari.hanako.feature.settings.presentation.ProviderImportOutcome
import kotlinx.coroutines.launch

@Composable
fun ProviderSettingsScreen(
    scrollRoute: String,
    settings: AppSettings,
    onAddProvider: (ProviderPreset) -> Unit,
    onDeleteProvider: (String) -> Unit,
    onOpenProvider: (String) -> Unit,
    onImportProvider: (ImportedProviderConfig) -> ProviderImportOutcome,
    onDetectModels: (ModelProviderConfig) -> Unit,
    onResetDetection: (String) -> Unit,
    detectionStates: Map<String, ModelDetectionState>
) {
    val context = LocalContext.current
    var deleteTargetId by remember { mutableStateOf<String?>(null) }
    var pendingImport by remember { mutableStateOf<PendingProviderImport?>(null) }
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    RegisterScrollToTopHandler(route = scrollRoute) {
        coroutineScope.launch {
            listState.animateScrollToItem(0)
        }
    }

    // 粘贴导入后立即检测模型，检测出结果时用 Toast 告诉用户。
    val pendingDetection = detectionStates[pendingImport?.providerId]
    LaunchedEffect(pendingDetection) {
        val pending = pendingImport ?: return@LaunchedEffect
        val state = pendingDetection ?: return@LaunchedEffect
        val verb = if (pending.updatedExisting) "已更新" else "已导入"
        when (state.status) {
            ModelDetectionStatus.SUCCESS -> {
                Toast.makeText(context, "$verb${pending.name}，检测到 ${state.modelCount} 个模型", Toast.LENGTH_SHORT).show()
                pendingImport = null
            }
            ModelDetectionStatus.FAILED -> {
                val reason = state.errorMessage.take(80)
                Toast.makeText(context, "$verb${pending.name}，检测失败：$reason", Toast.LENGTH_LONG).show()
                pendingImport = null
            }
            else -> Unit
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "模型提供方",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
                Box {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = {
                            val clipboard = context.getSystemService(ClipboardManager::class.java)
                            val text = clipboard
                                ?.takeIf { it.hasPrimaryClip() }
                                ?.primaryClip
                                ?.takeIf { clip ->
                                    val description = clipboard.primaryClipDescription
                                    description == null ||
                                        description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) ||
                                        description.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML)
                                }
                                ?.getItemAt(0)
                                ?.coerceToText(context)
                                ?.toString()
                                .orEmpty()
                            val imported = parseImportedProviderConfig(text)
                            if (imported == null) {
                                Toast.makeText(context, "未识别到 URL 或 API Key", Toast.LENGTH_SHORT).show()
                            } else {
                                val outcome = onImportProvider(imported)
                                val provider = outcome.provider
                                onResetDetection(provider.id)
                                onDetectModels(provider)
                                pendingImport = PendingProviderImport(
                                    providerId = provider.id,
                                    name = provider.name,
                                    updatedExisting = outcome.updatedExisting
                                )
                                val verb = if (outcome.updatedExisting) "已更新" else "已导入"
                                Toast.makeText(context, "$verb${provider.name}，正在检测模型…", Toast.LENGTH_SHORT).show()
                            }
                        }) {
                            Text("粘贴导入")
                        }
                        TextButton(onClick = { onAddProvider(ProviderPreset.CUSTOM) }) {
                            Text("新增自定义提供方")
                        }
                    }
                }
            }
        }
        items(settings.availableProviders(), key = { it.id }) { provider ->
            ProviderListItem(
                provider = provider,
                onOpenProvider = onOpenProvider,
                onRequestDelete = { deleteTargetId = it }
            )
        }
        item { Spacer(modifier = Modifier.height(80.dp)) }
    }

    val deleteTarget = settings.availableProviders().firstOrNull { it.id == deleteTargetId }
    if (deleteTarget != null) {
        DeleteConfirmDialog(
            title = "删除提供方",
            message = "确认删除 ${deleteTarget.name}？",
            onDismiss = { deleteTargetId = null },
            onConfirm = {
                onDeleteProvider(deleteTarget.id)
                deleteTargetId = null
            }
        )
    }
}

@Composable
fun ProviderDetailScreen(
    provider: ModelProviderConfig,
    connectionTestState: ConnectionTestState,
    detectionState: ModelDetectionState,
    onUpdateProvider: (ModelProviderConfig) -> Unit,
    onViewModels: () -> Unit,
    onTestConnection: (ModelProviderConfig) -> Unit,
    onDetectModels: (ModelProviderConfig) -> Unit,
    onClearConnectionTest: () -> Unit
) {
    DisposableEffect(provider.id) {
        onDispose {
            onClearConnectionTest()
        }
    }

    GenericProviderDetailScreen(
        provider = provider,
        connectionTestState = connectionTestState,
        detectionState = detectionState,
        onUpdateProvider = onUpdateProvider,
        onViewModels = onViewModels,
        onTestConnection = onTestConnection,
        onDetectModels = onDetectModels
    )
}

@Composable
private fun ProviderListItem(
    provider: ModelProviderConfig,
    onOpenProvider: (String) -> Unit,
    onRequestDelete: (String) -> Unit
) {
    Surface(
        modifier = Modifier.combinedClickable(
            onClick = { onOpenProvider(provider.id) },
            onLongClick = {
                if (!isProtectedKirariProvider(provider.id)) {
                    onRequestDelete(provider.id)
                }
            }
        ),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            androidx.compose.foundation.layout.Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    provider.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    provider.kind.displayName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            androidx.compose.material3.Icon(
                Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.outline
            )
        }
    }
}

/** 粘贴导入后等待模型检测结果的提供方。 */
private data class PendingProviderImport(
    val providerId: String,
    val name: String,
    val updatedExisting: Boolean
)
