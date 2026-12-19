package com.fuan.notes.ui.shell

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 设置双栏的一级分类（方案 A：默认打开「通用」）。 */
enum class SettingsTab(val label: String) {
    GENERAL("通用"),
    VAULTS("仓库"),
    SYNC("云同步"),
    AI("AI 服务"),
    SKILLS("AI 技能"),
}

/**
 * 设置面板的响应式尺寸与布局档位（pure logic，可在 JVM 单测）。
 * - 宽窗（`windowWidth >= 760.dp`）：使用 `BasicSheet` + 左侧 `SideNavigation` 双栏；
 * - 窄窗（`windowWidth < 760.dp`）：折叠为顶部 4 项 `SegmentControl` + 单栏表单。
 */
data class SettingsLayoutMetrics(
    val isTwoPane: Boolean,
    val sheetWidth: Dp,
    val sheetHeight: Dp,
    val sidebarWidth: Dp,
    val useTwoColumnFields: Boolean,
) {
    companion object {
        val TwoPaneMinWindowWidth = 760.dp
        val WideSidebarWidth = 272.dp
        val CompactSidebarWidth = 232.dp
        val TwoColumnRightPaneMinWidth = 572.dp

        fun visibleTabs(aiUiVisible: Boolean): List<SettingsTab> =
            if (aiUiVisible) SettingsTab.entries else SettingsTab.entries.filter { it != SettingsTab.SKILLS }

        fun resolve(windowWidth: Dp, windowHeight: Dp): SettingsLayoutMetrics {
            val w = if (windowWidth > 0.dp) windowWidth else 1280.dp
            val h = if (windowHeight > 0.dp) windowHeight else 720.dp
            if (w >= TwoPaneMinWindowWidth) {
                val sheetW = (w - 80.dp).coerceIn(740.dp, 900.dp)
                val sheetH = (h - 96.dp).coerceIn(460.dp, 620.dp)
                val sidebarW = if (sheetW >= 820.dp) WideSidebarWidth else CompactSidebarWidth
                val rightPaneW = sheetW - sidebarW - 1.dp
                return SettingsLayoutMetrics(
                    isTwoPane = true,
                    sheetWidth = sheetW,
                    sheetHeight = sheetH,
                    sidebarWidth = sidebarW,
                    useTwoColumnFields = rightPaneW >= TwoColumnRightPaneMinWidth,
                )
            }
            val sheetW = (w - 48.dp).coerceIn(360.dp, 600.dp)
            val sheetH = (h - 80.dp).coerceIn(380.dp, 560.dp)
            return SettingsLayoutMetrics(
                isTwoPane = false,
                sheetWidth = sheetW,
                sheetHeight = sheetH,
                sidebarWidth = 0.dp,
                useTwoColumnFields = false,
            )
        }
    }
}

/** 独立 AI 设置浮层（如看图浮窗内直达）的自适应尺寸。 */
data class StandaloneAiSheetMetrics(
    val sheetWidth: Dp,
    val sheetHeight: Dp,
    val useTwoColumnFields: Boolean,
) {
    companion object {
        fun resolve(windowWidth: Dp, windowHeight: Dp): StandaloneAiSheetMetrics {
            val w = if (windowWidth > 0.dp) windowWidth else 1040.dp
            val h = if (windowHeight > 0.dp) windowHeight else 740.dp
            val sheetW = (w - 96.dp).coerceIn(440.dp, 680.dp)
            val sheetH = (h - 96.dp).coerceIn(420.dp, 600.dp)
            return StandaloneAiSheetMetrics(
                sheetWidth = sheetW,
                sheetHeight = sheetH,
                useTwoColumnFields = sheetW >= 600.dp,
            )
        }
    }
}
