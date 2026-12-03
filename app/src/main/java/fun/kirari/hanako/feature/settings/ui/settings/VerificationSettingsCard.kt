package `fun`.kirari.hanako.feature.settings.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.runtime.Composable

/**
 * 模型交叉验证卡片（设置菜单 → 本地题库页）。
 *
 * 开关绑定 AppSettings.verificationEnabled，经 SettingsRepository 持久化，
 * 作答链路每次通过 verificationEnabledProvider 实时读取，改完立即生效，
 * 不用重启。默认开启。
 */
@Composable
internal fun VerificationSettingsCard(
    enabled: Boolean,
    onToggleEnabled: (Boolean) -> Unit
) {
    MoreSettingCard(
        icon = Icons.Default.FactCheck,
        title = "模型交叉验证",
        subtitle = if (enabled) {
            "已开启：本地题库、文档知识库、AI 三路独立作答再投票。"
        } else {
            "已关闭：只走单路作答，不做交叉验证。"
        }
    ) {
        SwitchSettingRow(
            title = "启用模型交叉验证",
            subtitle = "开启后三路答案投票，取共识或可信度最高的答案；" +
                "关闭后只走单路作答（题库命中直接返回、否则单次模型作答），" +
                "省一次模型调用。",
            checked = enabled,
            onCheckedChange = onToggleEnabled
        )
    }
}
