package com.fuan.notes.core.ai

import kotlin.math.ceil
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sign

// 引路光的光絮（star-map-ai.md 第 3 节，对应 visionOS `GuideParticles`）：形态 → 一组粒子发射参数（纯数据，平台无关）。
// PICO 端在 CPU 粒子场上按这些参数生成各形态粒子分布。
// 要准时的部分（核心呼吸、闪一下、完成的收拢与送出、光波一圈圈）仍是 GuideLightShape 的确定性光点；
// 粒子只负责「光絮」的质感：缓慢旋转、吸入、舒展、拉长。每个粒子寿命 ≤ 1.6 秒，所以形态切换时旧粒子自然散尽，不突变。

data class GuideParticleSpec(
    val shape: Shape,
    /** 发射形状的半径 / 半长（米）。 */
    val extent: Float,
    /** 每秒发出多少颗。 */
    val rate: Float,
    /** 寿命（秒）与随机范围。 */
    val life: Double,
    val lifeVariation: Double,
    /** 粒子大小（面片半边长，米）与到寿命末尾的倍数。 */
    val size: Float,
    val sizeEnd: Float,
    /** 初速（米 / 秒）、方向、散开角（弧度）。 */
    val speed: Float,
    val direction: Direction,
    val spread: Float,
    /** 绕视线轴（z）的旋涡、向中心的吸力、扰动、阻尼。 */
    val vortex: Float,
    val attraction: Float,
    val noise: Float,
    val damping: Float,
    /** 0–1，乘在 tint 上。 */
    val brightness: Float,
    /** 这一套光絮的颜色（线性 RGB，按 AI 阶段取）。颜色在发射时定：阶段一变就换一套发射器，新旧粒子交替时颜色自然过渡。 */
    val tint: GuideVec = GuideLightPalette.WARM,
) {
    sealed class Shape {
        /** 一个点。 */
        data object Point : Shape()
        /** 球面（volume 为真时在球内）。 */
        data class Sphere(val volume: Boolean) : Shape()
        /** 面向用户的圆环（XY 平面）。 */
        data object Ring : Shape()
        /** 横向一条（沿 x）。 */
        data object Bar : Shape()
    }

    sealed class Direction {
        /** 从发射面沿法线向外。 */
        data object Outward : Direction()
        /** 朝一个方向（引路光本地坐标，单位向量）。 */
        data class Toward(val dir: GuideVec) : Direction()
    }

    /** 同一时刻最多活着多少颗（寿命取上限）。 */
    val maxAlive: Int get() = ceil(rate * (life + lifeVariation)).toInt()
}

object GuideParticles {
    /** 一套发射器活着的粒子上限；形态切换时新旧两套会重叠约 1.6 秒，所以总量最多两倍。 */
    const val BUDGET = 90
    /** 最长寿命：形态切换后旧粒子最多再留这么久。 */
    const val MAX_LIFE = 1.6

    /**
     * 这一刻该有的光絮；null = 不发（旧的自然散尽）。`reach`：舒展方向（引路光本地坐标，可空）。
     * 减弱动态效果：速度、旋涡、吸力、扰动都为 0，粒子在原地淡入淡出（只保留明暗变化）。
     */
    fun spec(m: GuideLightMachine, reach: GuideVec?, reduceMotion: Boolean, palette: GuideLightPalette = GuideLightPalette.STANDARD): GuideParticleSpec? {
        val out = GuideParticleSpec.Direction.Outward
        var s: GuideParticleSpec = when (m.form) {
            GuideLightForm.HIDDEN, GuideLightForm.FLASH, GuideLightForm.FINISH, GuideLightForm.SWAY, GuideLightForm.DIM, GuideLightForm.FADE -> return null
            // 听：核心周围一层很淡的微光，几乎不动
            GuideLightForm.BREATHE -> GuideParticleSpec(GuideParticleSpec.Shape.Sphere(true), 0.022f, 16f, 1.5, 0.1, 0.0035f, 0.5f, 0.006f, out, 0f, 0f, 0f, 0.004f, 0.5f, 0.4f)
            // 理解：一圈缓慢旋转的光絮
            GuideLightForm.SWIRL -> GuideParticleSpec(GuideParticleSpec.Shape.Ring, 0.048f, 42f, 1.5, 0.1, 0.0042f, 0.45f, 0.004f, out, 0f, 0.12f, 0.02f, 0.006f, 0.4f, 0.55f)
            // 搜索：光波还在发的时候，核心向外飘出极淡的微尘（光波本身是确定性的圆环）
            GuideLightForm.WAVE -> {
                if (m.waveStart == null || m.waveStop != null) return null
                GuideParticleSpec(GuideParticleSpec.Shape.Sphere(false), 0.03f, 22f, 1.5, 0.1, 0.003f, 0.4f, 0.07f, out, 0f, 0f, 0f, 0.003f, 0.9f, 0.35f)
            }
            // 阅读：光絮从外圈缓缓被吸向核心
            GuideLightForm.INHALE -> GuideParticleSpec(GuideParticleSpec.Shape.Sphere(false), 0.095f, 40f, 1.5, 0.1, 0.0042f, 0.3f, 0f, out, 0f, 0.03f, 0.9f, 0.002f, 1.6f, 0.55f)
            // 整理：更快、更紧的几股旋流
            GuideLightForm.STRANDS -> GuideParticleSpec(GuideParticleSpec.Shape.Ring, 0.055f, 48f, 1.2, 0.1, 0.0038f, 0.35f, 0f, out, 0f, 0.3f, 0.05f, 0.002f, 0.6f, 0.6f)
            // 聚拢 / 聚焦：向目标方向舒展
            GuideLightForm.REACH -> {
                val d = reach?.takeIf { it.length > 1e-4f }?.let { quantize(it.normalized(GuideVec.UP)) } ?: GuideVec.UP
                GuideParticleSpec(GuideParticleSpec.Shape.Point, 0.01f, 40f, 1.4, 0.15, 0.004f, 0.3f, 0.12f, GuideParticleSpec.Direction.Toward(d), 0.22f, 0f, 0f, 0.003f, 1.2f, 0.6f)
            }
            // 书写：横向拉长的一道亮絮
            GuideLightForm.STRETCH -> GuideParticleSpec(GuideParticleSpec.Shape.Bar, 0.07f, 64f, 1.2, 0.1, 0.0045f, 0.5f, 0.004f, out, 0f, 0f, 0f, 0.003f, 0.8f, 0.8f)
        }
        s = s.copy(tint = palette.colors(m.phase).particles)
        if (reduceMotion) s = s.copy(speed = 0f, vortex = 0f, attraction = 0f, noise = 0f)
        return s
    }

    /** 舒展方向取粗一点的格子：目标星在飞时方向会一直变，粗格子才不会每帧重建发射器。 */
    internal fun quantize(v: GuideVec): GuideVec {
        // 四舍五入远离零（同 Swift .toNearestOrAwayFromZero；kotlin.math.round 是银行家舍入）
        fun q(x: Float) = (sign(x * 4.0) * floor(abs(x * 4.0) + 0.5) / 4.0).toFloat()
        val r = GuideVec(q(v.x), q(v.y), q(v.z))
        return r.normalized(GuideVec.UP)
    }
}
