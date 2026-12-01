package com.deepseek.shade

import android.content.Context
import android.content.SharedPreferences

/**
 * 配置存取：
 *  - 应用列表 a（有序，最多 4 个）
 *  - 全局隐藏秒数 N
 *  - 每个应用的 7 项遮挡参数（px）
 */
object Config {

    private const val PREFS_NAME = "shade_config"
    private const val KEY_APPS = "apps"
    private const val KEY_HIDE_SECONDS = "hide_seconds"
    private const val KEY_DEFAULTS_VERSION = "defaults_version"
    private const val DEFAULTS_VERSION = 3
    private const val SEP = "|"

    /** 默认应用 1：抖音 */
    const val DEFAULT_PKG = "com.ss.android.ugc.aweme"

    /** 默认应用 2：红果免费短剧 */
    const val SECOND_PKG = "com.phoenix.read"

    val DEFAULT_APPS = listOf(DEFAULT_PKG, SECOND_PKG)

    const val DEFAULT_HIDE_SECONDS = 3
    const val MAX_APPS = 4

    data class Params(
        val sw: Int = 0, // 上遮挡：top
        val sg: Int = 0, // 上遮挡：height
        val xw: Int = 0, // 下遮挡：top
        val xg: Int = 0, // 下遮挡：height
        val rx: Int = 0, // 右遮挡：left
        val ry: Int = 0, // 右遮挡：top
        val rh: Int = 0, // 右遮挡：height
    )

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 列表 a；首次读取时预置抖音 + 红果免费短剧。 */
    fun apps(context: Context): List<String> {
        val p = prefs(context)
        if (!p.contains(KEY_APPS)) {
            val init = DEFAULT_APPS
            p.edit().putString(KEY_APPS, init.joinToString(SEP)).apply()
            return init
        }
        val raw = p.getString(KEY_APPS, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split(SEP)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(MAX_APPS)
    }

    fun saveApps(context: Context, packages: List<String>) {
        val cleaned = packages
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(MAX_APPS)
        prefs(context).edit().putString(KEY_APPS, cleaned.joinToString(SEP)).apply()
    }

    fun hideSeconds(context: Context): Int =
        readInt(prefs(context), KEY_HIDE_SECONDS, DEFAULT_HIDE_SECONDS).coerceIn(1, 3600)

    fun saveHideSeconds(context: Context, seconds: Int) {
        prefs(context).edit().putInt(KEY_HIDE_SECONDS, seconds.coerceIn(1, 3600)).apply()
    }

    fun params(context: Context, pkg: String): Params {
        val p = prefs(context)
        val base = "p_$pkg"
        // 从未保存过（或旧版本升级后未写入）时返回该应用的默认参数
        if (!p.contains("${base}_sw")) return defaultParams(pkg)
        return Params(
            sw = readInt(p, "${base}_sw", 0).coerceIn(0, 20000),
            sg = readInt(p, "${base}_sg", 0).coerceIn(0, 20000),
            xw = readInt(p, "${base}_xw", 0).coerceIn(0, 20000),
            xg = readInt(p, "${base}_xg", 0).coerceIn(0, 20000),
            rx = readInt(p, "${base}_rx", 0).coerceIn(0, 20000),
            ry = readInt(p, "${base}_ry", 0).coerceIn(0, 20000),
            rh = readInt(p, "${base}_rh", 0).coerceIn(0, 20000),
        )
    }

    /** 各应用首次使用时的默认遮挡参数（px）。 */
    fun defaultParams(pkg: String): Params = when (pkg) {
        DEFAULT_PKG -> Params(sw = 115, sg = 120, xw = 2150, xg = 150)
        SECOND_PKG -> Params(sw = 115, sg = 120, xw = 1710, xg = 800)
        else -> Params()
    }

    /**
     * 默认值迁移（版本 3）：
     *  - 列表 a 保证包含「抖音 + 红果免费短剧」；
     *  - 全局隐藏秒数：未设置或仍是旧默认 5 秒 → 改为 3 秒；
     *  - 默认应用的参数：未写入或仍为全 0（未自定义）→ 写入默认值；
     *  - 已自定义过 → 保持用户设置，仅记录版本。
     */
    @Synchronized
    fun migrate(context: Context) {
        val p = prefs(context)
        if (readInt(p, KEY_DEFAULTS_VERSION, 0) >= DEFAULTS_VERSION) return

        // 1) 列表 a 补齐默认应用
        val apps = apps(context).toMutableList()
        for (pkg in DEFAULT_APPS) {
            if (pkg !in apps && apps.size < MAX_APPS) apps.add(pkg)
        }
        saveApps(context, apps)

        // 2) 全局隐藏秒数：未设置或旧默认 5 秒 → 3 秒
        val storedSeconds = readInt(p, KEY_HIDE_SECONDS, -1)
        if (storedSeconds < 0 || storedSeconds == 5) {
            saveHideSeconds(context, DEFAULT_HIDE_SECONDS)
        }

        // 3) 默认参数
        val keys = listOf("sw", "sg", "xw", "xg", "rx", "ry", "rh")
        for (pkg in DEFAULT_APPS) {
            val base = "p_$pkg"
            val untouched = keys.none { p.contains("${base}_$it") } ||
                keys.all { readInt(p, "${base}_$it", 0) == 0 }
            if (untouched) {
                saveParams(context, pkg, defaultParams(pkg))
            }
        }
        p.edit().putInt(KEY_DEFAULTS_VERSION, DEFAULTS_VERSION).apply()
    }

    fun saveParams(context: Context, pkg: String, params: Params) {
        val base = "p_$pkg"
        prefs(context).edit()
            .putInt("${base}_sw", params.sw.coerceIn(0, 20000))
            .putInt("${base}_sg", params.sg.coerceIn(0, 20000))
            .putInt("${base}_xw", params.xw.coerceIn(0, 20000))
            .putInt("${base}_xg", params.xg.coerceIn(0, 20000))
            .putInt("${base}_rx", params.rx.coerceIn(0, 20000))
            .putInt("${base}_ry", params.ry.coerceIn(0, 20000))
            .putInt("${base}_rh", params.rh.coerceIn(0, 20000))
            .apply()
    }

    private fun readInt(p: SharedPreferences, key: String, def: Int): Int =
        try {
            p.getInt(key, def)
        } catch (t: Throwable) {
            def
        }
}
