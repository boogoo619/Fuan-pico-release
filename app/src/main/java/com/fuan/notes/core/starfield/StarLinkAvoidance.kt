package com.fuan.notes.core.starfield

import kotlin.math.max
import kotlin.math.sqrt

/**
 * 3D 连线头显避让与近眼安全球柔隐（局部坐标；世界半径由调用方按 `seaPose.scale` 缩放传入）。
 */
object StarLinkAvoidance {
    const val WORLD_AVOID_RADIUS = 1.05f
    const val WORLD_FADE_INNER = 0.72f
    const val WORLD_FADE_OUTER = 1.15f

    /** 默认美学二次贝塞尔控制点（向外与略上方轻拱）。 */
    fun baseControlPoint(from: V3, to: V3): V3 {
        val mid = (from + to) * 0.5f
        val len = from.distance(to)
        val archOut = if (mid.lengthSquared() > 1e-5f) mid.normalized() else V3.UP
        val dir = (archOut + V3(0f, 0.35f, 0f)).normalized()
        return mid + dir * (len * 0.12f)
    }

    fun bezier(p0: V3, p1: V3, p2: V3, t: Float): V3 {
        val u = 1f - t
        return p0 * (u * u) + p1 * (2f * u * t) + p2 * (t * t)
    }

    /**
     * 计算避让头显安全球的二次贝塞尔控制点：
     * 不穿头时保持 [baseControlPoint] 原样；若采样点进入 [avoidRadius]，优先朝上方穹顶外拱推离。
     */
    fun controlPoint(from: V3, to: V3, eye: V3, avoidRadius: Float): V3 {
        val baseCtrl = baseControlPoint(from, to)
        if (avoidRadius <= 0f) return baseCtrl
        val chord = to - from
        val len = chord.length()
        if (len < 1e-4f) return baseCtrl
        val abDir = chord / len
        val maxPush = len * 0.85f

        var ctrl = baseCtrl
        var totalPush = 0f
        for (iter in 0 until 2) {
            var minDist = Float.MAX_VALUE
            var tMin = 0.5f
            var pMin = ctrl
            for (s in 1..9) {
                val t = s * 0.1f
                val p = bezier(from, ctrl, to, t)
                val d = p.distance(eye)
                if (d < minDist) {
                    minDist = d
                    tMin = t
                    pMin = p
                }
            }
            if (minDist >= avoidRadius) break

            val away = pMin - eye
            val perp = away - abDir * away.dot(abDir)
            val pushDir = if (perp.length() > 0.15f * avoidRadius) {
                val blended = (perp.normalized() * 0.65f + V3.UP * 0.75f).normalized()
                if (blended.y >= 0.25f) {
                    blended
                } else {
                    val hLen = sqrt(blended.x * blended.x + blended.z * blended.z)
                    if (hLen > 1e-6f) {
                        val hScale = sqrt(1f - 0.25f * 0.25f) / hLen
                        V3(blended.x * hScale, 0.25f, blended.z * hScale)
                    } else {
                        V3.UP
                    }
                }
            } else {
                val upPerp = V3.UP - abDir * V3.UP.dot(abDir)
                if (upPerp.lengthSquared() > 1e-6f) upPerp.normalized() else V3(1f, 0f, 0f)
            }

            val tc = tMin.coerceIn(0.15f, 0.85f)
            val w = (2f * tc * (1f - tc)).coerceAtLeast(0.35f)
            val rawStep = (avoidRadius - minDist) / w + 0.12f * avoidRadius
            val step = rawStep.coerceAtMost(maxPush - totalPush)
            if (step <= 1e-5f) break
            ctrl = ctrl + pushDir * step
            totalPush += step
        }
        return ctrl
    }

    /** 近眼安全球柔隐因子：`d <= fadeInner` 返回 `0f`，`d >= fadeOuter` 返回 `1f`。 */
    fun eyeFade(point: V3, eye: V3, fadeInner: Float, fadeOuter: Float): Float {
        val d = point.distance(eye)
        return smoothstep((d - fadeInner) / max(fadeOuter - fadeInner, 1e-4f))
    }
}
