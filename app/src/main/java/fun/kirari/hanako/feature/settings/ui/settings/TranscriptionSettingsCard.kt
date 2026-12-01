package `fun`.kirari.hanako.feature.settings.ui.settings

import androidx.compose.runtime.Composable
import `fun`.kirari.hanako.core.data.TranscriptionSettings

/**
 * 语音转写设置：只留一个开关。
 *
 * 开启后自动用「模型设置」里语音转写模型所属提供方的地址、Key 与模型名；
 * 不在这里重复选模型、填地址。模型为空时不发 model 字段，由服务端用默认模型。
 */
@Composable
internal fun TranscriptionSettingsCard(
    settings: TranscriptionSettings,
    onChange: (TranscriptionSettings) -> Unit
) {
    SwitchSettingRow(
        title = "启用语音转写",
        subtitle = "「语音+画面」模式用它把录音转成文字，再结合截图作答。模型用「模型设置」里的语音转写模型。",
        checked = settings.enabled,
        onCheckedChange = { enabled -> onChange(settings.copy(enabled = enabled)) }
    )
}
