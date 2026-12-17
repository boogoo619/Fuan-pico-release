package com.fuan.notes.ui.note

/** 当前聚焦修改块在视口内的纵向像素范围。 */
internal data class ChangeViewportBounds(
    val topPx: Float,
    val bottomPx: Float,
    val viewportHeightPx: Float,
    val visible: Boolean,
)

/** 原位跟随浮条的摆位结果：纵向像素偏移及是否触发了顶部安全区软停靠。 */
internal data class ReviewBarPlacement(
    val offsetYPx: Float,
    val dockedAtTop: Boolean,
)

/**
 * 原位跟随浮条三态摆位纯算法：
 * 1. 修改块底缘在视口内且下方放得下（不压底部三岛工具栏）→ 紧贴修改块下方 `gapPx`；
 * 2. 下方空间不足但上方放得下 → 翻转贴在修改块上方 `gapPx`；
 * 3. 修改块跨屏过长或已滚出视口 → 柔和停靠在视口顶部安全区 `topSafePx`（永不沉底撞底栏）。
 */
internal object InlineReviewPlacement {
    fun compute(
        bounds: ChangeViewportBounds?,
        barHeightPx: Float,
        viewportHeightPx: Float,
        gapPx: Float,
        topSafePx: Float,
        bottomSafePx: Float,
    ): ReviewBarPlacement {
        if (bounds == null || !bounds.visible || viewportHeightPx <= 0f) {
            return ReviewBarPlacement(topSafePx, dockedAtTop = true)
        }
        val maxBottom = (viewportHeightPx - bottomSafePx).coerceAtLeast(topSafePx)
        if (bounds.bottomPx < topSafePx || bounds.topPx > maxBottom) {
            return ReviewBarPlacement(topSafePx, dockedAtTop = true)
        }
        val belowTop = bounds.bottomPx + gapPx
        if (belowTop >= topSafePx && belowTop + barHeightPx <= maxBottom) {
            return ReviewBarPlacement(belowTop, dockedAtTop = false)
        }
        val aboveTop = bounds.topPx - gapPx - barHeightPx
        if (aboveTop >= topSafePx && aboveTop + barHeightPx <= maxBottom) {
            return ReviewBarPlacement(aboveTop, dockedAtTop = false)
        }
        return ReviewBarPlacement(topSafePx, dockedAtTop = true)
    }
}
