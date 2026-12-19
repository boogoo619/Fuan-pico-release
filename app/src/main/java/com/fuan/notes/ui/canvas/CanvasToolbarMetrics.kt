package com.fuan.notes.ui.canvas

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fuan.notes.ui.common.FloatingToolbarTokens
import com.pico.spatial.ui.design.DividerDefaults
import kotlin.math.ceil

/**
 * 无限画布底栏（三段式同心悬浮胶囊岛）几何度量：
 * - 左岛：便签、文本、笔记、图片、绘制（5 项）；
 * - 中岛：116 × 64 dp AI 麦克风 + 空间相机双感应胶囊岛（永远居中于整个窗口宽度，与画布引路光同轴）；
 * - 右岛：多选、撤销、重做 │ 视图、外观（5 项 + 1 条组内细分隔线）。
 * 标尺全部复用 [FloatingToolbarTokens]（高 64 dp / R32 / 内边距 8 dp / 控件 48 dp / 项距 4 dp / 岛间 12 dp）。
 */
internal object CanvasToolbarMetrics {
    val DividerHeight = 24.dp
    val DividerHorizontalPadding = 2.dp

    fun minWindowWidth(density: Density, showAi: Boolean = true): Dp = with(density) {
        val icon = FloatingToolbarTokens.ActionHeight.roundToPx()
        val pad = FloatingToolbarTokens.BarPadding.roundToPx()
        val gap = FloatingToolbarTokens.ItemGap.roundToPx()
        val islandGap = FloatingToolbarTokens.IslandGap.roundToPx()
        val center = FloatingToolbarTokens.BarHeight.roundToPx()
        val divider = DividerDefaults.thickness.roundToPx() + 2 * DividerHorizontalPadding.roundToPx()
        val left = 2 * pad + 5 * icon + 4 * gap
        // 右岛在 spacedBy(4 dp) 行内共 6 个子节点（5 个图标 + 1 条分隔线）→ 5 个项间距。
        val right = 2 * pad + 5 * icon + divider + 5 * gap
        val content = if (showAi) {
            centeredWidth(left = left, center = center, right = right, islandGap = islandGap)
        } else {
            twoIslandWidth(left = left, right = right, islandGap = islandGap)
        }
        // 向上取整到整 dp，确保窗口缩到下限时纯图标岛与两侧窗边余量完整容纳。
        ceil(content.toDp().value).dp + FloatingToolbarTokens.WindowMargin * 2
    }

    fun availableContentWidth(density: Density, windowWidth: Dp, toolbarMaxWidth: Int): Int = with(density) {
        (windowWidth - FloatingToolbarTokens.WindowMargin * 2).roundToPx().coerceIn(0, toolbarMaxWidth)
    }

    fun useIconsOnly(available: Int, labeledWidth: Int): Boolean = available < labeledWidth

    fun centeredWidth(left: Int, center: Int, right: Int, islandGap: Int): Int =
        2 * (maxOf(left, right) + islandGap) + center

    fun twoIslandWidth(left: Int, right: Int, islandGap: Int): Int = left + islandGap + right
}
