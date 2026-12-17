package com.fuan.notes.core.stereo

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class StereoCropRects(
    val leftStartX: Int,
    val leftEndX: Int,
    val rightStartX: Int,
    val rightEndX: Int,
    val eyeWidth: Int,
    val height: Int,
)

object StereoDisplayMath {

    const val DEFAULT_MAX_DISPLAY_EYE_SIDE = 1600
    const val DEFAULT_SOFT_BORDER_FRAC = 0.07f
    const val DEFAULT_SOFT_CORNER_RADIUS = 0.11f

    fun computeDisplayEyeSize(
        srcWidth: Int,
        srcHeight: Int,
        maxEyeLongSide: Int = DEFAULT_MAX_DISPLAY_EYE_SIDE,
    ): Pair<Int, Int> {
        val safeW = srcWidth.coerceAtLeast(2)
        val safeH = srcHeight.coerceAtLeast(2)
        val cap = maxEyeLongSide.coerceAtLeast(2)
        val longSide = maxOf(safeW, safeH)
        if (longSide <= cap) return srcWidth to srcHeight

        val evenCap = (cap / 2) * 2
        return if (safeW >= safeH) {
            val scaledH = ((safeH.toDouble() * evenCap / safeW) / 2.0).roundToInt() * 2
            evenCap to scaledH.coerceIn(2, evenCap)
        } else {
            val scaledW = ((safeW.toDouble() * evenCap / safeH) / 2.0).roundToInt() * 2
            scaledW.coerceIn(2, evenCap) to evenCap
        }
    }

    fun computeConvergenceCrops(width: Int, height: Int, shiftPercent: Float): StereoCropRects {
        val safeW = width.coerceAtLeast(1)
        val safeH = height.coerceAtLeast(1)
        val clampedPct = if (shiftPercent.isFinite()) shiftPercent.coerceIn(0f, 15f) else 0f
        val shiftPx = (safeW * (clampedPct / 100f)).roundToInt().coerceIn(0, safeW / 5)
        val eyeWidth = (safeW - shiftPx).coerceAtLeast(1)
        return StereoCropRects(
            leftStartX = shiftPx,
            leftEndX = shiftPx + eyeWidth,
            rightStartX = 0,
            rightEndX = eyeWidth,
            eyeWidth = eyeWidth,
            height = safeH,
        )
    }

    fun buildToneLut(mode: StereoToneMode): IntArray = IntArray(256) { i ->
        when (mode) {
            StereoToneMode.RAW -> i
            StereoToneMode.SRGB_LIFT -> {
                val c = i / 255.0
                val out = if (c <= 0.0031308) {
                    12.92 * c
                } else {
                    1.055 * c.pow(1.0 / 2.4) - 0.055
                }
                (out * 255.0).roundToInt().coerceIn(0, 255)
            }
            StereoToneMode.MILD_LIFT -> {
                val c = i / 255.0
                (c.pow(1.0 / 1.55) * 255.0).roundToInt().coerceIn(0, 255)
            }
        }
    }

    fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /**
     * 计算单眼归一化坐标 `(nx, ny) ∈ [0, 1]^2` 在圆角矩形柔边过渡带内的进度 `[0, 1]`：
     * 按短边归一化（默认 `aspect = eyeWidth / height`），使四边柔边像素宽度相等、四角为正圆弧；
     * 中心安全区为 `0f`，四角与四边边界处平滑过渡至 `1f`。
     */
    fun roundedRectEdgeProgress(
        nx: Float,
        ny: Float,
        borderFrac: Float = DEFAULT_SOFT_BORDER_FRAC,
        cornerRadius: Float = DEFAULT_SOFT_CORNER_RADIUS,
        aspect: Float = 1f,
    ): Float {
        val safeAspect = if (aspect.isFinite() && aspect > 1e-3f) aspect else 1f
        val halfW = if (safeAspect >= 1f) 0.5f * safeAspect else 0.5f
        val halfH = if (safeAspect >= 1f) 0.5f else 0.5f / safeAspect
        val px = (nx - 0.5f) * 2f * halfW
        val py = (ny - 0.5f) * 2f * halfH
        val r = cornerRadius.coerceIn(0f, 0.5f)
        val dx = abs(px) - (halfW - r)
        val dy = abs(py) - (halfH - r)
        val outDist = if (dx > 0f && dy > 0f) sqrt(dx * dx + dy * dy) else maxOf(dx, dy)
        val innerStart = (r - borderFrac).coerceAtLeast(0f)
        return ((outDist - innerStart) / borderFrac.coerceAtLeast(1e-4f)).coerceIn(0f, 1f)
    }

    /** 先在过渡带前段快速柔焦（72% 处达到完全柔焦），削弱边缘高频双眼竞争。 */
    fun edgeBlurMix(edgeProgress: Float): Float = smoothstep(0.0f, 0.72f, edgeProgress)

    /** 保留前段纯柔焦过渡后，再平滑淡出至透明，避免硬边或突兀消失。 */
    fun edgeOpacity(edgeProgress: Float): Float = 1f - smoothstep(0.20f, 1.0f, edgeProgress)

    /**
     * 计算第 [y] 行中严格位于中心安全区内的半开列区间 `[startX, endX)`，
     * 区间内每个像素保证 `roundedRectEdgeProgress == 0f`，可在合成时直接查表跳过柔焦采样。
     */
    fun safeInteriorXBounds(
        y: Int,
        eyeWidth: Int,
        height: Int,
        borderFrac: Float = DEFAULT_SOFT_BORDER_FRAC,
        cornerRadius: Float = DEFAULT_SOFT_CORNER_RADIUS,
    ): Pair<Int, Int> {
        if (eyeWidth <= 2 || height <= 2) return 0 to 0
        val safeAspect = eyeWidth.toFloat() / height.toFloat()
        val halfW = if (safeAspect >= 1f) 0.5f * safeAspect else 0.5f
        val halfH = if (safeAspect >= 1f) 0.5f else 0.5f / safeAspect
        val r = cornerRadius.coerceIn(0f, 0.5f)
        val innerStart = (r - borderFrac).coerceAtLeast(0f)
        val ny = (y + 0.5f) / height
        val py = (ny - 0.5f) * 2f * halfH
        val dy = abs(py) - (halfH - r)
        if (dy >= innerStart) return 0 to 0

        val maxDx = if (dy <= 0f) {
            innerStart
        } else {
            sqrt((innerStart * innerStart - dy * dy).coerceAtLeast(0f))
        }
        val halfSafeNx = ((halfW - r) + maxDx) / (2f * halfW)
        if (halfSafeNx <= 0f) return 0 to 0

        val rawStart = ceil(((0.5f - halfSafeNx) * eyeWidth - 0.5f).toDouble()).toInt() + 1
        val rawEnd = floor(((0.5f + halfSafeNx) * eyeWidth - 0.5f).toDouble()).toInt()
        val startX = rawStart.coerceIn(0, eyeWidth)
        val endX = rawEnd.coerceIn(0, eyeWidth)
        return if (startX < endX) startX to endX else 0 to 0
    }

    /**
     * 先在原始线性能量域乘以透明度 [opacity]，再经过逆伽马 [lut]：
     * 配合 `Bitmap.copyPixelsFromBuffer` 直接写入预乘像素，确保经空间渲染端 sRGB→Linear 解码后能量守恒，消除黑边。
     */
    fun premultiplyChannelWithLut(channel0to255: Float, opacity: Float, lut: IntArray?): Int {
        val premul = (channel0to255 * opacity.coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
        return lut?.get(premul) ?: premul
    }
}
