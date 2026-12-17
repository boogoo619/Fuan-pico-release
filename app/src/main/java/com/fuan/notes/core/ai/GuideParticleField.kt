package com.fuan.notes.core.ai

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

// 引路光的粒子（star-map-ai.md 第 3 节）：全粒子立体旋流 + 真 3D 球面扩张搜索冲击波。

/** 一颗要画的粒子：中心、半边长（米）、加法颜色（线性 RGB，已乘亮度）。 */
data class GuideDrawnMote(val position: GuideVec, val half: Float, val color: GuideVec)

object GuideParticleTuning {
    /** 核心光点：每秒 120 颗、寿命 0.2 s；柔光：每秒 60 颗、0.35 s。 */
    const val CORE_RATE = 120f
    const val CORE_LIFE = 0.2
    const val GLOW_RATE = 60f
    const val GLOW_LIFE = 0.35
    const val DOT_JITTER = 0.22f
    const val DOT_SIZE = 1.15f
    const val VORTEX_TO_ANGULAR = 12f
    const val MOTE_CAP = GuideParticles.BUDGET * 2
    /** 每圈光波粒子数（斐波那契球面采样）。 */
    const val WAVE_COUNT = 720
    const val WAVE_SIZE = 0.0024f
    const val WAVE_SIZE_RATIO = 0.0020f
    const val WAVE_START_RADIUS = 0.04f
    const val WAVE_BRIGHTNESS = 0.40f
    const val GATHER_ATTRACTION = 20f
    const val GATHER_DAMPING = 6f
}

/**
 * 光点 + 三维光絮（引路光本地坐标）。每帧 [step]，然后 [draw] 取出要画的粒子。
 */
class GuideParticleField(seed: Int = 20261203) {
    private val rnd = Random(seed)

    private class DotMote(val slot: Int, val jitter: GuideVec, val sizeK: Float, val life: Double, var age: Double = 0.0)

    private class Mote(
        var p: GuideVec, var v: GuideVec, val life: Double, var age: Double,
        val size: Float, val sizeEnd: Float, val color: GuideVec,
        var vortex: Float, var attraction: Float, val noise: Float, var damping: Float,
    )

    private class DotSlot(var offset: GuideVec = GuideVec.ZERO, var radius: Float = 0f, var color: GuideVec = GuideVec.ZERO, var active: Boolean = false, var carry: Float = 0f)

    private val dotSlots = HashMap<Int, DotSlot>()
    private val dots = ArrayList<DotMote>()
    private val motes = ArrayList<Mote>()
    private var moteCarry = 0f
    var gathering = false; private set

    val dotCount: Int get() = dots.size
    val moteCount: Int get() = motes.size

