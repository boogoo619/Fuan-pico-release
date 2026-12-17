package com.fuan.notes.core.stereo

import kotlin.math.atan
import kotlin.math.roundToInt
import kotlin.math.tan

data class CropRect(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
) {
    val right: Int get() = left + width
    val bottom: Int get() = top + height
}

/**
 * 取景框 1:1 所见即所得裁切计算：
 * 对齐 `960×720 dp` 取景面板（四周 `42 dp` 内边距下，受高度约束 `636 dp` 得出严格 `4:3` 框宽 `848 dp`，占 `848/960`）、
 * 文档模式 `3:4` 竖框（默认与景物框等高 `DOC_HEIGHT_IN_SCENE_FRAC = 1.0f`）
 * 以及 `panelHFovDeg = rawHFovDeg.coerceIn(42f, 62f)`。
 */
object ViewfinderCropMath {
    const val PANEL_WIDTH_DP = 960f
    const val PANEL_HEIGHT_DP = 720f
    const val PANEL_PADDING_DP = 42f
    const val SCENE_FRAME_HEIGHT_DP = PANEL_HEIGHT_DP - PANEL_PADDING_DP * 2f // 636f
    const val SCENE_FRAME_WIDTH_DP = SCENE_FRAME_HEIGHT_DP * 4f / 3f // 848f (<= 876f)
    const val SCENE_FRAME_WIDTH_FRAC = SCENE_FRAME_WIDTH_DP / PANEL_WIDTH_DP // 0.8833333f
    const val DOC_HEIGHT_IN_SCENE_FRAC = 1.0f

    private const val DEFAULT_HFOV_DEG = 76.35f
    private const val DEFAULT_VFOV_DEG = 76.35f
    private const val DEG_TO_RAD = Math.PI / 180.0

    fun computeWysiwygCropRect(
        imageWidth: Int,
        imageHeight: Int,
        fx: Float,
        fy: Float,
        cx: Float,
        cy: Float,
        mode: StereoCaptureMode,
        docHeightInSceneFrac: Float = DOC_HEIGHT_IN_SCENE_FRAC,
    ): CropRect {
        val w = imageWidth.coerceAtLeast(2)
        val h = imageHeight.coerceAtLeast(2)

        val validIntrinsics = fx.isFinite() && fy.isFinite() && fx > 1f && fy > 1f
        val effFx = if (validIntrinsics) fx else (w / (2.0 * tan(DEFAULT_HFOV_DEG * DEG_TO_RAD / 2.0))).toFloat()
        val effFy = if (validIntrinsics) fy else (h / (2.0 * tan(DEFAULT_VFOV_DEG * DEG_TO_RAD / 2.0))).toFloat()
        val effCx = if (validIntrinsics && cx.isFinite() && cx > 0f && cx < w) cx else w * 0.5f
        val effCy = if (validIntrinsics && cy.isFinite() && cy > 0f && cy < h) cy else h * 0.5f

        val rawHFovDeg = (2.0 * atan(w / (2.0 * effFx)) / DEG_TO_RAD).toFloat()
        val panelHFovDeg = rawHFovDeg.coerceIn(42f, 62f)
        val sceneHalfTan = tan(panelHFovDeg * DEG_TO_RAD / 2.0) * SCENE_FRAME_WIDTH_FRAC

        var cropW: Int
        var cropH: Int
        when (mode) {
            StereoCaptureMode.SCENE -> {
                val rawW = (2.0 * effFx * sceneHalfTan).roundToInt().coerceIn(8, w)
                val maxWByHeight = (h * 4) / 3
                cropW = rawW.coerceAtMost(maxWByHeight).coerceAtMost(w)
                cropW = evenFloor(cropW, 8).coerceAtMost(w)
                cropH = evenFloor((cropW * 3) / 4, 6).coerceAtMost(h)
                // 反推精确 4:3 偶数尺寸
                cropW = ((cropH * 4) / 3).let { if (it % 2 != 0) it - 1 else it }.coerceIn(8, w)
            }
            StereoCaptureMode.DOCUMENT -> {
                val safeDocFrac = if (docHeightInSceneFrac.isFinite()) docHeightInSceneFrac.coerceIn(0.2f, 1.5f) else DOC_HEIGHT_IN_SCENE_FRAC
                val rawH = (2.0 * effFy * sceneHalfTan * 0.75 * safeDocFrac)
                    .roundToInt()
                    .coerceIn(8, h)
                val maxHByWidth = (w * 4) / 3
                cropH = rawH.coerceAtMost(maxHByWidth).coerceAtMost(h)
                cropH = evenFloor(cropH, 8).coerceAtMost(h)
                cropW = evenFloor((cropH * 3) / 4, 6).coerceAtMost(w)
                cropH = ((cropW * 4) / 3).let { if (it % 2 != 0) it - 1 else it }.coerceIn(8, h)
            }
        }

        val left = (effCx - cropW * 0.5f).roundToInt().coerceIn(0, (w - cropW).coerceAtLeast(0))
        val top = (effCy - cropH * 0.5f).roundToInt().coerceIn(0, (h - cropH).coerceAtLeast(0))
        return CropRect(left = left, top = top, width = cropW, height = cropH)
    }

    private fun evenFloor(v: Int, minVal: Int): Int {
        val clamped = v.coerceAtLeast(minVal)
        return if (clamped % 2 == 0) clamped else (clamped - 1).coerceAtLeast(minVal)
    }
}
