package com.fuan.notes.core.canvas

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow

/**
 * 画布与桌面沙盘共用的绘制工具枚举。
 */
enum class CanvasDrawTool(val raw: String, val label: String) {
    SELECT("select", "选择"),
    FREEHAND("freehand", "画笔"),
    CIRCLE("circle", "圆形"),
    ARROW("arrow", "箭头"),
    ERASE("erase", "橡皮");

    val isDrawing: Boolean get() = this != SELECT

    val strokeKind: TabletopStrokeKind?
        get() = when (this) {
            FREEHAND -> TabletopStrokeKind.FREEHAND
            CIRCLE -> TabletopStrokeKind.CIRCLE
            ARROW -> TabletopStrokeKind.ARROW
            SELECT, ERASE -> null
        }

    companion object {
        fun of(raw: String?): CanvasDrawTool? = entries.firstOrNull { it.raw == raw }
    }
}

/**
 * 笔迹线宽四档预设（画布坐标系单位，100% 缩放时 1 单位 = 1 dp = 0.5 mm 沙盘物理尺寸）。
 */
enum class StrokeWidthPreset(
    val label: String,
    val width: Double,
    val previewDotDp: Float,
) {
    THIN("细", 3.0, 6f),
    MEDIUM("中", 6.0, 10f),
    THICK("粗", 12.0, 14f),
    EXTRA_THICK("特粗", 20.0, 18f);

    companion object {
        val DEFAULT = MEDIUM

        fun nearest(width: Double): StrokeWidthPreset {
            if (!width.isFinite() || width <= 0.0) return DEFAULT
            return entries.minByOrNull { abs(it.width - width) } ?: DEFAULT
        }
    }
}

/**
 * 线条平滑度四档预设：兼顾实时输入阻尼滤波（EMA）与松手几何后处理（RDP + Chaikin）。
 */
enum class StrokeSmoothing(
    val raw: String,
    val label: String,
    val baseAlpha: Double,
    val rdpEpsilonScreen: Double,
    val chaikinPasses: Int,
) {
    OFF("off", "关", baseAlpha = 1.0, rdpEpsilonScreen = 0.0, chaikinPasses = 0),
    LOW("low", "轻", baseAlpha = 0.55, rdpEpsilonScreen = 0.9, chaikinPasses = 1),
    MEDIUM("medium", "中", baseAlpha = 0.32, rdpEpsilonScreen = 1.8, chaikinPasses = 2),
    HIGH("high", "强", baseAlpha = 0.16, rdpEpsilonScreen = 2.8, chaikinPasses = 2);

    companion object {
        val DEFAULT = MEDIUM

        fun of(raw: String?): StrokeSmoothing = entries.firstOrNull { it.raw == raw } ?: DEFAULT
    }
}

/**
 * 纯函数笔迹平滑、抽稀、清洗与擦除线段采样工具（2D 无限画布与 3D 桌面沙盘共用）。
 */
object StrokeDrawing {

    fun minSpacingForZoom(zoom: Double): Double {
        val z = if (zoom.isFinite() && zoom > 0.0) zoom else 1.0
        return (3.0 / z).coerceIn(1.5, 16.0)
    }

    fun minCircleRadiusForZoom(zoom: Double): Double {
        val z = if (zoom.isFinite() && zoom > 0.0) zoom else 1.0
        return max(2.0, 5.0 / z)
    }

