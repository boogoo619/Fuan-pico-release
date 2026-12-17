package com.fuan.notes.core.stereo

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.tan

data class PicoSystemStereoParams(
    val depthM: Float? = null,
    val fovDeg: Float? = null,
    val ipdUm: Float? = null,
    val scale: Float? = null,
    val shift: Float? = null,
)

data class StereoDisparityProfile(
    val nearDispPct: Float,
    val medianDispPct: Float,
    val farDispPct: Float,
    val sampleCount: Int,
    val fromStereoMatching: Boolean,
)

data class StereoComfortPlan(
    val appliedShiftPercent: Float,
    val nearAfterPct: Float,
    val farAfterPct: Float,
    val spanPct: Float,
    val profile: StereoDisparityProfile,
)

/**
 * 方案 A 立体舒适度求解器（纯 Kotlin，可直接 JVM 单测）：
 * 1. 解析 PICO 系统立体照 `picoSystemJson`（`depth/fov/ipd/scale/shift`）；
 * 2. 基于中心主体区域（15%–85%）灰度块匹配（ZSAD + LRC 左右一致性 + 亚像素精化）
 *    与 `p10 / p50 / p90` 抗离群视差分布估计，避免边缘近景杂物带偏整图；
 * 3. 为每张图自动求解 `0–8.0%` 动态水平会聚偏移，将主体前景推入窗后缓冲带同时限制远景正视差上限防外斜发散，
 *    保持各图满画幅展示尺寸一致，不做自动缩窗。
 */
object StereoComfortMath {

    const val MAX_AUTO_SHIFT_PCT = 8.0f
    const val WINDOW_MARGIN_PCT = 0.5f
    const val MAX_FAR_IN_WINDOW_PCT = 5.0f
    const val MAX_FAR_HARD_PCT = 5.6f
    const val MAX_BALANCED_POP_PCT = 1.5f
    const val ROI_MARGIN_FRAC = 0.15f

    fun parsePicoSystemJson(json: String?): PicoSystemStereoParams? {
        val raw = json?.trim()?.takeIf { it.isNotEmpty() && it.startsWith("{") } ?: return null
        val depth = extractJsonFloat(raw, "depth")?.takeIf { it.isFinite() && it > 0f }
        val rawFov = extractJsonFloat(raw, "fov")?.takeIf { it.isFinite() && it > 0f }
        val fovDeg = rawFov?.let { if (it > 360f) it / 1000f else it }?.takeIf { it in 15f..160f }
        val ipdUm = extractJsonFloat(raw, "ipd")?.takeIf { it.isFinite() && it > 0f }
        val scale = extractJsonFloat(raw, "scale")?.takeIf { it.isFinite() && it > 0f }
        val shift = extractJsonFloat(raw, "shift")?.takeIf { it.isFinite() }
        if (depth == null && fovDeg == null && ipdUm == null && scale == null && shift == null) {
            return null
        }
        return PicoSystemStereoParams(
            depthM = depth,
            fovDeg = fovDeg,
            ipdUm = ipdUm,
            scale = scale,
            shift = shift,
        )
    }

    fun rgbToLuma(argb: IntArray): IntArray = IntArray(argb.size) { i ->
        val p = argb[i]
        val r = (p ushr 16) and 0xFF
        val g = (p ushr 8) and 0xFF
        val b = p and 0xFF
        (77 * r + 150 * g + 29 * b) ushr 8
    }

