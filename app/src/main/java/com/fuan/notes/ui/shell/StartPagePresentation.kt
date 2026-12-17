package com.fuan.notes.ui.shell

/**
 * 起始页显示策略（方案 A）：
 * - 侧栏已打开时，隐藏「打开资源库」按钮并直接指向左侧资源库，消除“还有另一个资源库”的歧义；
 * - 侧栏关闭且非并排对照、非最小窄窗时，显示「打开资源库」按钮。
 */
internal data class StartPagePresentation(
    val subtitle: String,
    val showOpenLibraryButton: Boolean,
) {
    companion object {
        fun resolve(sidebarOpen: Boolean, comparing: Boolean, minimal: Boolean): StartPagePresentation {
            val canOpenSidebar = !comparing && !minimal
            val sidebarVisible = sidebarOpen && canOpenSidebar
            val subtitle = when {
                sidebarVisible -> "从左侧资源库选择笔记，或新建一篇。"
                canOpenSidebar -> "打开资源库选择笔记，或新建一篇。"
                else -> "从资源库打开笔记，或新建一篇。"
            }
            return StartPagePresentation(
                subtitle = subtitle,
                showOpenLibraryButton = canOpenSidebar && !sidebarOpen,
            )
        }
    }
}
