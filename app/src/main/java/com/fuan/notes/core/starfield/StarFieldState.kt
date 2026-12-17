package com.fuan.notes.core.starfield

import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// 星图的状态逻辑：状态叠加三层（含主题星座聚焦）、闲时闪烁调度、进入绽放演出、排布切换飞行。

/**
 * 状态叠加（star-map.md「状态叠加」）：底层（AI 点亮、聚拢 / 聚焦、主题星座聚焦）管亮度和位置；选中层管尺寸档、光环、连线、标题。
 */
object StarFieldOverlay {
    data class Base(
        val relevance: Map<Int, Float>? = null,
        val gathered: Set<Int>? = null,
        val focusedFolder: Set<Int>? = null,
    ) {
        val isActive get() = relevance != null || gathered != null || focusedFolder != null
    }

    data class Appearance(
        var brightness: Float,
        var tier: StarFieldLook.Tier,
        var ring: Boolean,
        var title: Boolean,
        var grow: Float = 1f,
    )

    const val DIMMED = 0.22f
    const val SELECTED_BOOST = 1.25f
    const val HIGHLIGHT_TITLES = 5
    const val AI_DIMMED = 0.20f
    const val FOLDER_DIMMED = 0.20f
    const val HIGHLIGHT_GROW = 1.35f
    const val FOLDER_GROW = 1.12f

    fun appearance(count: Int, selected: Int?, neighbors: List<Int>, base: Base = Base()): List<Appearance> {
        val out = List(count) { Appearance(1f, StarFieldLook.Tier.REST, ring = false, title = false) }
        base.focusedFolder?.let { folder ->
            for (i in 0 until count) {
                if (i in folder) {
                    out[i].brightness = 1f
                    out[i].grow = FOLDER_GROW
                } else {
                    out[i].brightness = FOLDER_DIMMED
                    out[i].grow = 0.92f
                }
            }
        }
        base.relevance?.let { relevance ->
            for (i in 0 until count) {
                val r = relevance[i]
                if (r != null) {
                    out[i].brightness = r
                    out[i].grow = 1 + (HIGHLIGHT_GROW - 1) * r
                } else out[i].brightness = AI_DIMMED
            }
            val top = relevance.entries.sortedWith(compareByDescending<Map.Entry<Int, Float>> { it.value }.thenBy { it.key })
                .take(HIGHLIGHT_TITLES).map { it.key }
            for (i in top) if (i < count) out[i].title = true
        }
        base.gathered?.let { gathered ->
            for (i in 0 until count) if (i !in gathered) {
                out[i].brightness = AI_DIMMED
                out[i].grow = 1f
                out[i].title = false
            }
            for (i in gathered) if (i < count) {
                out[i].tier = StarFieldLook.Tier.LINKED
                out[i].title = true
                out[i].brightness = 1f
                out[i].grow = 1f
            }
        }
        val s = selected ?: return out
        if (s >= count) return out
        val ns = neighbors.toSet()
        if (!base.isActive) {
            for (i in 0 until count) if (i != s && i !in ns) out[i].brightness = DIMMED
            out[s].brightness = SELECTED_BOOST
        }
        for (i in ns) if (i < count) {
            if (out[i].tier < StarFieldLook.Tier.LINKED) out[i].tier = StarFieldLook.Tier.LINKED
            out[i].title = true
        }
        out[s].tier = StarFieldLook.Tier.SELECTED
        out[s].ring = true
        out[s].title = true
        return out
    }

    fun allowsTwinkle(selected: Int?, base: Base = Base()) = selected == null && !base.isActive
}

/**
 * 闲时闪烁的调度：呼吸与轻眨，同时在闪的至多 8%（上限 12 颗），相邻星不同时闪。
 */
class StarFieldTwinkle(val count: Int, val adjacency: List<Set<Int>>, seed: Long = 0x71A57A9L) {
    enum class Kind { BREATHE, BLINK }

    data class Active(val star: Int, val kind: Kind, val start: Double) {
        val duration get() = if (kind == Kind.BREATHE) BREATHE_DURATION else BLINK_DURATION
    }

    val maxConcurrent = maxConcurrent(count)
    private val _active = ArrayList<Active>()
    val active: List<Active> get() = _active
    private val lastStart = HashMap<Int, Double>()
    private var rng: Long = seed or 1L
    private var lastTime: Double? = null
    private var pausedUntil = 0.0
    private var wasEnabled = true

    private fun random(): Double {
        rng = rng xor (rng shl 13); rng = rng xor (rng ushr 7); rng = rng xor (rng shl 17)
        return (rng ushr 11).toDouble() / (1L shl 53).toDouble()
    }

    fun step(now: Double, enabled: Boolean) {
        val dt = lastTime?.let { (now - it).coerceIn(0.0, 0.5) } ?: 0.0
        lastTime = now
        if (!enabled) {
            _active.clear()
            wasEnabled = false
            return
        }
        if (!wasEnabled) {
            wasEnabled = true
            pausedUntil = now + RESUME_DELAY
        }
        _active.removeAll { now - it.start >= it.duration }
        if (now < pausedUntil || count <= 0 || _active.size >= maxConcurrent) return
        if (random() >= RATE * dt) return
        val busy = _active.map { it.star }.toSet()
        repeat(8) {
            val i = (random() * count).toInt() % count
            if (i in busy) return@repeat
            lastStart[i]?.let { if (now - it < MIN_INTERVAL) return@repeat }
            if (adjacency.isNotEmpty() && adjacency[i].any { it in busy }) return@repeat
            val kind = if (random().toFloat() < BLINK_SHARE) Kind.BLINK else Kind.BREATHE
            _active.add(Active(i, kind, now))
            lastStart[i] = now
            return
        }
    }