    fun step(dt: Double, sprites: List<GuideSprite>, colors: GuideLightColors, alpha: Float, spec: GuideParticleSpec?, gather: Boolean) {
        val d = dt.coerceIn(0.0, 0.1)
        // —— 光点 ——
        for (s in dotSlots.values) s.active = false
        val used = HashMap<GuideSprite.Kind, Int>()
        for (sp in sprites) {
            if (sp.kind == GuideSprite.Kind.RING) continue
            val n = used.getOrDefault(sp.kind, 0)
            used[sp.kind] = n + 1
            val key = sp.kind.ordinal * 100 + n
            val slot = dotSlots.getOrPut(key) { DotSlot() }
            val b = (sp.brightness * alpha).coerceIn(0f, 1f)
            if (b <= 0.002f || sp.radius <= 0f) continue
            val tint = if (sp.kind == GuideSprite.Kind.CORE) colors.core else colors.glow
            slot.offset = sp.offset
            slot.radius = sp.radius
            slot.color = tint * b
            slot.active = true
            val core = sp.kind == GuideSprite.Kind.CORE
            val rate = if (core) GuideParticleTuning.CORE_RATE else GuideParticleTuning.GLOW_RATE
            val life = if (core) GuideParticleTuning.CORE_LIFE else GuideParticleTuning.GLOW_LIFE
            slot.carry += rate * d.toFloat()
            while (slot.carry >= 1f) {
                slot.carry -= 1f
                dots += DotMote(key, randomInBall() * GuideParticleTuning.DOT_JITTER, 0.75f + 0.4f * rnd.nextFloat(), life)
            }
        }
        dots.forEach { it.age += d }
        dots.removeAll { it.age >= it.life }

        // —— 三维立体光絮 ——
        if (gather != gathering) {
            gathering = gather
            if (gather) for (m in motes) { m.attraction = GuideParticleTuning.GATHER_ATTRACTION; m.damping = GuideParticleTuning.GATHER_DAMPING; m.vortex = 0f }
        }
        if (spec != null && !gather) {
            moteCarry += spec.rate * d.toFloat()
            while (moteCarry >= 1f) {
                moteCarry -= 1f
                if (motes.size >= GuideParticleTuning.MOTE_CAP) { motes.removeAt(0) }
                motes += spawn(spec)
            }
        } else moteCarry = 0f
        val df = d.toFloat()
        // 倾斜 3D 旋涡轴（不再纯绕 Z 平面打转，呈现三维轨道流光感）
        val tiltC = cos(0.42f)
        val tiltS = sin(0.42f)
        for (m in motes) {
            m.age += d
            var v = m.v
            if (m.attraction != 0f) v -= m.p * (m.attraction * df)
            if (m.noise != 0f) v += GuideVec(gauss(), gauss(), gauss()) * (m.noise * df)
            if (m.damping != 0f) v *= exp(-m.damping * df)
            var p = m.p + v * df
            if (m.vortex != 0f) {
                val a = m.vortex * GuideParticleTuning.VORTEX_TO_ANGULAR * df
                val c = cos(a); val s = sin(a)
                // 先绕 X 转到局部倾斜平面，绕 Z 旋，再转回
                fun rotTilt(q: GuideVec): GuideVec {
                    val qy = q.y * tiltC + q.z * tiltS
                    val qz = -q.y * tiltS + q.z * tiltC
                    val rx = q.x * c - qy * s
                    val ry = q.x * s + qy * c
                    return GuideVec(rx, ry * tiltC - qz * tiltS, ry * tiltS + qz * tiltC)
                }
                p = rotTilt(p)
                v = rotTilt(v)
            }
            m.p = p
            m.v = v
        }
        motes.removeAll { it.age >= it.life }
    }

    fun draw(moteAlpha: Float, out: (GuideDrawnMote) -> Unit) {
        val counts = HashMap<Int, Int>()
        for (m in dots) counts[m.slot] = (counts[m.slot] ?: 0) + 1
        for (m in dots) {
            val s = dotSlots[m.slot] ?: continue
            if (!s.active) continue
            val k = quickFade(m.age / m.life) / max(counts.getValue(m.slot) * 0.6f, 1f)
            out(GuideDrawnMote(s.offset + m.jitter * s.radius, s.radius * GuideParticleTuning.DOT_SIZE * m.sizeK, s.color * k))
        }
        if (moteAlpha <= 0.001f) return
        for (m in motes) {
            val t = (m.age / m.life).toFloat()
            val k = gradualFade(t) * moteAlpha
            if (k <= 0.001f) continue
            out(GuideDrawnMote(m.p, m.size * (1 + (m.sizeEnd - 1) * t), m.color * k))
        }
    }

    fun clear() {
        dots.clear(); motes.clear(); dotSlots.clear(); moteCarry = 0f; gathering = false
    }