    fun estimateDisparityProfile(
        leftLuma: IntArray,
        rightLuma: IntArray,
        width: Int,
        height: Int,
    ): StereoDisparityProfile? {
        if (width < 48 || height < 48) return null
        if (leftLuma.size != width * height || rightLuma.size != width * height) return null

        val half = 4 // 9x9 patch
        val patchArea = (2 * half + 1) * (2 * half + 1)
        val minDx = -(width * 0.20f).roundToInt().coerceAtLeast(8)
        val maxDx = (width * 0.04f).roundToInt().coerceAtLeast(2)
        val step = (minOf(width, height) / 36).coerceIn(5, 8)

        val xStart = maxOf(half + 2, (width * ROI_MARGIN_FRAC).toInt())
        val xEnd = minOf(width - half - 2, (width * (1f - ROI_MARGIN_FRAC)).toInt())
        val yStart = maxOf(half + 2, (height * ROI_MARGIN_FRAC).toInt())
        val yEnd = minOf(height - half - 2, (height * (1f - ROI_MARGIN_FRAC)).toInt())
        if (xStart >= xEnd || yStart >= yEnd) return null

        val samples = ArrayList<Float>(512)
        val costs = FloatArray(maxDx - minDx + 1)

        var y = yStart
        while (y < yEnd) {
            var x = xStart
            while (x < xEnd) {
                val (lMean, lMad) = patchStats(leftLuma, width, x, y, half)
                if (lMad >= 6.0f) {
                    var bestDx = 0
                    var bestCost = Float.MAX_VALUE
                    var secondCost = Float.MAX_VALUE

                    for (dx in minDx..maxDx) {
                        val rx = x + dx
                        val c = if (rx - half >= 0 && rx + half < width) {
                            zsadPatch(leftLuma, rightLuma, width, x, rx, y, half, lMean)
                        } else {
                            Float.MAX_VALUE
                        }
                        costs[dx - minDx] = c
                        if (c < bestCost) {
                            bestCost = c
                            bestDx = dx
                        }
                    }

                    for (dx in minDx..maxDx) {
                        if (abs(dx - bestDx) >= 3) {
                            val c = costs[dx - minDx]
                            if (c < secondCost) secondCost = c
                        }
                    }

                    if (bestCost < Float.MAX_VALUE * 0.5f &&
                        bestCost < 28f * patchArea &&
                        secondCost >= bestCost * 1.06f
                    ) {
                        val idx = bestDx - minDx
                        val subDx = if (idx > 0 && idx < costs.lastIndex &&
                            costs[idx - 1] < Float.MAX_VALUE * 0.5f &&
                            costs[idx + 1] < Float.MAX_VALUE * 0.5f
                        ) {
                            val c0 = costs[idx - 1]
                            val c1 = costs[idx]
                            val c2 = costs[idx + 1]
                            val denom = 2f * (c0 - 2f * c1 + c2)
                            if (abs(denom) > 1e-4f) {
                                bestDx + ((c0 - c2) / denom).coerceIn(-0.5f, 0.5f)
                            } else {
                                bestDx.toFloat()
                            }
                        } else {
                            bestDx.toFloat()
                        }

                        val rxCenter = x + bestDx
                        if (rxCenter - half >= 0 && rxCenter + half < width) {
                            val (rMean, _) = patchStats(rightLuma, width, rxCenter, y, half)
                            var revBestDx = 0
                            var revBestCost = Float.MAX_VALUE
                            for (rdx in -maxDx..-minDx) {
                                val lx = rxCenter + rdx
                                if (lx - half < 0 || lx + half >= width) continue
                                val c = zsadPatch(rightLuma, leftLuma, width, rxCenter, lx, y, half, rMean)
                                if (c < revBestCost) {
                                    revBestCost = c
                                    revBestDx = rdx
                                }
                            }
                            if (abs(bestDx + revBestDx) <= 1.5f) {
                                samples.add((subDx * 100f) / width.toFloat())
                            }
                        }
                    }
                }
                x += step
            }
            y += step
        }

        if (samples.size < 12) return null
        samples.sort()
        val p10 = samples[(samples.size * 0.10f).toInt().coerceIn(0, samples.lastIndex)]
        val p50 = samples[(samples.size * 0.50f).toInt().coerceIn(0, samples.lastIndex)]
        val p90 = samples[(samples.size * 0.90f).toInt().coerceIn(0, samples.lastIndex)]
        val near = minOf(p10, p50, p90)
        val far = maxOf(p10, p50, p90)
        val med = p50.coerceIn(near, far)
        return StereoDisparityProfile(
            nearDispPct = near,
            medianDispPct = med,
            farDispPct = far,
            sampleCount = samples.size,
            fromStereoMatching = true,
        )
    }

