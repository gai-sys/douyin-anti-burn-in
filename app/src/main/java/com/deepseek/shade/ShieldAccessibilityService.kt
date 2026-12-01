package com.deepseek.shade

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import kotlin.math.abs

/**
 * 遮挡服务：
 *  - 仅监听 TYPE_WINDOW_STATE_CHANGED，事件驱动维护当前前台包名，完全不做轮询；
 *  - 前台属于列表 a 时按其参数生成最多 3 个黑色悬浮窗（可触摸、不聚焦）；
 *  - 点击：隐藏 N 秒后恢复；长按：进入设置页并定位到当前应用参数；
 *  - 灭屏移除全部遮挡，亮屏恢复。
 */
class ShieldAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "Shade"

        @Volatile
        var currentPackage: String? = null
            private set

        @Volatile
        var connected: Boolean = false
            private set

        @Volatile
        private var instance: ShieldAccessibilityService? = null

        /** 由界面生命周期触发的一次性刷新（合并多次调用）。 */
        fun requestRefresh(delayMs: Long = 200L) {
            val s = instance ?: return
            s.handler.removeCallbacks(s.deferredRefresh)
            s.handler.postDelayed(s.deferredRefresh, delayMs)
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val overlays = ArrayList<View>()
    private var windowManager: WindowManager? = null
    private var keyguardManager: KeyguardManager? = null
    private var builtPackage: String? = null
    private var hiddenUntil = 0L
    private var restoreScheduled = false
    private var screenOn = true
    private var receiverRegistered = false
    private var prefsListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    private val deferredRefresh = Runnable { reevaluate() }

    private val restoreRunnable = Runnable {
        restoreScheduled = false
        hiddenUntil = 0L
        reevaluate()
        // 兜底：若恢复瞬间应用正在切换界面导致没起来，600ms 后再核对一次（一次性）
        handler.removeCallbacks(verifyRunnable)
        handler.postDelayed(verifyRunnable, 600L)
    }

    /** 只做一次核对：遮挡仍为空且已过隐藏期才重试，避免任何循环。 */
    private val verifyRunnable = Runnable {
        val stillHidden = SystemClock.elapsedRealtime() < hiddenUntil
        if (overlays.isEmpty() && !stillHidden) {
            Log.d(TAG, "verify: overlays still empty, retry")
            reevaluate()
        }
    }

    private fun scheduleRestore(delayMs: Long) {
        handler.removeCallbacks(restoreRunnable)
        restoreScheduled = true
        handler.postDelayed(restoreRunnable, delayMs.coerceAtLeast(0L))
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            try {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        screenOn = false
                        removeAll()
                    }
                    Intent.ACTION_SCREEN_ON -> {
                        screenOn = true
                        maybeShow()
                    }
                    Intent.ACTION_USER_PRESENT -> {
                        // 解锁完成（滑动 / 密码 / 指纹都会发这个广播，指纹解锁时尤其关键）：
                        // 锁屏窗口可能还没来得及触发窗口事件，这里做两次一次性重算。
                        screenOn = true
                        recheck(250L, 1200L)
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "screen receiver error", t)
            }
        }
    }

    /** 一次性延迟重算（非轮询）：用于解锁、亮屏等时序不确定的场景。 */
    private fun recheck(vararg delays: Long) {
        handler.removeCallbacks(deferredRefresh)
        for (delay in delays) {
            handler.postDelayed(deferredRefresh, delay)
        }
    }

    /** 重新解析当前前台并刷新遮挡（供解锁、界面切换后的延迟刷新使用）。 */
    private fun reevaluate() {
        try {
            val fg = resolveForeground()
            if (fg != null) {
                val pkg = fg.pkg
                if (pkg != null && pkg != packageName && pkg != currentPackage) {
                    currentPackage = pkg
                    Log.d(TAG, "foreground=$pkg (recheck)")
                }
            }
            maybeShow()
        } catch (t: Throwable) {
            Log.w(TAG, "reevaluate error", t)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        try {
            instance = this
            connected = true
            windowManager = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            val power = getSystemService(Context.POWER_SERVICE) as? PowerManager
            screenOn = power?.isInteractive ?: true
            registerScreenReceiver()

            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key == null || key.startsWith("p_") || key == "apps" || key == "hide_seconds") {
                    maybeShow()
                }
            }
            Config.prefs(this).registerOnSharedPreferenceChangeListener(listener)
            prefsListener = listener
        } catch (t: Throwable) {
            Log.w(TAG, "onServiceConnected error", t)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 任何异常都不能让服务进程崩溃：崩溃会让系统禁用无障碍服务
        try {
            handleEvent(event)
        } catch (t: Throwable) {
            Log.w(TAG, "handleEvent error", t)
        }
    }

    private fun handleEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        val type = e.eventType
        // 窗口层级变化也要处理：弹窗/局部窗口关闭时只有 WINDOWS_CHANGED，
        // 底层应用不会再发 WINDOW_STATE_CHANGED，这是"遮挡不恢复"的根因。
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) {
            return
        }

        // 用无障碍窗口列表解析"真正全屏的应用窗口"，而不是直接用事件包名：
        // 通知横幅、输入法、悬浮球等局部/系统窗口不应被当成前台切换。
        val fg = resolveForeground()
        val eventPkg = e.packageName?.toString()
        if (fg == null) {
            // 拿不到窗口列表时退回事件包名（兼容个别 ROM）
            if (!eventPkg.isNullOrEmpty() && eventPkg != packageName) {
                currentPackage = eventPkg
            }
        } else {
            val pkg = fg.pkg
            if (pkg != null) {
                // 本应用界面（设置/启动页）不作为前台判定依据，其显隐由 UiState 控制
                if (pkg != packageName && pkg != currentPackage) {
                    currentPackage = pkg
                    Log.d(TAG, "foreground=$pkg")
                }
            } else if (!fg.blocked) {
                // 无法判定（应用内非常规窗口 / 界面更新中）：保留已有前台记录，
                // 交给 maybeShow() 按记录重建，避免"界面更新后遮挡不再出现"。
                if (eventPkg != null && eventPkg == currentPackage) {
                    Log.d(TAG, "same-app window update: $eventPkg")
                }
            }
        }
        maybeShow()
    }

    /** 前台解析结果：pkg 为应用包名；blocked 表示全屏系统窗口压在最上面。 */
    private class Foreground(val pkg: String?, val blocked: Boolean)

    /**
     * 解析"真正在前台的应用"：
     *  - 取层级最高、接近全屏的 TYPE_APPLICATION 窗口的包名；
     *  - 若存在覆盖全屏且已获得焦点的系统窗口（通知栏下拉、锁屏、全屏系统对话框）→ 标记 blocked。
     * 局部窗口（通知横幅、输入法、悬浮窗）既不覆盖全屏也不会成为判定依据，因此不会打断遮挡。
     */
    private fun resolveForeground(): Foreground? {
        val list = try {
            windows
        } catch (t: Throwable) {
            null
        } ?: return null
        if (list.isEmpty()) return null

        val dm = resources.displayMetrics
        val screenArea = dm.widthPixels.toLong() * dm.heightPixels.toLong()
        val rect = Rect()
        var bestPkg: String? = null
        var bestLayer = Int.MIN_VALUE
        var blocked = false

        for (w in list) {
            if (w.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                val root = try {
                    w.root
                } catch (t: Throwable) {
                    null
                } ?: continue
                val pkg = try {
                    root.packageName?.toString()
                } catch (t: Throwable) {
                    null
                }
                try {
                    root.recycle()
                } catch (t: Throwable) {
                    // ignore
                }
                if (pkg.isNullOrEmpty()) continue
                w.getBoundsInScreen(rect)
                if (!coversMostOfScreen(rect, screenArea)) continue
                if (w.layer > bestLayer) {
                    bestLayer = w.layer
                    bestPkg = pkg
                }
            } else {
                if (!w.isFocused && !w.isActive) continue
                w.getBoundsInScreen(rect)
                if (coversMostOfScreen(rect, screenArea)) {
                    // 全屏系统窗口（锁屏 / 通知栏展开 / 系统对话框）
                    blocked = true
                }
            }
        }
        return Foreground(bestPkg, blocked)
    }

    private fun coversMostOfScreen(rect: Rect, screenArea: Long): Boolean {
        val area = rect.width().toLong() * rect.height().toLong()
        return screenArea > 0 && area * 100 >= screenArea * 85
    }

    /**
     * 当前是否横屏。直接读显示器尺寸（而不是依赖本进程的 Configuration，
     * 后台服务在部分 ROM 上配置更新会滞后），保证视频自动横屏时第一时间取消遮挡。
     */
    private fun isLandscape(): Boolean {
        val wm = windowManager ?: return false
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = wm.currentWindowMetrics.bounds
                bounds.width() > bounds.height()
            } else {
                val dm = DisplayMetrics()
                @Suppress("DEPRECATION")
                wm.defaultDisplay.getRealMetrics(dm)
                dm.widthPixels > dm.heightPixels
            }
        } catch (t: Throwable) {
            resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        }
    }


    override fun onInterrupt() {
        // 无需处理
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        try {
            // 横竖屏切换（视频全屏自动横屏等）：先全部移除，再按新方向重新判定
            Log.d(TAG, "config changed: orientation=${newConfig.orientation}")
            removeAll()
            maybeShow()
        } catch (t: Throwable) {
            Log.w(TAG, "onConfigurationChanged error", t)
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        cleanup()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    private fun cleanup() {
        connected = false
        instance = null
        handler.removeCallbacksAndMessages(null)
        removeAll()
        unregisterScreenReceiver()
        prefsListener?.let {
            try {
                Config.prefs(this).unregisterOnSharedPreferenceChangeListener(it)
            } catch (t: Throwable) {
                // ignore
            }
        }
        prefsListener = null
    }

    private fun registerScreenReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(screenReceiver, filter)
            }
            receiverRegistered = true
        } catch (t: Throwable) {
            receiverRegistered = false
        }
    }

    private fun unregisterScreenReceiver() {
        if (!receiverRegistered) return
        try {
            unregisterReceiver(screenReceiver)
        } catch (t: Throwable) {
            // ignore
        }
        receiverRegistered = false
    }

    /**
     * 唯一的显隐决策入口：事件、点击延迟、亮屏/解锁、配置变更都走这里。
     * 每次决策都重新解析窗口（不依赖可能"卡住"的静态标记），
     * 这样应用内部界面刷新、事件丢失后也能自愈。
     */
    private fun maybeShow() {
        try {
            maybeShowInner()
        } catch (t: Throwable) {
            Log.w(TAG, "maybeShow error", t)
        }
    }

    private fun maybeShowInner() {
        if (!connected) return
        val locked = try {
            keyguardManager?.isKeyguardLocked == true
        } catch (t: Throwable) {
            false
        }
        if (UiState.visible || !screenOn || locked) {
            Log.d(TAG, "maybeShow: hide (visible=${UiState.visible}, screenOn=$screenOn, locked=$locked)")
            removeAll()
            return
        }

        // 横屏（视频全屏自动旋转）时取消遮挡：参数是按竖屏 px 配置的，横屏下不适用
        if (isLandscape()) {
            Log.d(TAG, "maybeShow: hide (landscape)")
            removeAll()
            return
        }

        val now = SystemClock.elapsedRealtime()
        if (now < hiddenUntil) {
            // 隐藏期内到点恢复定时器必须存在，否则会被"卡"在隐藏状态
            if (!restoreScheduled) scheduleRestore(hiddenUntil - now)
            return
        }

        val fg = resolveForeground()
        if (fg != null && fg.blocked) {
            // 全屏系统窗口（锁屏 / 通知栏 / 系统对话框）压顶：收起遮挡，但保留应用记录
            removeAll()
            return
        }

        val resolvedPkg = fg?.pkg
        val pkg = resolvedPkg ?: currentPackage ?: return
        if (pkg == packageName) return
        if (resolvedPkg != null && resolvedPkg != currentPackage) {
            currentPackage = resolvedPkg
            Log.d(TAG, "foreground=$pkg (maybeShow)")
        }

        val inList = Config.apps(this).contains(pkg)
        if (!inList || !Permissions.overlay(this)) {
            Log.d(TAG, "maybeShow: hide (fg=$pkg inList=$inList overlay=${Permissions.overlay(this)})")
            removeAll()
            return
        }
        build(pkg)
    }

    private fun build(pkg: String) {
        if (builtPackage == pkg && overlays.isNotEmpty()) return
        removeAll()
        val params = Config.params(this, pkg)
        val screenWidth = screenSize().x
        Log.d(TAG, "build: $pkg sw=${params.sw} sg=${params.sg} xw=${params.xw} xg=${params.xg} rx=${params.rx} ry=${params.ry} rh=${params.rh} w=$screenWidth")

        if (params.sg > 0) {
            addOverlay(-1000, params.sw, screenWidth + 2000, params.sg)
        }
        if (params.xg > 0) {
            addOverlay(-1000, params.xw, screenWidth + 2000, params.xg)
        }
        if (params.rh > 0) {
            val width = screenWidth + 1000 - params.rx
            if (width > 0) addOverlay(params.rx, params.ry, width, params.rh)
        }
        builtPackage = pkg
        Log.d(TAG, "build done: overlays=${overlays.size}")
    }

    private fun addOverlay(x: Int, y: Int, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val wm = windowManager ?: return
        val view = View(this).apply {
            setBackgroundColor(Color.BLACK)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            isClickable = true
            isFocusable = false
            setOnTouchListener(OverlayTouch())
        }
        val lp = WindowManager.LayoutParams(
            width,
            height,
            // 无障碍服务专用窗口类型：不会被系统"强制隐藏非系统悬浮窗"策略隐藏
            // （TYPE_APPLICATION_OVERLAY 在部分系统界面/敏感页会被强制隐藏）
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.OPAQUE,
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            this.x = x
            this.y = y
            title = "shade_overlay"
        }
        try {
            wm.addView(view, lp)
            overlays.add(view)
        } catch (t: Throwable) {
            // 权限被撤销 / token 失效：直接忽略，等下一次事件重试
        }
    }

    private fun removeAll() {
        if (overlays.isNotEmpty()) Log.d(TAG, "removeAll: n=${overlays.size}")
        val wm = windowManager
        for (v in overlays) {
            try {
                wm?.removeViewImmediate(v)
            } catch (t: Throwable) {
                // ignore
            }
        }
        overlays.clear()
        builtPackage = null
    }

    private fun screenSize(): Point {
        val dm = resources.displayMetrics
        return Point(dm.widthPixels, dm.heightPixels)
    }

    private fun onOverlayClick() {
        val seconds = Config.hideSeconds(this)
        removeAll()
        hiddenUntil = SystemClock.elapsedRealtime() + seconds * 1000L
        Log.d(TAG, "click: hide ${seconds}s")
        scheduleRestore(seconds * 1000L)
    }

    private fun openSettingsForCurrentApp() {
        removeAll()
        val target = currentPackage
        val intent = Intent(this, SettingsActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (target != null) putExtra(SettingsActivity.EXTRA_TARGET_PKG, target)
        }
        try {
            startActivity(intent)
        } catch (t: Throwable) {
            // ignore
        }
    }

    /** 区分点击与长按；长按不触发点击。 */
    private inner class OverlayTouch : View.OnTouchListener {
        private var longPressed = false
        private var downX = 0f
        private var downY = 0f
        private val slop: Int
            get() = ViewConfiguration.get(this@ShieldAccessibilityService).scaledTouchSlop
        private val longPressRunnable = Runnable {
            longPressed = true
            openSettingsForCurrentApp()
        }

        override fun onTouch(v: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    longPressed = false
                    downX = event.rawX
                    downY = event.rawY
                    v.isPressed = true
                    handler.postDelayed(
                        longPressRunnable,
                        ViewConfiguration.getLongPressTimeout().toLong(),
                    )
                }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(event.rawX - downX) > slop || abs(event.rawY - downY) > slop) {
                        handler.removeCallbacks(longPressRunnable)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(longPressRunnable)
                    v.isPressed = false
                    if (!longPressed) onOverlayClick()
                }
                MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPressRunnable)
                    v.isPressed = false
                }
            }
            return true
        }
    }
}
