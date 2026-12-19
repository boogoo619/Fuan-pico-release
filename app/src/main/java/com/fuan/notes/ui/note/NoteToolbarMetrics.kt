package com.fuan.notes.ui.note

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fuan.notes.ui.common.FloatingToolbarTokens

/**
 * 笔记底栏的同心胶囊几何规范（共用 [FloatingToolbarTokens] 标尺）：
 * - 每座玻璃岛：高 64 dp、满胶囊圆角 32 dp、四边等距内边距 8 dp；
 * - 内部全行按钮统一高 48 dp、圆角 24 dp，满足 R_outer(32) - padding(8) == R_inner(24)，
 *   首尾按钮注视高亮胶囊与玻璃边缘在任意角度恒定保持 8 dp 同心环；
 * - 组内按钮间距 4 dp（严格小于 8 dp 边沿留白），AI 开启时三岛间透明空间缝隙 12 dp；
 *   隐藏 AI（纯净笔记模式）时合并为单条居中胶囊（阅读态 4 项、编辑态 6 项、窄窗编辑 4 图标、最小窗编辑 `[↶ ✓]`、最小窗阅读 [NoteToolbarMode.HIDDEN]）。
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
    val ReadingLabelsMinWidth = readingLabelsMinWidth(showAi = true)
    val EditingLabelsMinWidth = editingLabelsMinWidth(showAi = true)
    val EditingFullIconsMinWidth = editingFullIconsMinWidth(showAi = true)

    fun islandWidth(itemCount: Int, itemWidth: Dp): Dp =
        if (itemCount <= 0) 0.dp else BarPadding * 2 + itemWidth * itemCount + ItemGap * (itemCount - 1)

    fun totalSpan(sideCount: Int, itemWidth: Dp, showAi: Boolean = true): Dp = when {
        !showAi -> if (sideCount <= 0) 0.dp else islandWidth(itemCount = sideCount * 2, itemWidth = itemWidth)
        sideCount <= 0 -> CenterIslandWidth
        else -> islandWidth(sideCount, itemWidth) * 2 + IslandGap * 2 + CenterIslandWidth
    }

    fun readingLabelsMinWidth(showAi: Boolean = true): Dp =
        totalSpan(sideCount = 2, itemWidth = EstimatedLabeledActionWidth, showAi = showAi) + WindowMargin * 2

    fun editingLabelsMinWidth(showAi: Boolean = true): Dp =
        totalSpan(sideCount = 3, itemWidth = EstimatedLabeledActionWidth, showAi = showAi) + WindowMargin * 2

    fun editingFullIconsMinWidth(showAi: Boolean = true): Dp =
        totalSpan(sideCount = 3, itemWidth = ActionHeight, showAi = showAi) + WindowMargin * 2

    /**
     * 按正文可用宽度、编辑态、外壳最小档（含 420/440 dp 迟滞）与 [showAi] 决定底栏形态：
     * - 最小档阅读态：显示 AI 时只保留中央 64 × 64 dp AI 麦克风正圆岛；隐藏 AI 时整条底栏退场（[NoteToolbarMode.HIDDEN]）；
     * - 最小档编辑态：显示 AI 时保留对称三圆岛（撤销 · 麦克风 · 完成），隐藏 AI 时合并为单条紧凑胶囊（撤销 · 完成），避免困在编辑态无法退出保存。
     */
    fun modeFor(
        contentWidth: Dp,
        editing: Boolean,
        minimal: Boolean,
        showAi: Boolean = true,
    ): NoteToolbarMode = when {
        minimal && !editing && !showAi -> NoteToolbarMode.HIDDEN
        minimal -> if (editing) NoteToolbarMode.EDITING_MINIMAL else NoteToolbarMode.READING_MIC_ONLY
        contentWidth <= 0.dp -> if (editing) NoteToolbarMode.EDITING_LABELED else NoteToolbarMode.READING_LABELED
        editing -> when {
            contentWidth >= editingLabelsMinWidth(showAi) -> NoteToolbarMode.EDITING_LABELED
            contentWidth >= editingFullIconsMinWidth(showAi) -> NoteToolbarMode.EDITING_ICONS
            else -> NoteToolbarMode.EDITING_COMPACT_ICONS
        }
        else -> when {
            contentWidth >= readingLabelsMinWidth(showAi) -> NoteToolbarMode.READING_LABELED
            else -> NoteToolbarMode.READING_ICONS
        }
    }
}

internal enum class NoteToolbarMode {
    HIDDEN,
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
