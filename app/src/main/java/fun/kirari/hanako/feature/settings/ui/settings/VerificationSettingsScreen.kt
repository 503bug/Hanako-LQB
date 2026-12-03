package `fun`.kirari.hanako.feature.settings.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import `fun`.kirari.hanako.core.data.AppSettings
import `fun`.kirari.hanako.core.data.ModelSelection

/**
 * 交叉验证独立设置页（设置菜单 → 交叉验证，位于模型设置与本地题库之间）。
 *
 * 原来放在本地题库页的两张卡原样搬到这里：模型交叉验证开关、AI 交叉核验模型。
 * 开关与模型配置都经 SettingsRepository 持久化，作答链路每次实时读取，
 * 改完立即生效，不用重启。
 */
@Composable
fun VerificationSettingsScreen(
    verificationEnabled: Boolean,
    onToggleVerificationEnabled: (Boolean) -> Unit,
    settings: AppSettings,
    onUpdateVerificationAiModels: (List<ModelSelection>) -> Unit,
    onToggleFavoriteModel: (String, String) -> Unit,
    onAddFavoriteModel: (String, String) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            VerificationSettingsCard(
                enabled = verificationEnabled,
                onToggleEnabled = onToggleVerificationEnabled
            )
        }
        item {
            VerificationAiModelsCard(
                settings = settings,
                models = settings.verificationAiModels,
                onUpdateModels = onUpdateVerificationAiModels,
                onToggleFavoriteModel = onToggleFavoriteModel,
                onAddFavoriteModel = onAddFavoriteModel
            )
        }
        item { Spacer(modifier = Modifier.height(80.dp)) }
    }
}