    fun resolveAutoComfortPlan(
        profile: StereoDisparityProfile?,
        metadata: StereoPhotoMetadata?,
    ): StereoComfortPlan {
        val picoParams = parsePicoSystemJson(metadata?.picoSystemJson)
        val effProfile = profile ?: buildFallbackProfile(metadata, picoParams)

        val rawShift = (-effProfile.nearDispPct + WINDOW_MARGIN_PCT).coerceIn(0f, MAX_AUTO_SHIFT_PCT)
        val balancedShift = if (effProfile.farDispPct + rawShift > MAX_FAR_IN_WINDOW_PCT) {
            val balanced = (MAX_FAR_IN_WINDOW_PCT - effProfile.farDispPct)
                .coerceAtLeast(-effProfile.nearDispPct - MAX_BALANCED_POP_PCT)
            minOf(rawShift, balanced).coerceIn(0f, MAX_AUTO_SHIFT_PCT)
        } else {
            rawShift
        }
        val farCeilingShift = (MAX_FAR_HARD_PCT - effProfile.farDispPct).coerceAtLeast(0f)
        val appliedShift = minOf(balancedShift, farCeilingShift).coerceIn(0f, MAX_AUTO_SHIFT_PCT)

        val nearAfter = effProfile.nearDispPct + appliedShift
        val farAfter = effProfile.farDispPct + appliedShift
        val span = (effProfile.farDispPct - effProfile.nearDispPct).coerceAtLeast(0f)
        return StereoComfortPlan(
            appliedShiftPercent = appliedShift,
            nearAfterPct = nearAfter,
            farAfterPct = farAfter,
            spanPct = span,
            profile = effProfile,
        )
    }

    private fun buildFallbackProfile(
        metadata: StereoPhotoMetadata?,
        picoParams: PicoSystemStereoParams?,
    ): StereoDisparityProfile {
        val depthM = picoParams?.depthM
        if (depthM != null && depthM > 0.15f) {
            val fovDeg = picoParams.fovDeg ?: 70.4f
            val ipdM = ((picoParams.ipdUm ?: 64000f).coerceIn(20000f, 90000f)) / 1_000_000.0
            val halfTan = tan(Math.toRadians(fovDeg * 0.5)).coerceAtLeast(0.1)
            val nearPct = (-(ipdM / (2.0 * halfTan * depthM)) * 100.0).toFloat().coerceIn(-13.0f, -0.3f)
            return StereoDisparityProfile(
                nearDispPct = nearPct,
                medianDispPct = nearPct * 0.65f,
                farDispPct = nearPct * 0.30f,
                sampleCount = 0,
                fromStereoMatching = false,
            )
        }
        return when (metadata?.source) {
            StereoPhotoSource.PICO_SYSTEM -> StereoDisparityProfile(
                nearDispPct = -1.5f,
                medianDispPct = -0.8f,
                farDispPct = 0f,
                sampleCount = 0,
                fromStereoMatching = false,
            )
            else -> StereoDisparityProfile(
                nearDispPct = -3.5f,
                medianDispPct = -2.0f,
                farDispPct = -0.5f,
                sampleCount = 0,
                fromStereoMatching = false,
            )
        }
    }

    private fun extractJsonFloat(json: String, key: String): Float? {
        val regex = Regex(""""${Regex.escape(key)}"\s*:\s*([-+]?\d+(?:\.\d+)?(?:[eE][-+]?\d+)?)""")
        val match = regex.find(json) ?: return null
        return match.groupValues.getOrNull(1)?.toFloatOrNull()
    }

    private fun patchStats(luma: IntArray, w: Int, cx: Int, cy: Int, half: Int): Pair<Float, Float> {
        var sum = 0
        var count = 0
        for (py in -half..half) {
            val row = (cy + py) * w
            for (px in -half..half) {
                sum += luma[row + cx + px]
                count++
            }
        }
        val mean = sum.toFloat() / count
        var madSum = 0f
        for (py in -half..half) {
            val row = (cy + py) * w
            for (px in -half..half) {
                madSum += abs(luma[row + cx + px] - mean)
            }
        }
        return mean to (madSum / count)
    }

    private fun zsadPatch(
        a: IntArray,
        b: IntArray,
        w: Int,
        ax: Int,
        bx: Int,
        y: Int,
        half: Int,
        aMean: Float,
    ): Float {
        var bSum = 0
        val count = (2 * half + 1) * (2 * half + 1)
        for (py in -half..half) {
            val row = (y + py) * w
            for (px in -half..half) {
                bSum += b[row + bx + px]
            }
        }
        val bMean = bSum.toFloat() / count
        var sad = 0f
        for (py in -half..half) {
            val row = (y + py) * w
            for (px in -half..half) {
                val da = a[row + ax + px] - aMean
                val db = b[row + bx + px] - bMean
                sad += abs(da - db)
            }
        }
        return sad
    }
}
