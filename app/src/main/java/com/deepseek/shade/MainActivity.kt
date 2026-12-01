package com.deepseek.shade

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast

/**
 * 启动 Activity：不显示任何主界面。
 * 点开即判断权限/配置后直接启动目标应用，或在底部抽屉中让用户选择。
 */
class MainActivity : Activity() {

    private var sheet: BottomSheet? = null
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Config.migrate(this)
        try {
            route()
        } catch (t: Throwable) {
            toast("启动流程出错：" + (t.message ?: t.javaClass.simpleName))
            openSettings()
        }
    }

    override fun onResume() {
        super.onResume()
        UiState.onResume(OWNER)
    }

    override fun onPause() {
        UiState.onPause(OWNER)
        super.onPause()
    }

    override fun onDestroy() {
        sheet?.dismiss()
        sheet = null
        handler.removeCallbacksAndMessages(null)
        UiState.onPause(OWNER)
        super.onDestroy()
    }

    private companion object {
        const val OWNER = "MainActivity"
    }

    private fun route() {
        val apps = Config.apps(this)
        val ready = apps.isNotEmpty() &&
            Permissions.overlay(this) &&
            Permissions.accessibility(this)
        if (!ready) {
            openSettings()
            return
        }

        // 列表内的应用一个都没安装时，直接进设置页，避免无意义的启动尝试
        if (apps.none { Apps.isInstalled(this, it) }) {
            openSettings()
            return
        }

        // 无障碍"已授权"但服务进程没在跑（被系统清理/冻结）：先给一点时间自动重连，
        // 仍连不上就进设置页引导重新开启，否则用户会以为遮挡彻底失效。
        if (!ShieldAccessibilityService.connected) {
            waitForService(0, apps)
            return
        }
        continueRoute(apps)
    }

    private fun waitForService(attempt: Int, apps: List<String>) {
        if (isFinishing || (android.os.Build.VERSION.SDK_INT >= 17 && isDestroyed)) return
        if (ShieldAccessibilityService.connected) {
            continueRoute(apps)
            return
        }
        if (attempt >= 3) {
            openSettings(serviceDead = true)
            return
        }
        handler.postDelayed({ waitForService(attempt + 1, apps) }, 350L)
    }

    private fun continueRoute(apps: List<String>) {
        // 取消"后台运行数量"判断：始终弹出底部抽屉，列出列表 a 的全部应用
        showPicker(apps)
    }

    private fun launchApp(pkg: String) {
        val intent = packageManager.getLaunchIntentForPackage(pkg)
        if (intent == null) {
            toast("无法启动：" + Apps.labelOf(this, pkg))
            openSettings()
            return
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        try {
            startActivity(intent)
        } catch (t: Throwable) {
            toast("启动失败：" + (t.message ?: t.javaClass.simpleName))
            openSettings()
            return
        }
        finish()
    }

    private fun showPicker(apps: List<String>) {
        val entries = apps.map { AppEntry(it, Apps.labelOf(this, it), Apps.isInstalled(this, it)) }
        val dialog = BottomSheet(this)
        dialog.bind("选择要启动的应用", entries) { pkg -> launchApp(pkg) }
        dialog.setOnDismissListener {
            if (!isFinishing) finish()
        }
        sheet = dialog
        dialog.show()
    }

    private fun openSettings(serviceDead: Boolean = false) {
        try {
            val intent = Intent(this, SettingsActivity::class.java)
            if (serviceDead) intent.putExtra(SettingsActivity.EXTRA_SERVICE_DEAD, true)
            startActivity(intent)
        } catch (t: Throwable) {
            toast("无法打开设置：" + (t.message ?: t.javaClass.simpleName))
        }
        finish()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}