    private fun spawn(s: GuideParticleSpec): Mote {
        val (p, normal) = when (val sh = s.shape) {
            GuideParticleSpec.Shape.Point -> GuideVec.ZERO to randomUnit()
            is GuideParticleSpec.Shape.Sphere -> {
                val dir = randomUnit()
                dir * (s.extent * if (sh.volume) cbrt(rnd.nextFloat()) else 1f) to dir
            }
            GuideParticleSpec.Shape.Ring -> {
                val a = rnd.nextFloat() * 2 * PI.toFloat()
                val tiltZ = sin(a * 2f) * 0.38f
                val radial = GuideVec(cos(a), sin(a), tiltZ).normalized(GuideVec.UP)
                radial * s.extent + randomInBall() * 0.006f to radial
            }
            GuideParticleSpec.Shape.Bar -> GuideVec((rnd.nextFloat() * 2 - 1) * s.extent, (rnd.nextFloat() * 2 - 1) * 0.004f, (rnd.nextFloat() * 2 - 1) * 0.004f) to randomUnit()
        }
        val speed = s.speed * (1 + 0.3f * (rnd.nextFloat() * 2 - 1))
        val dir = when (val d = s.direction) {
            GuideParticleSpec.Direction.Outward -> normal
            is GuideParticleSpec.Direction.Toward -> spread(d.dir, s.spread)
        }
        val life = (s.life + s.lifeVariation * (rnd.nextDouble() * 2 - 1)).coerceAtLeast(0.05)
        val size = s.size * (1 + 0.3f * (rnd.nextFloat() * 2 - 1))
        return Mote(p, dir * speed, life, 0.0, size, s.sizeEnd, s.tint * s.brightness, s.vortex, s.attraction, s.noise, s.damping)
    }

    private fun randomUnit(): GuideVec {
        val u = rnd.nextFloat() * 2 - 1
        val a = rnd.nextFloat() * 2 * PI.toFloat()
        val r = sqrt(1 - u * u)
        return GuideVec(r * cos(a), r * sin(a), u)
    }

    private fun randomInBall(): GuideVec = randomUnit() * cbrt(rnd.nextFloat())

    private fun spread(dir: GuideVec, angle: Float): GuideVec {
        if (angle <= 0f) return dir
        val r = randomUnit()
        return (dir + r * sin(angle * rnd.nextFloat())).normalized(dir)
    }

    private fun gauss(): Float {
        val u = max(rnd.nextFloat(), 1e-6f)
        val v = rnd.nextFloat()
        return sqrt(-2 * kotlin.math.ln(u)) * cos(2 * PI.toFloat() * v)
    }

    companion object {
        fun quickFade(t: Double): Float = (min(t / 0.15, 1.0) * min((1 - t) / 0.15, 1.0)).coerceIn(0.0, 1.0).toFloat()
        fun gradualFade(t: Float): Float = sin(PI.toFloat() * t.coerceIn(0f, 1f))
    }
}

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
        val n = GuideParticleTuning.WAVE_COUNT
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

    fun radius(r: Ring, now: Double): Float = GuideParticleTuning.WAVE_START_RADIUS + GuideWaveSweep.radius(now - r.start, r.plan.speed)

    fun prune(now: Double) { rings.removeAll { now - it.start >= it.plan.life } }

    fun draw(now: Double, out: (GuideDrawnMote) -> Unit) {
        for (r in rings) {
            val age = now - r.start
            if (age < 0 || age >= r.plan.life) continue
            val t = (age / r.plan.life).toFloat()
            val radius = radius(r, now)
            val grow = max(r.plan.reach * GuideParticleTuning.WAVE_SIZE_RATIO / GuideParticleTuning.WAVE_SIZE, 1f)
            val half = GuideParticleTuning.WAVE_SIZE * (1 + (grow - 1) * t)
            val fade = (1 - t).pow(1.15f)
            val c = r.tint * (GuideParticleTuning.WAVE_BRIGHTNESS * fade)
            for (k in r.dirs.indices) {
                val d = r.dirs[k]
                val rk = radius * r.lag[k]
                out(GuideDrawnMote(r.origin + d * rk, half, c))
            }
        }
    }

    fun clear() = rings.clear()
}

/** 引路光本地坐标 → Stage 坐标（绕竖直轴转 yaw，再平移到 position）。 */
fun GuideVec.fromGuideLocal(position: GuideVec, yaw: Float): GuideVec {
    val c = cos(yaw); val s = sin(yaw)
    return GuideVec(position.x + x * c + z * s, position.y + y, position.z - x * s + z * c)
}

/** Stage 坐标 → 引路光本地坐标（[fromGuideLocal] 的逆）。 */
fun GuideVec.toGuideLocal(position: GuideVec, yaw: Float): GuideVec {
    val d = this - position
    val c = cos(yaw); val s = sin(yaw)
    return GuideVec(d.x * c - d.z * s, d.y, d.x * s + d.z * c)
}
