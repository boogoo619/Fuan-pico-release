package com.fuan.notes.ui.note

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fuan.notes.ui.common.FloatingToolbarTokens

/**
 * 笔记底栏的三段式同心胶囊岛几何规范（共用 [FloatingToolbarTokens] 标尺）：
 * - 每座玻璃岛：高 64 dp、满胶囊圆角 32 dp、四边等距内边距 8 dp；
 * - 内部全行按钮统一高 48 dp、圆角 24 dp，满足 R_outer(32) - padding(8) == R_inner(24)，
 *   首尾按钮注视高亮胶囊与玻璃边缘在任意角度恒定保持 8 dp 同心环；
 * - 组内按钮间距 4 dp（严格小于 8 dp 边沿留白），岛间透明空间缝隙 12 dp。
 */
internal object NoteToolbarMetrics {
    val BarHeight = FloatingToolbarTokens.BarHeight
    val BarRadius = FloatingToolbarTokens.BarRadius
    val BarPadding = FloatingToolbarTokens.BarPadding
    val ActionHeight = FloatingToolbarTokens.ActionHeight
    val ActionRadius = FloatingToolbarTokens.ActionRadius
    val LabelHorizontalPadding = FloatingToolbarTokens.LabelHorizontalPadding
    val LabelIconSize = FloatingToolbarTokens.LabelIconSize
    val LabelIconGap = FloatingToolbarTokens.LabelIconGap
    val IconSize = FloatingToolbarTokens.IconSize
    val MicIconSize = FloatingToolbarTokens.MicIconSize
    val ItemGap = FloatingToolbarTokens.ItemGap
    val IslandGap = FloatingToolbarTokens.IslandGap
    /** 对齐 PICO 官方 Toolbar 标准：垂直中心骑跨窗口下边缘（y = 0 dp）、前浮 Z = 16 dp。 */
    val BottomOffset = FloatingToolbarTokens.BottomOffset
    val ForwardOffset = FloatingToolbarTokens.ForwardOffset
    val PanelGap = FloatingToolbarTokens.PanelGap
    val WindowMargin = FloatingToolbarTokens.WindowMargin

    /** 2 字常规按钮（水平内边距 16 dp + 图标 18 dp + 间距 6 dp + 2 汉字 ≈ 88–90 dp）的保守宽度估算。 */
    val EstimatedLabeledActionWidth = 90.dp

    val CenterIslandWidth = islandWidth(itemCount = 1, itemWidth = ActionHeight)
    val ReadingLabelsMinWidth = totalSpan(sideCount = 2, itemWidth = EstimatedLabeledActionWidth) + WindowMargin * 2
    val EditingLabelsMinWidth = totalSpan(sideCount = 3, itemWidth = EstimatedLabeledActionWidth) + WindowMargin * 2
    val EditingFullIconsMinWidth = totalSpan(sideCount = 3, itemWidth = ActionHeight) + WindowMargin * 2

    fun islandWidth(itemCount: Int, itemWidth: Dp): Dp =
        if (itemCount <= 0) 0.dp else BarPadding * 2 + itemWidth * itemCount + ItemGap * (itemCount - 1)

    fun totalSpan(sideCount: Int, itemWidth: Dp): Dp =
        if (sideCount <= 0) CenterIslandWidth
        else islandWidth(sideCount, itemWidth) * 2 + IslandGap * 2 + CenterIslandWidth

    /**
     * 按正文可用宽度、编辑态与外壳最小档（含 420/440 dp 迟滞）决定底栏形态：
     * - 最小档阅读态只保留中央一枚 64 × 64 dp AI 麦克风正圆岛；
     * - 最小档编辑态保留对称三圆岛（撤销 · 麦克风 · 完成），避免困在编辑态无法退出保存。
     */
    fun modeFor(contentWidth: Dp, editing: Boolean, minimal: Boolean): NoteToolbarMode = when {
        minimal -> if (editing) NoteToolbarMode.EDITING_MINIMAL else NoteToolbarMode.READING_MIC_ONLY
        contentWidth <= 0.dp -> if (editing) NoteToolbarMode.EDITING_LABELED else NoteToolbarMode.READING_LABELED
        editing -> when {
            contentWidth >= EditingLabelsMinWidth -> NoteToolbarMode.EDITING_LABELED
            contentWidth >= EditingFullIconsMinWidth -> NoteToolbarMode.EDITING_ICONS
            else -> NoteToolbarMode.EDITING_COMPACT_ICONS
        }
        else -> when {
            contentWidth >= ReadingLabelsMinWidth -> NoteToolbarMode.READING_LABELED
            else -> NoteToolbarMode.READING_ICONS
        }
    }
}

internal enum class NoteToolbarMode {
    READING_LABELED,
    READING_ICONS,
    READING_MIC_ONLY,
    EDITING_LABELED,
    EDITING_ICONS,
    EDITING_COMPACT_ICONS,
    EDITING_MINIMAL,
    ;

    val showLabels: Boolean get() = this == READING_LABELED || this == EDITING_LABELED
    val isSingleIsland: Boolean get() = this == READING_MIC_ONLY
}
