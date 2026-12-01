package com.deepseek.shade

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast

/**
 * 设置页：
 *  第一行：列表 a 下拉 + “+”（已安装应用多选，最多 4 个）
 *  第二行：全局隐藏秒数 N
 *  后续行：按选中应用显示 7 项 px 参数（上X/上H/下X/下H/右X/右Y/右H）
 */
class SettingsActivity : Activity() {

    companion object {
        const val EXTRA_TARGET_PKG = "target_pkg"

        /** 由启动页带入：无障碍已授权但服务没在运行，需要引导重新开启。 */
        const val EXTRA_SERVICE_DEAD = "service_dead"

        private const val OWNER = "SettingsActivity"
    }

    private lateinit var scroll: ScrollView
    private lateinit var appsSpinner: Spinner
    private lateinit var emptyHint: TextView
    private lateinit var hideSecondsInput: EditText
    private lateinit var paramsCard: LinearLayout
    private lateinit var paramsTitle: TextView
    private lateinit var permissionCard: LinearLayout
    private lateinit var keepAliveCard: LinearLayout
    private lateinit var bannerCard: LinearLayout
    private lateinit var bannerSub: TextView

    private val paramFields = ArrayList<EditText>()
    private var currentPkg: String? = null
    private var loading = false
    private val saveHandler = Handler(Looper.getMainLooper())
    private var saveRunnable: Runnable? = null