    /** 迭代版 Ramer-Douglas-Peucker 折线抽稀，保留首尾点。 */
    fun simplifyRdp(
        points: List<Pair<Double, Double>>,
        epsilon: Double,
    ): List<Pair<Double, Double>> {
        if (points.size <= 2 || !epsilon.isFinite() || epsilon <= 0.0) return points
        val keep = BooleanArray(points.size)
        keep[0] = true
        keep[points.lastIndex] = true

        val stack = ArrayDeque<Pair<Int, Int>>()
        stack.addLast(0 to points.lastIndex)

        while (stack.isNotEmpty()) {
            val (start, end) = stack.removeLast()
            if (end - start <= 1) continue
            val a = points[start]
            val b = points[end]
            var maxDist = -1.0
            var maxIdx = -1
            for (i in (start + 1) until end) {
                val p = points[i]
                val d = TabletopMath.pointToSegmentDistance(p.first, p.second, a.first, a.second, b.first, b.second)
                if (d > maxDist) {
                    maxDist = d
                    maxIdx = i
                }
            }
            if (maxIdx > start && maxDist > epsilon) {
                keep[maxIdx] = true
                stack.addLast(start to maxIdx)
                stack.addLast(maxIdx to end)
            }
        }

        val out = ArrayList<Pair<Double, Double>>(points.size)
        for (i in points.indices) {
            if (keep[i]) out += points[i]
        }
        return out
    }

    /** 保端点 Chaikin 切角曲线细分：严格保持首尾两点不动，内角按 0.25 / 0.75 平滑圆润。 */
    fun chaikinSmooth(
        points: List<Pair<Double, Double>>,
        passes: Int,
        maxPoints: Int = 600,
    ): List<Pair<Double, Double>> {
        if (points.size < 3 || passes <= 0) return points
        var cur = points
        repeat(passes) {
            if (cur.size < 3 || cur.size >= maxPoints) return cur
            val next = ArrayList<Pair<Double, Double>>(minOf(maxPoints, cur.size * 2))
            next += cur.first()
            for (i in 0 until cur.lastIndex) {
                val a = cur[i]
                val b = cur[i + 1]
                val q = (0.75 * a.first + 0.25 * b.first) to (0.75 * a.second + 0.25 * b.second)
                val r = (0.25 * a.first + 0.75 * b.first) to (0.25 * a.second + 0.75 * b.second)
                if (i > 0) next += q
                if (i < cur.lastIndex - 1) next += r
            }
            next += cur.last()
            cur = next
        }
        return cur
    }

    /** 过滤非有限点、规整坐标精度（两位小数，消除 `-0.0`）并去除相邻极近重复点。 */
    fun sanitizeStrokePoints(points: List<Pair<Double, Double>>): List<Pair<Double, Double>> {
        if (points.isEmpty()) return emptyList()
        val out = ArrayList<Pair<Double, Double>>(points.size)
        for ((rx, ry) in points) {
            if (!rx.isFinite() || !ry.isFinite()) continue
            val x = roundCoord(rx)
            val y = roundCoord(ry)
            val last = out.lastOrNull()
            if (last == null || hypot(x - last.first, y - last.second) >= 1e-3) {
                out += x to y
            }
        }
        return out
    }

    /** 橡皮擦连续线段采样：按步长 [step] 插值生成途经点（必含终点），避免快速划过细笔迹漏擦。 */
    fun sampleEraseSegment(
        from: Pair<Double, Double>,
        to: Pair<Double, Double>,
        step: Double,
    ): List<Pair<Double, Double>> {
        if (!to.first.isFinite() || !to.second.isFinite()) return emptyList()
        if (!from.first.isFinite() || !from.second.isFinite()) return listOf(to)
        val dist = hypot(to.first - from.first, to.second - from.second)
        val safeStep = if (step.isFinite() && step > 0.0) step else 8.0
        val count = ceil(dist / safeStep).toInt().coerceIn(1, 64)
        val out = ArrayList<Pair<Double, Double>>(count)
        for (i in 1..count) {
            val t = i.toDouble() / count
            out += (from.first + (to.first - from.first) * t) to (from.second + (to.second - from.second) * t)
        }
        return out
    }

    private fun roundCoord(v: Double): Double {
        val r = roundHalfAway(v * 100.0) / 100.0
        return if (r == 0.0) 0.0 else r
    }
}

/**
 * 单次手绘笔迹的实时滤波与落笔后处理状态机。
 */
