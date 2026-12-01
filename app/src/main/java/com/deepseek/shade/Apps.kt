package com.deepseek.shade

import android.content.Context
import android.content.Intent

data class AppEntry(
    val pkg: String,
    val label: String,
    val installed: Boolean,
)

object Apps {

    /** 所有可启动的应用（主入口 + 桌面图标），按名称排序。 */
    fun launchable(context: Context): List<AppEntry> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val resolves = pm.queryIntentActivities(intent, 0)
        val list = ArrayList<AppEntry>(resolves.size)
        for (ri in resolves) {
            val pkg = ri.activityInfo?.packageName ?: continue
            list.add(AppEntry(pkg, ri.loadLabel(pm).toString(), true))
        }
        return list.distinctBy { it.pkg }.sortedBy { it.label.lowercase() }
    }

    fun labelOf(context: Context, pkg: String): String {
        val pm = context.packageManager
        return try {
            val info = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(info).toString()
        } catch (t: Throwable) {
            fallbackLabel(pkg)
        }
    }

    /** 未安装时不显示包名，用内置的友好名称兜底。 */
    private fun fallbackLabel(pkg: String): String = when (pkg) {
        Config.DEFAULT_PKG -> "抖音"
        Config.SECOND_PKG -> "红果免费短剧"
        else -> pkg
    }

    fun isInstalled(context: Context, pkg: String): Boolean =
        try {
            context.packageManager.getApplicationInfo(pkg, 0)
            true
        } catch (t: Throwable) {
            false
        }
}
