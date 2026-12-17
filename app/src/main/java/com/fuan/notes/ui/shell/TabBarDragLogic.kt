package com.fuan.notes.ui.shell

import kotlin.math.abs

/**
 * 顶部标签栏长按浮起与拖动重排纯逻辑与参数契约（docs/features/tab-actions.md）。
 * 所有纯计算函数脱离 Compose 与 Android 运行时，供 JVM 单测直接覆盖。
 */
object TabBarDragLogic {
    const val LongPressMs = 260L
    const val SlopDp = 8f
    const val DragStartSlopDp = 4f
    const val ArmDragStartSlopDp = 9f
    const val LiftDp = 16f
    const val LiftScale = 1.03f
    const val SwapHysteresisRatio = 0.56f
    const val MaxRubberDp = 12f
    const val AutoScrollHotZoneDp = 44f
    const val AutoScrollMaxSpeedDpPerSec = 460f

    data class JitterFilterResult(
        val outputDelta: Float,
        val nextResidual: Float,
    )

    data class SwapOutcome(
        val newIndex: Int,
        val adjustedOffset: Float,
        val swappedSteps: List<Pair<Int, Int>>,
    )

    /**
     * 眼手/射线微颤滤波：
     * - `< 1.2 px` 的静止细颤先暂存进残差（上限 `±2.4 px`），避免视觉高频毛刺；
     * - `1.2–4 px` 的慢速微调按 0.65 输出并保留余量，不丢失慢拖位移；
     * - `>= 4 px` 的常规与快速移动 1:1 零延迟透传。
     */
    fun filterJitter(rawDelta: Float, residual: Float): JitterFilterResult {
        val combined = rawDelta + residual
        val mag = abs(combined)
        return when {
            mag < 1.2f -> JitterFilterResult(
                outputDelta = 0f,
                nextResidual = combined.coerceIn(-2.4f, 2.4f),
            )
            mag < 4f -> {
                val out = combined * 0.65f
                JitterFilterResult(
                    outputDelta = out,
                    nextResidual = combined - out,
                )
            }
            else -> JitterFilterResult(
                outputDelta = combined,
                nextResidual = 0f,
            )
        }
    }

    /** 长按进入浮起态期间对水平微颤滤波累加，防止射线抖动把长按菜单误判成拖动。 */
    fun accumulateArmedDelta(
        rawDelta: Float,
        residual: Float,
        accumulated: Float,
    ): Pair<Float, Float> {
        val filtered = filterJitter(rawDelta, residual)
        return (accumulated + filtered.outputDelta) to filtered.nextResidual
    }

    /**
     * 轨道首尾边界软阻尼夹紧：超界拖动乘 0.15 阻尼且最多超出 [maxRubberPx]，回拉时立即 1:1 响应。
     */
    fun applySoftBounds(
        rawOffset: Float,
        delta: Float,
        minBound: Float,
        maxBound: Float,
        maxRubberPx: Float,
    ): Float {
        val nextRaw = rawOffset + delta
        return when {
            nextRaw < minBound && delta < 0f -> {
                val prevOver = (rawOffset - minBound).coerceAtMost(0f)
                (minBound + prevOver + delta * 0.15f).coerceAtLeast(minBound - maxRubberPx)
            }
            nextRaw > maxBound && delta > 0f -> {
                val prevOver = (rawOffset - maxBound).coerceAtLeast(0f)
                (maxBound + prevOver + delta * 0.15f).coerceAtMost(maxBound + maxRubberPx)
            }
            else -> nextRaw.coerceIn(minBound - maxRubberPx, maxBound + maxRubberPx)
        }
    }

    /**
     * 按 `0.56 × stepPx` 滞回阈值计算连续跨槽位换位及扣减后的相对位移。
     */
    fun computeSwaps(
        currentIndex: Int,
        tabCount: Int,
        rawOffset: Float,
        stepPx: Float,
    ): SwapOutcome {
        if (currentIndex !in 0 until tabCount || tabCount <= 1 || stepPx <= 1f) {
            return SwapOutcome(currentIndex, rawOffset, emptyList())
        }
        val threshold = stepPx * SwapHysteresisRatio
        var idx = currentIndex
        var offset = rawOffset
        val swaps = mutableListOf<Pair<Int, Int>>()
        while (offset > threshold && idx < tabCount - 1) {
            val next = idx + 1
            swaps += idx to next
            idx = next
            offset -= stepPx
        }
        while (offset < -threshold && idx > 0) {
            val prev = idx - 1
            swaps += idx to prev
            idx = prev
            offset += stepPx
        }
        return SwapOutcome(idx, offset, swaps)
    }

    /**
     * 溢出状态下，被拖标签中心进入左右边缘热区时计算平滑自动滚动速度（px/s）。
     */
    fun computeAutoScrollVelocity(
        centerInViewport: Float,
        viewportWidth: Float,
        hotZonePx: Float,
        scrollValue: Int,
        scrollMaxValue: Int,
        maxSpeedPxPerSec: Float,
    ): Float {
        if (viewportWidth <= 1f || hotZonePx <= 0f || scrollMaxValue <= 0) return 0f
        return when {
            centerInViewport < hotZonePx && scrollValue > 0 -> {
                val ratio = ((hotZonePx - centerInViewport) / hotZonePx).coerceIn(0f, 1f)
                -maxSpeedPxPerSec * ratio
            }
            centerInViewport > viewportWidth - hotZonePx && scrollValue < scrollMaxValue -> {
                val ratio = ((centerInViewport - (viewportWidth - hotZonePx)) / hotZonePx).coerceIn(0f, 1f)
                maxSpeedPxPerSec * ratio
            }
            else -> 0f
        }
    }

    /**
     * 校验并返回拖动预览顺序；若标签列表中途发生外部增删导致成员不一致，安全回退原始列表。
     */
    fun <T> resolvePreviewOrder(
        tabs: List<T>,
        previewIds: List<Int>?,
        idOf: (T) -> Int,
    ): List<T> {
        if (previewIds == null || previewIds.size != tabs.size) return tabs
        val byId = tabs.associateBy(idOf)
        if (byId.size != tabs.size) return tabs
        return previewIds.map { id -> byId[id] ?: return tabs }
    }
}