class LiveStrokeFilter(
    val smoothing: StrokeSmoothing,
    val zoom: Double,
) {
    private val safeZoom = if (zoom.isFinite() && zoom > 0.0) zoom else 1.0
    private val minSpacing = StrokeDrawing.minSpacingForZoom(safeZoom)

    private var initialized = false
    private var filteredX = 0.0
    private var filteredY = 0.0
    private var lastRaw: Pair<Double, Double>? = null
    private var lastTimeMs = 0L
    private val samples = ArrayList<Pair<Double, Double>>(64)

    fun start(pt: Pair<Double, Double>, timeMs: Long): Boolean {
        if (!pt.first.isFinite() || !pt.second.isFinite()) return false
        initialized = true
        filteredX = pt.first
        filteredY = pt.second
        lastRaw = pt
        lastTimeMs = timeMs
        samples.clear()
        samples += pt
        return true
    }

    fun move(raw: Pair<Double, Double>, timeMs: Long): Boolean {
        if (!raw.first.isFinite() || !raw.second.isFinite()) return false
        if (!initialized) return start(raw, timeMs)

        lastRaw = raw
        val dtSec = if (timeMs > lastTimeMs) {
            ((timeMs - lastTimeMs) / 1000.0).coerceIn(0.004, 0.08)
        } else {
            1.0 / 60.0
        }
        lastTimeMs = timeMs

        if (smoothing == StrokeSmoothing.OFF) {
            filteredX = raw.first
            filteredY = raw.second
        } else {
            val speedScreen = (hypot(raw.first - filteredX, raw.second - filteredY) * safeZoom) / dtSec
            val speedBoost = (speedScreen / 4000.0).coerceIn(0.0, 0.14)
            val adjBase = (smoothing.baseAlpha + speedBoost).coerceIn(0.05, 0.95)
            val alpha = 1.0 - (1.0 - adjBase).pow(dtSec / (1.0 / 60.0))
            filteredX += (raw.first - filteredX) * alpha
            filteredY += (raw.second - filteredY) * alpha
        }

        val candidate = filteredX to filteredY
        val last = samples.last()
        if (hypot(candidate.first - last.first, candidate.second - last.second) >= minSpacing) {
            samples += candidate
            return true
        }
        return false
    }

    fun previewPoints(): List<Pair<Double, Double>> {
        if (smoothing == StrokeSmoothing.OFF || samples.size < 3) return samples.toList()
        return StrokeDrawing.chaikinSmooth(samples, passes = 1)
    }

    fun finish(): List<Pair<Double, Double>> {
        if (samples.isEmpty()) return emptyList()
        val tail = lastRaw
        if (tail != null) {
            if (smoothing == StrokeSmoothing.OFF) {
                if (hypot(tail.first - samples.last().first, tail.second - samples.last().second) >= minSpacing * 0.5) {
                    samples += tail
                }
            } else {
                val stepAlpha = (smoothing.baseAlpha * 1.35).coerceAtMost(0.75)
                repeat(2) {
                    filteredX += (tail.first - filteredX) * stepAlpha
                    filteredY += (tail.second - filteredY) * stepAlpha
                    val pt = filteredX to filteredY
                    val last = samples.last()
                    if (hypot(pt.first - last.first, pt.second - last.second) >= minSpacing * 0.5) {
                        samples += pt
                    }
                }
            }
        }
        if (smoothing == StrokeSmoothing.OFF || samples.size < 3) {
            return StrokeDrawing.sanitizeStrokePoints(samples)
        }
        val epsilon = (smoothing.rdpEpsilonScreen / safeZoom).coerceIn(0.5, 24.0)
        val simplified = StrokeDrawing.simplifyRdp(samples, epsilon)
        val smoothed = StrokeDrawing.chaikinSmooth(simplified, passes = smoothing.chaikinPasses)
        return StrokeDrawing.sanitizeStrokePoints(smoothed)
    }
}
