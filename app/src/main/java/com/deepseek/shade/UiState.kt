package com.deepseek.shade

/**
 * 本应用界面（启动 Activity / 设置页）是否可见。
 * 用"已 resume 的界面集合"判断，避免两个界面切换时短暂误判，
 * 从而让遮挡服务在自身界面时保持收起、离开后自动恢复。
 */
object UiState {

    private val resumed = HashSet<String>()

    @Volatile
    var visible: Boolean = false
        private set

    fun onResume(owner: String) {
        synchronized(resumed) { resumed.add(owner) }
        publish(0L)
    }

    fun onPause(owner: String) {
        synchronized(resumed) { resumed.remove(owner) }
        // 稍作延迟，让目标应用自己的窗口事件先到，避免用过期的前台包名重建遮挡
        publish(200L)
    }

    private fun publish(delayMs: Long) {
        visible = synchronized(resumed) { resumed.isNotEmpty() }
        ShieldAccessibilityService.requestRefresh(delayMs)
    }
}
