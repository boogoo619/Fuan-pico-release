package com.fuan.notes.ui.photo

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fuan.notes.ui.common.FloatingToolbarTokens

internal data class PhotoToolbarLayout(
    val showActionLabels: Boolean,
    val showZoomStepper: Boolean,
    val showZoomPercentButton: Boolean,
    val showStandaloneButton: Boolean,
    val segmentWidth: Dp,
)

/**
 * 空间照片灯箱与独立看图浮窗共用的底部同心胶囊几何与窄窗自适应度量：
 * - 严格复用 [FloatingToolbarTokens]（高 64 dp、圆角 32 dp、内边距 8 dp、控件 48 dp、组内 4 dp、岛缝 12 dp）；
 * - 窄窗降级优先折叠文字为纯图标，其次收窄分段并隐藏百分比数字钮，极窄窗隐藏缩放步进/独立拆窗按钮，保证不溢出窗口边界。
 */
internal object PhotoToolbarMetrics {
    val BarHeight = FloatingToolbarTokens.BarHeight
    val BarRadius = FloatingToolbarTokens.BarRadius
    val BarPadding = FloatingToolbarTokens.BarPadding
    val ActionHeight = FloatingToolbarTokens.ActionHeight
    val ActionRadius = FloatingToolbarTokens.ActionRadius
    val ItemGap = FloatingToolbarTokens.ItemGap
    val IslandGap = FloatingToolbarTokens.IslandGap
    val WindowMargin = FloatingToolbarTokens.WindowMargin

    val SegmentWidthRegular = 136.dp
    val SegmentWidthCompact = 108.dp
    val DividerSlotWidth = 9.dp
    val ZoomPercentButtonWidth = 68.dp

    val AskAiLabeledWidth = 108.dp
    val StandaloneLabeledWidth = 114.dp
    val DarkroomLabeledWidth = 90.dp

    fun island1Width(
        isStereo: Boolean,
        stereoMode: Boolean,
        layout: PhotoToolbarLayout,
    ): Dp {
        val showZoom = (!isStereo || !stereoMode) && layout.showZoomStepper
        val parts = mutableListOf<Dp>()
        if (isStereo) {
            parts += layout.segmentWidth
        }
        if (isStereo && showZoom) {
            parts += DividerSlotWidth
        }
        if (showZoom) {
            parts += ActionHeight // 缩小
            if (layout.showZoomPercentButton) {
                parts += ZoomPercentButtonWidth
            }
            parts += ActionHeight // 放大
        }
        if (parts.isEmpty()) return 0.dp
        val sum = parts.fold(0.dp) { acc, w -> acc + w }
        return BarPadding * 2 + sum + ItemGap * (parts.size - 1)
    }

    fun island2Width(
        hasAskAi: Boolean,
        hasDarkroom: Boolean,
        layout: PhotoToolbarLayout,
    ): Dp {
        val parts = mutableListOf<Dp>()
        if (hasAskAi) {
            parts += if (layout.showActionLabels) AskAiLabeledWidth else ActionHeight
        }
        if (layout.showStandaloneButton) {
            parts += if (layout.showActionLabels) StandaloneLabeledWidth else ActionHeight
        }
        if (hasDarkroom) {
            parts += if (layout.showActionLabels) DarkroomLabeledWidth else ActionHeight
        }
        if (parts.isEmpty()) return 0.dp
        val sum = parts.fold(0.dp) { acc, w -> acc + w }
        return BarPadding * 2 + sum + ItemGap * (parts.size - 1)
    }

    fun island3Width(isStandaloneWindow: Boolean): Dp =
        if (isStandaloneWindow) 0.dp else BarPadding * 2 + ActionHeight

    fun estimatedTotalWidth(
        isStereo: Boolean,
        stereoMode: Boolean,
        isStandaloneWindow: Boolean,
        hasAskAi: Boolean,
        hasStandalone: Boolean,
        hasDarkroom: Boolean,
        layout: PhotoToolbarLayout,
    ): Dp {
        val effectiveLayout = layout.copy(
            showStandaloneButton = layout.showStandaloneButton && !isStandaloneWindow && hasStandalone,
        )
        val widths = listOf(
            island1Width(isStereo, stereoMode, effectiveLayout),
            island2Width(hasAskAi, hasDarkroom, effectiveLayout),
            island3Width(isStandaloneWindow),
        ).filter { it > 0.dp }
        if (widths.isEmpty()) return 0.dp
        val sum = widths.fold(0.dp) { acc, w -> acc + w }
        return sum + IslandGap * (widths.size - 1)
    }

    fun layoutFor(
        windowWidth: Dp,
        isStereo: Boolean,
        stereoMode: Boolean,
        isStandaloneWindow: Boolean,
        hasAskAi: Boolean,
        hasStandalone: Boolean,
        hasDarkroom: Boolean,
    ): PhotoToolbarLayout {
        val canStandalone = !isStandaloneWindow && hasStandalone
        val full = PhotoToolbarLayout(
            showActionLabels = true,
            showZoomStepper = true,
            showZoomPercentButton = true,
            showStandaloneButton = canStandalone,
            segmentWidth = SegmentWidthRegular,
        )
        if (windowWidth <= 0.dp) return full
        val available = (windowWidth - WindowMargin * 2).coerceAtLeast(0.dp)
        val candidates = listOf(
            full,
            full.copy(showActionLabels = false),
            full.copy(showActionLabels = false, showZoomPercentButton = false, segmentWidth = SegmentWidthCompact),
            full.copy(showActionLabels = false, showZoomStepper = false, showZoomPercentButton = false, segmentWidth = SegmentWidthCompact),
            full.copy(showActionLabels = false, showZoomStepper = false, showZoomPercentButton = false, showStandaloneButton = false, segmentWidth = SegmentWidthCompact),
        )
        return candidates.firstOrNull { candidate ->
            estimatedTotalWidth(
                isStereo = isStereo,
                stereoMode = stereoMode,
                isStandaloneWindow = isStandaloneWindow,
                hasAskAi = hasAskAi,
                hasStandalone = hasStandalone,
                hasDarkroom = hasDarkroom,
                layout = candidate,
            ) <= available
        } ?: candidates.last()
    }
}
