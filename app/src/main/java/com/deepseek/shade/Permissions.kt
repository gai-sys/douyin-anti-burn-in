package com.deepseek.shade

import android.content.ComponentName
import android.content.Context
import android.provider.Settings

object Permissions {

    /** 悬浮窗（SYSTEM_ALERT_WINDOW） */
    fun overlay(context: Context): Boolean =
        try {
            Settings.canDrawOverlays(context)
        } catch (t: Throwable) {
            false
        }

    /** 无障碍服务是否已在系统设置中启用 */
    fun accessibility(context: Context): Boolean {
        val cr = context.contentResolver
        val enabled = try {
            Settings.Secure.getInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1
        } catch (t: Throwable) {
            false
        }
        if (!enabled) return false
        val raw = try {
            Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        } catch (t: Throwable) {
            null
        } ?: return false
        val cn = ComponentName(context, ShieldAccessibilityService::class.java)
        val full = cn.flattenToString()
        val short = cn.flattenToShortString()
        return raw.split(':').any { it.equals(full, true) || it.equals(short, true) }
    }

    /** 无障碍服务进程当前是否已连接（已授权但被系统清理时为 false）。 */
    fun serviceRunning(): Boolean = ShieldAccessibilityService.connected

    /** 是否已加入电池优化白名单（忽略优化）。 */
    fun ignoringBatteryOptimizations(context: Context): Boolean =
        try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
            pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false
        } catch (t: Throwable) {
            false
        }
}
