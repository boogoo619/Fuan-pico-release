package com.fuan.notes.core.settings

import com.fuan.notes.core.json.Json

/**
 * 启动（或切换仓库）时主窗口的默认打开方式（docs/features/settings.md）：
 * 仅存在当前设备，不写入仓库、不参与 OSS 同步。
 */
enum class StartupMode(val raw: String, val label: String) {
    START_PAGE("start_page", "起始页"),
    RESTORE_LAST("restore_last", "上次关闭的页面");

    companion object {
        fun fromRaw(raw: String?): StartupMode = entries.firstOrNull { it.raw == raw } ?: START_PAGE
    }
}

/**
 * 新开独立窗口（笔记窗、看图浮窗、桌面沙盘体积窗）相对当前聚焦窗口的默认出现方向（docs/features/settings.md）：
 * 仅存在当前设备，不写入仓库、不参与 OSS 同步；默认右侧。
 */
enum class NewWindowSide(val raw: String, val label: String) {
    LEFT("left", "左侧"),
    RIGHT("right", "右侧");

    companion object {
        fun fromRaw(raw: String?): NewWindowSide = entries.firstOrNull { it.raw == raw } ?: RIGHT
    }
}

/** 结合启动偏好、已保存快照及仓库现存文件解析出的主窗口初始会话。 */
data class ResolvedSession(
    val tabs: List<String?>,
    val activeIndex: Int,
    val sidebarOpen: Boolean,
)

/**
 * 主窗口按仓库保存的会话快照，存于 `.fuan/session.json`（自动跳过 OSS 同步）。
 *
 * [tabs] 中元素为仓库相对路径，`null` 表示起始页；[activeIndex] 为当前激活标签下标；
 * [sidebarOpen] 记录左侧资源库侧栏是否展开。
 */
data class WindowSession(
    val tabs: List<String?>,
    val activeIndex: Int,
    val sidebarOpen: Boolean,
) {
    fun encode(): String = Json.write(
        linkedMapOf(
            "version" to 1,
            "tabs" to tabs,
            "activeIndex" to activeIndex,
            "sidebarOpen" to sidebarOpen,
        )
    ) + "\n"

    companion object {
        const val FILE = ".fuan/session.json"

        /**
         * 解析 `.fuan/session.json`；损坏、结构异常或无合法标签时返回 `null`。
         * 会剔除空白字符串或非字符串/非 null 项，并在必要时重算 [activeIndex]。
         */
        fun decode(text: String?): WindowSession? {
            val obj = text?.let { runCatching { Json.parse(it) }.getOrNull() } as? Map<*, *> ?: return null
            val rawTabs = obj["tabs"] as? List<*> ?: return null
            val rawActive = (obj["activeIndex"] as? Number)?.toInt() ?: 0
            val sidebarOpen = obj["sidebarOpen"] as? Boolean ?: true

            val cleaned = ArrayList<String?>(rawTabs.size)
            var resolvedActive: Int? = null
            rawTabs.forEachIndexed { idx, item ->
                val validItem = when (item) {
                    null -> null
                    is String -> item.takeIf { it.isNotBlank() } ?: return@forEachIndexed
                    else -> return@forEachIndexed
                }
                if (idx == rawActive) resolvedActive = cleaned.size
                cleaned += validItem
            }
            if (cleaned.isEmpty()) return null
            return WindowSession(
                tabs = cleaned,
                activeIndex = resolvedActive ?: 0,
                sidebarOpen = sidebarOpen,
            )
        }

        /**
         * 根据启动模式 [mode]、仓库快照 [saved] 与文件有效性校验 [isValidPath] 计算初始标签与侧栏开关。
         * - 若传入有效的 [firstLaunchPath]（全新安装首次初始化示例仓库），直开该欢迎笔记且默认关闭左侧栏，仅展示干净主窗口；
         * - `START_PAGE` 或无记录时，打开单个起始页并使用 [defaultSidebarOpen]。
         * - `RESTORE_LAST` 时保留全部仍存在的路径与起始页，记下侧栏上次状态；
         *   若原激活标签不存在则回到第一个标签（`0`），若全部失效则回落到单个起始页。
         */
        fun resolveForStartup(
            mode: StartupMode,
            saved: WindowSession?,
            defaultSidebarOpen: Boolean,
            firstLaunchPath: String? = null,
            isValidPath: (String) -> Boolean,
        ): ResolvedSession {
            if (firstLaunchPath != null && isValidPath(firstLaunchPath)) {
                return ResolvedSession(tabs = listOf(firstLaunchPath), activeIndex = 0, sidebarOpen = false)
            }
            if (mode == StartupMode.START_PAGE || saved == null) {
                return ResolvedSession(tabs = listOf(null), activeIndex = 0, sidebarOpen = defaultSidebarOpen)
            }
            val filtered = ArrayList<String?>(saved.tabs.size)
            var resolvedActive: Int? = null
            saved.tabs.forEachIndexed { idx, path ->
                if (path != null && !isValidPath(path)) return@forEachIndexed
                if (idx == saved.activeIndex) resolvedActive = filtered.size
                filtered += path
            }
            if (filtered.isEmpty()) {
                return ResolvedSession(tabs = listOf(null), activeIndex = 0, sidebarOpen = saved.sidebarOpen)
            }
            return ResolvedSession(
                tabs = filtered,
                activeIndex = resolvedActive ?: 0,
                sidebarOpen = saved.sidebarOpen,
            )
        }
    }
}