    fun factors(now: Double): Map<Int, Float> {
        val out = HashMap<Int, Float>()
        for (a in _active) {
            val t = ((now - a.start) / a.duration).coerceIn(0.0, 1.0).toFloat()
            val bump = 0.5f - 0.5f * cos(2 * PI_F * t)
            out[a.star] = if (a.kind == Kind.BREATHE) 1 + BREATHE_GAIN * bump else 1 - BLINK_DEPTH * bump
        }
        return out
    }

    companion object {
        const val BREATHE_DURATION = 3.0
        const val BLINK_DURATION = 0.45
        const val BREATHE_GAIN = 0.2f
        const val BLINK_DEPTH = 0.35f
        const val MIN_INTERVAL = 24.0
        const val RATE = 0.85
        const val BLINK_SHARE = 0.25f
        const val RESUME_DELAY = 3.0

        fun maxConcurrent(count: Int) = if (count <= 0) 0 else min(12, max(2, (count * 0.08f).toInt()))

        /** 相邻 = 有链接，或方向夹角最近的 k 颗。 */
        fun adjacency(positions: List<V3>, neighbors: List<List<Int>>, k: Int = 3): List<Set<Int>> {
            val dirs = positions.map { if (it.length() > 1e-5f) it.normalized() else V3.FORWARD }
            val out = neighbors.map { it.toMutableSet() }
            for (i in dirs.indices) {
                val near = dirs.indices.filter { it != i }.sortedByDescending { dirs[i].dot(dirs[it]) }.take(k)
                for (j in near) { out[i].add(j); out[j].add(i) }
            }
            return out
        }
    }
}

/** 进入绽放演出：暗适应 0.35 s → 星系从凝聚态舒展绽放（总长 ~1.65 s），枢纽星先亮骨架，标签最后淡入。 */
object StarFieldIgnition {
    const val DARK_ADAPT = 0.35
    const val SPARK_START = 0.15
    const val SPARK_SPAN = 1.25
    const val STAR_FADE = 0.38
    const val LABEL_FADE = 0.25
    const val BLOOM_DURATION = 1.15

    fun delays(created: List<Long>, positions: List<V3>): List<Double> {
        val n = created.size
        if (n == 0 || positions.size != n) return emptyList()
        if (n == 1) return listOf(SPARK_START)
        fun ranks(order: List<Int>): DoubleArray {
            val r = DoubleArray(n)
            order.forEachIndexed { k, i -> r[i] = k.toDouble() / (n - 1) }
            return r
        }
        val byTime = ranks((0 until n).sortedWith(compareBy<Int> { created[it] }.thenBy { it }))
        val distance = positions.map { it.length() }
        val byDistance = ranks((0 until n).sortedWith(compareBy<Int> { distance[it] }.thenBy { it }))
        val score = DoubleArray(n) { 0.55 * byTime[it] + 0.45 * byDistance[it] }
        val order = (0 until n).sortedWith(compareBy<Int> { score[it] }.thenBy { it })
        val out = DoubleArray(n)
        order.forEachIndexed { k, i -> out[i] = SPARK_START + k.toDouble() / (n - 1) * (SPARK_SPAN - STAR_FADE) }
        return out.toList()
    }

    val labelsStart get() = SPARK_START + SPARK_SPAN
    val total get() = labelsStart + LABEL_FADE

    fun progress(t: Double, delay: Double): Float = smoothstep(((t - delay) / STAR_FADE).toFloat())

    /** 单颗星进入时的尺寸绽放（0.38 → 1.0）。 */
    fun scale(t: Double, delay: Double): Float {
        val p = progress(t, delay)
        return 0.38f + 0.62f * p
    }

    /** 暗夜观星进入时保持原位静谧暗适应醒来，不再进行径向缩放膨胀。 */
    fun radialBloom(@Suppress("UNUSED_PARAMETER") t: Double, @Suppress("UNUSED_PARAMETER") reduceMotion: Boolean = false): Float = 1f
}

/** 排布切换时的飞行：沿立体弧线飞到新位置，整体约 1 秒。 */
object StarFieldFlight {
    const val DURATION = 0.7
    const val STAGGER_SPAN = 0.3

    fun delays(targets: List<V3>): List<Double> {
        val n = targets.size
        if (n <= 1) return List(n) { 0.0 }
        val order = (0 until n).sortedByDescending { StarFieldLayout.azimuth(targets[it]) }
        val out = DoubleArray(n)
        order.forEachIndexed { k, i -> out[i] = k.toDouble() / (n - 1) * STAGGER_SPAN }
        return out.toList()
    }

    /** 弧线上的点：方向按球面插值、距离线性插值，再向外鼓一点。 */
    fun point(a: V3, b: V3, t: Float): V3 {
        val s = t * t * (3 - 2 * t)
        val ra = a.length()
        val rb = b.length()
        if (ra <= 1e-4f || rb <= 1e-4f) return a + (b - a) * s
        val ua = a / ra
        val ub = b / rb
        val omega = acos(ua.dot(ub).coerceIn(-1f, 1f))
        val dir = if (omega < 1e-3f) (ua + (ub - ua) * s).normalized() else {
            val so = sin(omega)
            ua * (sin((1 - s) * omega) / so) + ub * (sin(s * omega) / so)
        }
        val bulge = 1 + 0.08f * sin(PI_F * s) * min(omega, 1f)
        return dir * (ra + (rb - ra) * s) * bulge
    }

    fun progress(t: Double, delay: Double): Float = ((t - delay) / DURATION).coerceIn(0.0, 1.0).toFloat()

    val total get() = DURATION + STAGGER_SPAN
}
