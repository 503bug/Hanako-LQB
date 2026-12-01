package `fun`.kirari.hanako.core.data.account

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager

/**
 * 账号通道检测器：自动检测用户装了哪些 AI App、对应 App 是否在后台运行。
 *
 * 只读包名与进程名，不读其他 App 的任何账号数据；对方 App 的登录态无法直接读取，
 * 以网页会话（Cookie + 对话页登录态检查）为准。
 */
object AccountChannelDetector {

    /** 是否安装了该厂商 App。 */
    @Suppress("DEPRECATION")
    fun isVendorAppInstalled(context: Context, vendor: AccountVendor): Boolean {
        return runCatching {
            context.packageManager.getPackageInfo(vendor.packageName, 0)
            true
        }.getOrDefault(false)
    }

    /** 对应 App 的进程是否在运行（即用户把它留在后台）。进程信息受系统限制，仅作参考。 */
    fun isVendorAppRunning(context: Context, vendor: AccountVendor): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return false
        return am.runningAppProcesses.orEmpty().any { it.processName == vendor.packageName }
    }

    /** 已安装的厂商列表。 */
    fun detectInstalledVendors(context: Context): List<AccountVendor> =
        AccountVendor.entries.filter { isVendorAppInstalled(context, it) }

    /** 全部厂商的检测状态，并关联已添加的通道。 */
    fun detectVendorStates(
        context: Context,
        channels: List<AccountChannel>
    ): List<DetectedVendor> = AccountVendor.entries.map { vendor ->
        DetectedVendor(
            vendor = vendor,
            installed = isVendorAppInstalled(context, vendor),
            runningInBackground = isVendorAppRunning(context, vendor),
            channel = channels.firstOrNull { it.vendor == vendor }
        )
    }
}