    private val fieldWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) {
            if (!loading) scheduleSave()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Config.migrate(this)

        scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(getColor(R.color.bg))
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(20), dp(18), dp(40))
        }
        scroll.addView(
            col,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        setContentView(scroll)

        col.addView(Ui.text(this, "遮挡助手", 24f, getColor(R.color.text)))
        col.addView(
            Ui.text(this, "仅在列表内应用处于前台时显示黑色遮挡；修改自动保存。", 13f, getColor(R.color.text_weak))
                .apply { setPadding(0, dp(6), 0, dp(14)) },
        )

        // ---- 服务异常提示（无障碍被系统关闭/进程被清理时显示） ----
        bannerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_banner)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(12) }
            visibility = View.GONE
        }
        bannerCard.addView(
            Ui.text(this, "遮挡服务未在运行", 15f, getColor(R.color.bad)).apply {
                setTypeface(typeface, Typeface.BOLD)
            },
        )
        bannerSub = Ui.text(this, "", 12f, getColor(R.color.text)).apply {
            setPadding(0, dp(4), 0, dp(8))
        }
        bannerCard.addView(bannerSub)
        bannerCard.addView(
            Button(this).apply {
                text = "重新开启无障碍服务"
                textSize = 14f
                setOnClickListener { openAccessibilityDetails() }
            },
        )
        col.addView(bannerCard)

        // ---- 应用列表 + 全局秒数 ----
        val mainCard = card()
        mainCard.addView(sectionTitle("应用列表 a（前台时遮挡）"))

        val appRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        appsSpinner = Spinner(this)
        appRow.addView(appsSpinner, LinearLayout.LayoutParams(0, dp(48), 1f))
        val addButton = Button(this).apply {
            text = "+"
            textSize = 20f
            setPadding(0, 0, 0, 0)
            setOnClickListener { openAppPicker() }
        }
        appRow.addView(addButton, LinearLayout.LayoutParams(dp(56), dp(44)))
        mainCard.addView(appRow)

        emptyHint = Ui.text(this, "尚未选择应用，点右侧 + 添加（最多 4 个）", 12f, getColor(R.color.bad)).apply {
            setPadding(0, dp(4), 0, dp(2))
            visibility = View.GONE
        }
        mainCard.addView(emptyHint)

        mainCard.addView(sectionTitle("全局隐藏秒数 N"))
        val hideRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        hideSecondsInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine()
            textSize = 15f
            isSaveEnabled = false
            setText(Config.hideSeconds(this@SettingsActivity).toString())
            addTextChangedListener(fieldWatcher)
        }
        hideRow.addView(Ui.text(this, "点击遮挡后隐藏", 14f, getColor(R.color.text)))
        hideRow.addView(
            hideSecondsInput,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        hideRow.addView(Ui.text(this, "秒", 13f, getColor(R.color.text_weak)))
        mainCard.addView(hideRow)
        col.addView(mainCard)

        // ---- 7 项遮挡参数 ----
        paramsCard = card()
        paramsTitle = Ui.text(this, "遮挡参数", 15f, getColor(R.color.text)).apply {
            setTypeface(typeface, Typeface.BOLD)
        }
        paramsCard.addView(paramsTitle)
        paramsCard.addView(
            Ui.text(
                this,
                "单位 px，填 0 表示不生成该遮挡。上遮挡按「位置 / 高度」定位；下遮挡按「位置 / 高度」定位；右遮挡按「位置一 / 位置二 / 高度」定位。",
                12f,
                getColor(R.color.text_weak),
            ).apply { setPadding(0, dp(4), 0, dp(6)) },
        )
        paramFields.clear()
        paramFields.add(paramRow("上遮挡位置"))
        paramFields.add(paramRow("上遮挡高度"))
        paramFields.add(paramRow("下遮挡位置"))
        paramFields.add(paramRow("下遮挡高度"))
        paramFields.add(paramRow("右遮挡位置一"))
        paramFields.add(paramRow("右遮挡位置二"))
        paramFields.add(paramRow("右遮挡高度"))
        col.addView(paramsCard)

        // ---- 权限引导 ----
        permissionCard = card()
        col.addView(permissionCard)

        // ---- 保活设置 ----
        keepAliveCard = card()
        col.addView(keepAliveCard)

        val saveButton = Button(this).apply {
            text = "保存设置"
            textSize = 15f
            setOnClickListener {
                saveCurrent()
                toast("已保存")
            }
        }
        col.addView(
            saveButton,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply {
                topMargin = dp(4)
            },
        )
        col.addView(
            Ui.text(this, "提示：从任意遮挡窗长按可直接进入本页，并自动定位到当前应用。", 12f, getColor(R.color.text_weak))
                .apply { setPadding(dp(2), dp(10), 0, 0) },
        )

        appsSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val pkg = Config.apps(this@SettingsActivity).getOrNull(position) ?: return
                bindApp(pkg)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        reloadApps(intent.getStringExtra(EXTRA_TARGET_PKG))
        if (intent.hasExtra(EXTRA_TARGET_PKG)) {
            scroll.post {
                val y = (paramsCard.top - dp(10)).coerceAtLeast(0)
                scroll.smoothScrollTo(0, y)
            }
        }
    }

    // ---------------------------------------------------------------- 生命周期

    override fun onResume() {
        super.onResume()
        UiState.onResume(OWNER)
        refreshPermissions()
    }

    override fun onPause() {
        saveCurrent()
        UiState.onPause(OWNER)
        super.onPause()
    }

    override fun onDestroy() {
        saveRunnable?.let { saveHandler.removeCallbacks(it) }
        saveHandler.removeCallbacksAndMessages(null)
        UiState.onPause(OWNER)
        super.onDestroy()
    }

    // ---------------------------------------------------------------- 配置读写

    private fun bindApp(pkg: String) {
        if (pkg == currentPkg) return
        saveCurrent()
        currentPkg = pkg
        paramsTitle.text = "遮挡参数 · " + Apps.labelOf(this, pkg)
        val p = Config.params(this, pkg)
        loading = true
        paramFields[0].setText(p.sw.toString())
        paramFields[1].setText(p.sg.toString())
        paramFields[2].setText(p.xw.toString())
        paramFields[3].setText(p.xg.toString())
        paramFields[4].setText(p.rx.toString())
        paramFields[5].setText(p.ry.toString())
        paramFields[6].setText(p.rh.toString())
        loading = false
    }

    private fun saveCurrent() {
        val pkg = currentPkg ?: return
        if (paramFields.size < 7) return
        val v = paramFields.map { numOr(it, 0) }
        Config.saveParams(
            this,
            pkg,
            Config.Params(v[0], v[1], v[2], v[3], v[4], v[5], v[6]),
        )
        Config.saveHideSeconds(this, numOr(hideSecondsInput, Config.DEFAULT_HIDE_SECONDS))
    }

    private fun scheduleSave() {
        saveRunnable?.let { saveHandler.removeCallbacks(it) }
        val r = Runnable { saveCurrent() }
        saveRunnable = r
        saveHandler.postDelayed(r, 400L)
    }

    private fun numOr(field: EditText, def: Int): Int {
        val raw = field.text?.toString()?.trim().orEmpty()
        if (raw.isEmpty()) return def
        return raw.toIntOrNull() ?: def
    }

    // ---------------------------------------------------------------- 下拉与参数

    private fun reloadApps(selectPkg: String?) {
        val list = Config.apps(this)
        val labels = list.map { pkg ->
            val label = Apps.labelOf(this, pkg)
            if (Apps.isInstalled(this, pkg)) label else "$label（未安装）"
        }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        appsSpinner.adapter = adapter

        if (list.isEmpty()) {
            currentPkg = null
            paramsTitle.text = "遮挡参数"
            emptyHint.visibility = View.VISIBLE
            appsSpinner.isEnabled = false
            setFieldsEnabled(false)
            setFieldsText("")
            return
        }

        emptyHint.visibility = View.GONE
        appsSpinner.isEnabled = true
        setFieldsEnabled(true)
        val wanted = selectPkg ?: currentPkg ?: list[0]
        val idx = list.indexOf(wanted).let { if (it < 0) 0 else it }
        appsSpinner.setSelection(idx, false)
        bindApp(list[idx])
    }

    private fun setFieldsEnabled(on: Boolean) {
        for (f in paramFields) f.isEnabled = on
    }

    private fun setFieldsText(text: String) {
        loading = true
        for (f in paramFields) f.setText(text)
        loading = false
    }

    // ---------------------------------------------------------------- 应用多选

    private fun openAppPicker() {
        val installed = Apps.launchable(this)
        val current = Config.apps(this)

        val ordered = LinkedHashMap<String, AppEntry>()
        for (entry in installed) ordered[entry.pkg] = entry
        for (pkg in current) {
            if (!ordered.containsKey(pkg)) {
                ordered[pkg] = AppEntry(pkg, Apps.labelOf(this, pkg), false)
            }
        }

        val boxes = ArrayList<CheckBox>()
        val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for ((pkg, entry) in ordered) {
            val cb = CheckBox(this).apply {
                tag = pkg
                text = if (entry.installed) entry.label else "${entry.label}（未安装）"
                textSize = 15f
                isChecked = current.contains(pkg)
                setTextColor(getColor(if (entry.installed) R.color.text else R.color.text_weak))
                setPadding(dp(14), dp(4), dp(14), dp(4))
            }
            boxes.add(cb)
            listBox.addView(
                cb,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }

        val counter = Ui.text(this, "", 13f, getColor(R.color.text_weak)).apply {
            setPadding(dp(16), dp(8), 0, dp(2))
        }

        fun refreshCounter() {
            val n = boxes.count { it.isChecked }
            counter.text = "已选 $n / ${Config.MAX_APPS}"
            for (b in boxes) b.isEnabled = b.isChecked || n < Config.MAX_APPS
        }
        for (b in boxes) {
            b.setOnCheckedChangeListener { _, _ -> refreshCounter() }
        }
        refreshCounter()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(counter)
            addView(
                ScrollView(this@SettingsActivity).apply { addView(listBox) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(360)),
            )
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle("选择应用（最多 ${Config.MAX_APPS} 个）")
            .setView(container)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val picked = boxes.filter { it.isChecked }.map { it.tag as String }
                if (picked.isEmpty()) {
                    toast("至少选择 1 个应用")
                    return@setOnClickListener
                }
                if (picked.size > Config.MAX_APPS) {
                    toast("最多选择 ${Config.MAX_APPS} 个应用")
                    return@setOnClickListener
                }
                Config.saveApps(this, picked)
                dialog.dismiss()
                reloadApps(picked.first())
            }
        }
        dialog.show()
    }

    // ---------------------------------------------------------------- 权限

    private fun refreshPermissions() {
        permissionCard.removeAllViews()
        permissionCard.addView(sectionTitle("权限引导"))

        val overlayOk = Permissions.overlay(this)
        val a11yOk = Permissions.accessibility(this)

        permissionCard.addView(
            permissionRow("悬浮窗权限", overlayOk) { openOverlaySettings() },
            Ui.matchWrap(),
        )
        permissionCard.addView(
            permissionRow("无障碍服务", a11yOk) { openAccessibilitySettings() },
            Ui.matchWrap(),
        )

        val running = Permissions.serviceRunning()
        permissionCard.addView(
            statusRow(
                "遮挡服务",
                when {
                    running -> "运行中"
                    a11yOk -> "未运行，点此重新开启 ›"
                    else -> "未运行 ›"
                },
                running,
            ) { if (a11yOk) openAccessibilityDetails() else openAccessibilitySettings() },
            Ui.matchWrap(),
        )

        val ready = overlayOk && a11yOk
        permissionCard.addView(
            Ui.text(
                this,
                if (ready) "两项权限已就绪，可正常使用。" else "两项权限缺一不可；点击整行可前往系统设置开启。",
                12f,
                getColor(if (ready) R.color.ok else R.color.text_weak),
            ).apply { setPadding(0, dp(8), 0, 0) },
        )
        if (!a11yOk) {
            permissionCard.addView(
                Ui.text(
                    this,
                    "无障碍授权路径：设置 → 无障碍 → 已下载的应用 → 遮挡助手 → 开启。",
                    12f,
                    getColor(R.color.text_weak),
                ).apply { setPadding(0, dp(4), 0, 0) },
            )
        }

        refreshServiceState()
        refreshKeepAlive()
    }

    /** 无障碍被系统关闭 / 进程被清理时，顶部显示恢复引导。 */
    private fun refreshServiceState() {
        val enabled = Permissions.accessibility(this)
        val running = Permissions.serviceRunning()
        val show = !running
        bannerCard.visibility = if (show) View.VISIBLE else View.GONE
        if (show) {
            bannerSub.text = if (enabled) {
                "系统清理了后台进程（常见于从最近任务划掉应用、长时间锁屏或省电模式）。点下方按钮重新开启无障碍服务，遮挡即可恢复。"
            } else {
                "无障碍服务当前是关闭状态（强行停止应用、系统清理或重启后可能发生），遮挡不会生效。点下方按钮重新开启。"
            }
        }
    }

    private fun refreshKeepAlive() {
        keepAliveCard.removeAllViews()
        keepAliveCard.addView(sectionTitle("保活设置（建议开启，减少被系统清理）"))
        val ignored = Permissions.ignoringBatteryOptimizations(this)
        keepAliveCard.addView(
            statusRow("电池优化白名单", if (ignored) "已忽略" else "去设置 ›", ignored) {
                openBatteryOptimization()
            },
            Ui.matchWrap(),
        )
        keepAliveCard.addView(
            statusRow("自启动 / 后台运行", "去设置 ›", false) { openAutostart() },
            Ui.matchWrap(),
        )
        keepAliveCard.addView(
            Ui.text(
                this,
                "国产 ROM 建议：允许自启动、允许后台运行；从最近任务划掉本应用后，系统可能关闭无障碍服务。",
                12f,
                getColor(R.color.text_weak),
            ).apply { setPadding(0, dp(8), 0, 0) },
        )
    }

    private fun permissionRow(title: String, granted: Boolean, onClick: () -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(12), dp(2), dp(12))
            isClickable = true
            setBackgroundResource(selectableItemBackground())
            setOnClickListener { onClick() }
        }
        row.addView(
            Ui.text(this, title, 14f, getColor(R.color.text)),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        row.addView(
            Ui.text(
                this,
                if (granted) "已开启" else "去开启 ›",
                13f,
                getColor(if (granted) R.color.ok else R.color.accent),
            ).apply { setPadding(dp(8), 0, dp(2), 0) },
        )
        return row
    }

    private fun statusRow(title: String, status: String, ok: Boolean, onClick: () -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(12), dp(2), dp(12))
            isClickable = true
            setBackgroundResource(selectableItemBackground())
            setOnClickListener { onClick() }
        }
        row.addView(
            Ui.text(this, title, 14f, getColor(R.color.text)),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        row.addView(
            Ui.text(this, status, 13f, getColor(if (ok) R.color.ok else R.color.accent))
                .apply { setPadding(dp(8), 0, dp(2), 0) },
        )
        return row
    }

    /** 直接跳到本应用的无障碍详情页，方便一键重新开启。 */
    private fun openAccessibilityDetails() {
        try {
            // 该 action 未收入公开 SDK 常量，使用系统约定的字符串
            val intent = Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
            intent.putExtra(
                "android.intent.extra.COMPONENT_NAME",
                ComponentName(this, ShieldAccessibilityService::class.java).flattenToString(),
            )
            startActivity(intent)
        } catch (t: Throwable) {
            openAccessibilitySettings()
        }
    }

    private fun openBatteryOptimization() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName"),
                ),
            )
        } catch (t: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (t2: Throwable) {
                toast("无法打开电池优化设置")
            }
        }
    }

    private fun openAutostart() {
        val candidates = listOf(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            ComponentName("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"),
            ComponentName("com.letv.android.letsafe", "com.letv.android.letsafe.AutobootManageActivity"),
        )
        for (cn in candidates) {
            try {
                val intent = Intent().setComponent(cn)
                if (packageManager.resolveActivity(intent, 0) != null) {
                    startActivity(intent)
                    return
                }
            } catch (t: Throwable) {
                // 试下一个
            }
        }
        try {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName"),
                ),
            )
        } catch (t: Throwable) {
            toast("无法打开应用设置")
        }
    }

    private fun openOverlaySettings() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName"),
                ),
            )
        } catch (t: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
            } catch (t2: Throwable) {
                toast("无法打开悬浮窗设置")
            }
        }
    }

    private fun openAccessibilitySettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (t: Throwable) {
            toast("无法打开无障碍设置")
        }
    }

    // ---------------------------------------------------------------- 视图工具

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.bg_card)
        setPadding(dp(16), dp(12), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(12) }
    }

    private fun sectionTitle(text: String): TextView =
        Ui.text(this, text, 13f, getColor(R.color.text_weak)).apply {
            setPadding(0, dp(10), 0, dp(4))
        }

    private fun paramRow(label: String): EditText {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(2))
        }
        val field = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine()
            textSize = 15f
            isSaveEnabled = false
            minWidth = 0
            setPadding(dp(6), 0, dp(6), 0)
            addTextChangedListener(fieldWatcher)
        }
        row.addView(
            Ui.text(this, label, 14f, getColor(R.color.text)),
            LinearLayout.LayoutParams(dp(118), ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        row.addView(
            field,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        row.addView(
            Ui.text(this, "px", 12f, getColor(R.color.text_weak)).apply {
                setPadding(dp(4), 0, 0, 0)
            },
        )
        paramsCard.addView(
            row,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        return field
    }

    private fun selectableItemBackground(): Int {
        val out = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, out, true)
        return out.resourceId
    }

    private fun dp(value: Int): Int = Ui.dp(this, value)

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
