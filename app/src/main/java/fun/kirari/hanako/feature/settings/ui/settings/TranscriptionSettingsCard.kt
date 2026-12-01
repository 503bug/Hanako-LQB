package `fun`.kirari.hanako.feature.settings.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import `fun`.kirari.hanako.core.data.TranscriptionSettings

/**
 * 语音转写设置：只留一个开关。
 *
 * 服务器地址、接口路径、API Key、语种都不在这里配，全部取「模型设置」里
 * 选中的语音转写模型所属提供方。开关打开时若还没选过转写模型，会直接
 * 弹出模型选择器让用户选；已选过则只开开关，模型用下面的按钮随时换。
 */
@Composable
internal fun TranscriptionSettingsCard(
    settings: TranscriptionSettings,
    onChange: (TranscriptionSettings) -> Unit,
    transcriptionProviderName: String?,
    transcriptionModel: String,
    onPickTranscriptionModel: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SwitchSettingRow(
            title = "启用语音转写",
            subtitle = "「语音+画面」模式用它把录音转成文字，再结合截图作答。",
            checked = settings.enabled,
            onCheckedChange = { enabled ->
                onChange(settings.copy(enabled = enabled))
                if (enabled && transcriptionProviderName == null) {
                    onPickTranscriptionModel()
                }
            }
        )

        if (!settings.enabled) return@Column

        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (transcriptionProviderName != null) {
                        "转写模型：" + transcriptionProviderName +
                            transcriptionModel.takeIf { it.isNotBlank() }?.let { " / $it" }.orEmpty()
                    } else {
                        "转写模型：未选择"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (transcriptionProviderName != null) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onPickTranscriptionModel) {
                    Text("选取语音转写模型")
                }
            }
        }

        Text(
            text = "地址、接口路径与 Key 都取该模型所属提供方的设置，不用另外填。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
