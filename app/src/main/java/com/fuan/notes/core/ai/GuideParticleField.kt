package com.fuan.notes.core.ai

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

// 引路光的搜索光波（star-map-ai.md 第 3 节）：真 3D 球面扩张搜索冲击波与坐标转换。

/** 一颗要画的光波粒子：中心、半边长（米）、加法颜色（线性 RGB，已乘亮度）。 */
data class GuideDrawnMote(val position: GuideVec, val half: Float, val color: GuideVec)

/**
 * 真 3D 球面扩张光波（Stage 坐标）：从引路光向环绕星域扩散，按三维距离触发星体轻膨微颤。
 */
class GuideWaveField(seed: Int = 20261202) {
    class Ring(
        val origin: GuideVec,
        val start: Double,
        val plan: GuideWaveSweep.Plan,
        val tint: GuideVec,
        val dirs: Array<GuideVec>,
        val lag: FloatArray,
    ) {
        var swept = 0f
    }

    private val rnd = Random(seed)
    val rings = ArrayList<Ring>()
    val isEmpty: Boolean get() = rings.isEmpty()

    fun burst(origin: GuideVec, now: Double, plan: GuideWaveSweep.Plan, tint: GuideVec): Ring {
        val n = WAVE_COUNT
        val golden = PI.toFloat() * (3f - sqrt(5f))
        val dirs = Array(n) { k ->
            val t = (k + 0.5f) / n
            val y = (1f - 2f * t + (rnd.nextFloat() - 0.5f) * 0.02f).coerceIn(-0.999f, 0.999f)
            val r = sqrt(max(1f - y * y, 0f))
            val phi = k * golden + rnd.nextFloat() * 0.25f
            GuideVec(r * cos(phi), y, r * sin(phi)).normalized(GuideVec.UP)
        }
        // 前锋致密壳 + 轻微尾迹层次
        val lag = FloatArray(n) { if (it % 4 == 0) 0.94f + rnd.nextFloat() * 0.05f else 1f }
        return Ring(origin, now, plan, tint, dirs, lag).also { rings += it }
    }

    fun radius(r: Ring, now: Double): Float = WAVE_START_RADIUS + GuideWaveSweep.radius(now - r.start, r.plan.speed)

    fun prune(now: Double) { rings.removeAll { now - it.start >= it.plan.life } }

    fun draw(now: Double, out: (GuideDrawnMote) -> Unit) {
        for (r in rings) {
            val age = now - r.start
            if (age < 0 || age >= r.plan.life) continue
            val t = (age / r.plan.life).toFloat()
            val radius = radius(r, now)
            val grow = max(r.plan.reach * WAVE_SIZE_RATIO / WAVE_SIZE, 1f)
            val half = WAVE_SIZE * (1 + (grow - 1) * t)
            val fade = (1 - t).pow(1.15f)
            val c = r.tint * (WAVE_BRIGHTNESS * fade)
            for (k in r.dirs.indices) {
                val d = r.dirs[k]
                val rk = radius * r.lag[k]
                out(GuideDrawnMote(r.origin + d * rk, half, c))
            }
        }
    }

    fun clear() = rings.clear()

    private companion object {
        /** 每圈光波粒子数（斐波那契球面采样）。 */
        const val WAVE_COUNT = 720
        const val WAVE_SIZE = 0.0024f
        const val WAVE_SIZE_RATIO = 0.0020f
        const val WAVE_START_RADIUS = 0.04f
        const val WAVE_BRIGHTNESS = 0.40f
    }
}

/** Stage 坐标 → 引路光本地坐标（绕竖直轴逆转 yaw 并以 position 为原点）。 */
fun GuideVec.toGuideLocal(position: GuideVec, yaw: Float): GuideVec {
    val d = this - position
    val c = cos(yaw); val s = sin(yaw)
    return GuideVec(d.x * c - d.z * s, d.y, d.x * s + d.z * c)
}
