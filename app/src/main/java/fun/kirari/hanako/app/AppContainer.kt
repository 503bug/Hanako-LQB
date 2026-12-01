package `fun`.kirari.hanako.app

import android.content.Context
import `fun`.kirari.hanako.core.data.SettingsRepository
import `fun`.kirari.hanako.core.data.SettingsStore
import `fun`.kirari.hanako.core.data.document.DocumentRepository
import `fun`.kirari.hanako.core.data.questionbank.QuestionBankRepository
import `fun`.kirari.hanako.platform.capture.ocr.LocalOcrManager
import `fun`.kirari.hanako.core.network.NetworkClientProvider
import `fun`.kirari.hanako.core.network.ProviderModelsApi
import `fun`.kirari.hanako.core.network.UnifiedLLMClient
import `fun`.kirari.hanako.core.network.account.WebAccountChannelClient
import `fun`.kirari.hanako.core.network.update.AppUpdateApi
import `fun`.kirari.hanako.solve.runtime.WorkflowContainer

internal class AppContainer(appContext: Context) {
    val networkClientProvider = NetworkClientProvider()
    val settingsStore = SettingsStore(appContext)
    val providerModelsApi = ProviderModelsApi(
        clientProvider = networkClientProvider
    )
    val unifiedLLMClient = UnifiedLLMClient(
        clientProvider = networkClientProvider
    )
    val localOcrManager = LocalOcrManager(appContext)
    val settingsRepository = SettingsRepository(settingsStore)
    val appUpdateApi = AppUpdateApi(networkClientProvider)
    val questionBankRepository = QuestionBankRepository(appContext)
    /** 文档知识库：用户上传的手册、规范等文档，切段后存本地，答题时按关键词召回。 */
    val documentRepository = DocumentRepository(appContext)
    /** 账号通道客户端：本进程后台 WebView 会话，不启动外部 Activity。 */
    val accountChannelClient = WebAccountChannelClient(appContext)
    val workflow = WorkflowContainer(
        appContext = appContext,
        settingsRepository = settingsRepository,
        unifiedLLMClient = unifiedLLMClient,
        localOcrManager = localOcrManager,
        questionBankRepository = questionBankRepository,
        documentRepository = documentRepository,
        accountChannelClient = accountChannelClient
    )
}
