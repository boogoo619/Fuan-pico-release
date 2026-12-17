package com.fuan.notes.core.ai

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

// 引路光（docs/features/star-map-ai.md 第 3 节，visionOS `GuideLight.swift`）：AI 在星空里的化身。平时不出现，开始说话时在
// 视野正前方偏下约 1 m 亮起，形态表示 AI 当前在做什么，做完淡出。它是整个空间里唯一的视觉重心，其余动效都比它弱。
// 这里是纯逻辑：事件 → 形态 / 短语 / 光波 / 声音提示（GuideLightMachine），形态 + 时间 → 几个发光小片的位置与亮度
// （GuideLightShape），按阶段取色（GuideLightPalette），水平光波扫过星（GuideWaveSweep）。App 只负责画出来。
// 数值与 visionOS 相同（平台实现值，真机再调）。

/** 引路光用的三维向量（米；x 右、y 上、z 朝向用户）。与 SDK 的 Vector3 互转只在界面层做。 */
data class GuideVec(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: GuideVec) = GuideVec(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: GuideVec) = GuideVec(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = GuideVec(x * s, y * s, z * s)
    val length: Float get() = sqrt(x * x + y * y + z * z)
    fun normalized(fallback: GuideVec): GuideVec = if (length > 1e-4f) this * (1f / length) else fallback

    companion object {
        val ZERO = GuideVec(0f, 0f, 0f)
        val UP = GuideVec(0f, 1f, 0f)
        val FORWARD = GuideVec(0f, 0f, -1f)
    }
}

/** 引路光的形态（第 3 节表格的「引路光」一列）。 */
enum class GuideLightForm {
    HIDDEN,
    /** 听：随说话的音量轻轻起伏，像呼吸。 */
    BREATHE,
    /** 理解：缓慢旋转的光絮。 */
    SWIRL,
    /** 搜索：向外发出一圈很淡的扩散光波（光波跟着结果走）。 */
    WAVE,
    /** 阅读：缓慢吸入。 */
    INHALE,
    /** 整理：分成几股旋转的光。 */
    STRANDS,
    /** 聚拢 / 聚焦：光絮向目标方向舒展。 */
    REACH,
    /** 写标签：闪一下。 */
    FLASH,
    /** 书写：光絮拉长、发亮。 */
    STRETCH,
    /** 完成：收拢成一点，向结果的方向轻轻一送，然后消散。 */
    FINISH,
    /** 没找到 / 没听清：暗下来、轻轻摇晃。 */
    SWAY,
    /** 出错 / 先做到这里：暗下来。 */
    DIM,
    /** 用户点了停止：直接淡出。 */
    FADE;

    /** 收尾的形态：播完就消失。 */
    val isEnding: Boolean get() = this == FINISH || this == SWAY || this == DIM || this == FADE

    /** 收尾形态从开始到完全消失要多久（秒）。 */
    val endDuration: Double
        get() = when (this) {
            FINISH -> GuideLightTuning.FINISH
            SWAY, DIM -> GuideLightTuning.HOLD + GuideLightTuning.FADE_OUT
            FADE -> GuideLightTuning.STOP_FADE
            else -> 0.0
        }

    companion object {
        fun of(phase: AgentPhase): GuideLightForm = when (phase) {
            AgentPhase.IDLE -> HIDDEN
            AgentPhase.LISTENING -> BREATHE
            AgentPhase.UNDERSTANDING -> SWIRL
            AgentPhase.SEARCHING -> WAVE
            AgentPhase.READING -> INHALE
            AgentPhase.ORGANIZING -> STRANDS
            AgentPhase.MOVING -> REACH
            AgentPhase.TAGGING -> FLASH
            AgentPhase.WRITING -> STRETCH
            AgentPhase.DONE -> FINISH
            AgentPhase.NOT_FOUND, AgentPhase.DID_NOT_HEAR -> SWAY
            AgentPhase.FAILED, AgentPhase.STEP_LIMIT -> DIM
            AgentPhase.STOPPED -> FADE
        }
    }
}

object GuideLightTuning {
    /** 位置：视野正前方约 0.9 m、低于眼睛约 0.34 m（「偏下」；在卡片下沿之下，不挡卡片中部）。 */
    const val DISTANCE = 0.9f
    const val DROP = 0.34f
    /** 预览卡开着时再往下让一点（预览卡在面前约 1 m，下沿约在眼下 0.36 m）。 */
    const val DROP_UNDER_PREVIEW = 0.42f
    /** 展开控制台面板时上浮到抽屉正上方，避免丝带与下方短语被抽屉遮挡。 */
    const val DISTANCE_ABOVE_DOCK_DRAWER = 0.85f
    const val DROP_ABOVE_DOCK_DRAWER = 0.21f
    /** 出现淡入、收尾时停留、淡出、停止时淡出（秒）。 */
    const val APPEAR = 0.3
    const val HOLD = 1.6
    const val FADE_OUT = 0.5
    const val STOP_FADE = 0.4
    /** 完成：收拢 0.35 秒、送出 0.6 秒。 */
    const val GATHER_IN = 0.35
    const val SEND_OUT = 0.6
    const val FINISH = GATHER_IN + SEND_OUT
    /** 短语：停留约 1.5 秒（收尾与小提示），淡入淡出 0.25 秒。 */
    const val PHRASE_HOLD = 1.5
    const val PHRASE_FADE = 0.25
    /** 听的时候星空压暗到这么多（「像屏住呼吸」）。 */
    const val LISTENING_SKY_DIM = 0.72f
    /** 光波：每隔这么久发一圈，每圈活这么久（引路光身边的小圈）。 */
    const val WAVE_EVERY = 1.3
    const val WAVE_LIFE = 1.9
    /**
     * 搜索光波：一圈细粒子光环在水平面上从引路光向外放大，扫过前方远处的星。
     * 扩散距离随星海变化：扫到此刻最远的笔记星再往外 WAVE_MARGIN 才淡尽（[GuideWaveSweep.plan]）。
     * 速度至少 WAVE_SPEED；最远的星很远时加快，一圈最多约 WAVE_MAX_SWEEP 秒扫完。
     */
    const val WAVE_SPEED = 2.6f
    const val WAVE_MARGIN = 0.8f
    const val WAVE_MAX_SWEEP = 3.2
    /** 扫得再远也只到这么远（米，防止星海被推得极远时一圈活很久）。 */
    const val WAVE_MAX_REACH = 60f
    /** 光波经过一颗星时那颗星轻轻一颤：时长（秒）、亮度起伏。 */
    const val QUIVER_DURATION = 0.3
    const val QUIVER_AMOUNT = 0.5f
    /** 音量的平滑（一阶跟随时间常数，秒）。 */
    const val AUDIO_TAU = 0.12
}

/** 只在引路光出现、完成时各响一声（第 3 节「声音」）。 */
enum class GuideLightCue { APPEAR_SOUND, DONE_SOUND }

/** 事件 → 引路光状态。App 每收到一个 [AgentEvent] 调 [handle]，每帧调 [tick]（`now` 是单调递增的秒数）。 */
class GuideLightMachine {
    var form = GuideLightForm.HIDDEN
        private set
    /** AI 此刻在哪一阶段（取色用：SWAY、DIM 各对应两个阶段，颜色按阶段取，不按形态）。 */
    var phase = AgentPhase.IDLE
        private set
    var formStart = 0.0
        private set
    /** 这一次出现是从什么时候开始的（淡入）。 */
    var appearStart = 0.0
        private set
    var phrase: String? = null
        private set
    var phraseStart = 0.0
        private set
    /** 短语到点自动消失（收尾、小提示）；null = 一直显示到下一状态。 */
    var phraseUntil: Double? = null
        private set
    /** 光波：搜索开始时开始循环，全部结果回来后停（已发出的那一圈播完）。 */
    var waveStart: Double? = null
        private set
    var waveStop: Double? = null
        private set
    /** 说话的音量（平滑后，0–1）。 */
    var audio = 0.0
        private set
    private var audioTarget = 0.0
    /** 自动模式下静音进入收尾预告的平滑进度（0–1）。 */
    var listeningSettle = 0f
        private set
    private var settleTarget = 0f
    private var lastTick: Double? = null
    /** 完成时要「送」过去的星。 */
    var sendToward: List<String> = emptyList()
        private set

    val isVisible: Boolean get() = form != GuideLightForm.HIDDEN
    /** 听用户说话时星空略暗。 */
    val dimsSky: Boolean get() = form == GuideLightForm.BREATHE

    fun handle(event: AgentEvent, now: Double): List<GuideLightCue> {
        when (event) {
            is AgentEvent.Phase -> {
                val cues = enter(GuideLightForm.of(event.phase), event.phase.phrase, now)
                // 没出现过就被停止时引路光不出现，阶段也不记
                if (form != GuideLightForm.HIDDEN || event.phase == AgentPhase.IDLE) phase = event.phase
                return cues
            }
            is AgentEvent.AudioLevel -> audioTarget = event.level.coerceIn(0.0, 1.0)
            is AgentEvent.ListeningSettle -> settleTarget = event.progress.coerceIn(0f, 1f)
            is AgentEvent.SearchStarted -> { waveStart = now; waveStop = null }
            is AgentEvent.SearchFinished -> if (waveStart != null && waveStop == null) waveStop = now
            is AgentEvent.Notice -> setPhrase(event.text, now, hold = true)
            is AgentEvent.Finished -> (event.outcome as? AgentOutcome.Completed)?.let { sendToward = it.toward }
            else -> Unit
        }
        return emptyList()
    }

    private fun enter(next: GuideLightForm, p: String?, now: Double): List<GuideLightCue> {
        val cues = mutableListOf<GuideLightCue>()
        if (next == GuideLightForm.HIDDEN) {
            form = GuideLightForm.HIDDEN
            phrase = null
            return cues
        }
        if (form == GuideLightForm.HIDDEN) {
            // 没出现过就被停止：什么都不显示
            if (next == GuideLightForm.FADE) return cues
            appearStart = now
            sendToward = emptyList()
            cues += GuideLightCue.APPEAR_SOUND
        } else if (form.isEnding && !next.isEnding) {
            // 上一次的收尾还没播完就开始了新的请求：重新淡入
            appearStart = now
        }
        if (next == GuideLightForm.FINISH && form != GuideLightForm.FINISH) cues += GuideLightCue.DONE_SOUND
        if (next != GuideLightForm.WAVE && form == GuideLightForm.WAVE && waveStop == null && waveStart != null) waveStop = now
        if (next != form) formStart = now
        form = next
        if (next != GuideLightForm.BREATHE) {
            audioTarget = 0.0
            settleTarget = 0f
            listeningSettle = 0f
        }
        if (p != null) {
            setPhrase(p, now, hold = next.isEnding)
        } else if (phrase != null && (phraseUntil == null || next.isEnding)) {
            // 下一状态没有短语：上一句淡出
            phraseUntil = now
        }
        return cues
    }

    private fun setPhrase(text: String, now: Double, hold: Boolean) {
        if (phrase != text || (phraseUntil?.let { now >= it } == true)) phraseStart = now
        phrase = text
        phraseUntil = if (hold) now + GuideLightTuning.PHRASE_HOLD else null
    }

    /** 每帧：平滑音量；收尾形态播完就消失；短语到点淡出。 */
    fun tick(now: Double) {
        val dt = lastTick?.let { (now - it).coerceIn(0.0, 0.1) } ?: 0.0
        lastTick = now
        val k = if (GuideLightTuning.AUDIO_TAU > 0) min(dt / GuideLightTuning.AUDIO_TAU, 1.0) else 1.0
        audio += (audioTarget - audio) * k
        val settleRate = if (settleTarget == 0f) min(k * 2.0, 1.0).toFloat() else k.toFloat()
        listeningSettle += (settleTarget - listeningSettle) * settleRate
        if (form.isEnding && now - formStart >= form.endDuration) {
            form = GuideLightForm.HIDDEN
            phrase = null
            phraseUntil = null
            waveStart = null
            waveStop = null
        }
        val until = phraseUntil
        if (until != null && now >= until + GuideLightTuning.PHRASE_FADE) {
            phrase = null
            phraseUntil = null
        }
    }

    /** 整团光的不透明度（淡入、收尾淡出）。 */
    fun opacity(now: Double): Float {
        if (form == GuideLightForm.HIDDEN) return 0f
        val fadeIn = ((now - appearStart) / GuideLightTuning.APPEAR).coerceIn(0.0, 1.0).toFloat()
        val t = now - formStart
        val out = when (form) {
            GuideLightForm.SWAY, GuideLightForm.DIM -> 1 - ((t - GuideLightTuning.HOLD) / GuideLightTuning.FADE_OUT).coerceIn(0.0, 1.0)
            GuideLightForm.FADE -> 1 - (t / GuideLightTuning.STOP_FADE).coerceIn(0.0, 1.0)
            else -> 1.0
        }.toFloat()
        return fadeIn * out
    }

    /** 短语的不透明度。 */
    fun phraseOpacity(now: Double): Float {
        if (phrase == null) return 0f
        val f = GuideLightTuning.PHRASE_FADE
        val fadeIn = ((now - phraseStart) / f).coerceIn(0.0, 1.0).toFloat()
        val fadeOut = phraseUntil?.let { (1 - ((now - it) / f).coerceIn(0.0, 1.0)).toFloat() } ?: 1f
        return fadeIn * fadeOut
    }
}

/** 引路光里的一片光（正对眼睛的面片或一个小发射器的位置）。 */
data class GuideSprite(
    /** 相对引路光中心的位置（米）：x 向右、y 向上、z 朝向用户。 */
    val offset: GuideVec,
    val radius: Float,
    /** 0–1。 */
    val brightness: Float,
    val kind: Kind,
) {
    enum class Kind { CORE, GLOW, RING }
}

/** 形态 + 时间 → 几片光。数值是平台实现值（小光：核心直径约 5 cm，0.9 m 处约 3°）。 */
object GuideLightShape {
    const val CORE_RADIUS = 0.024f
    const val GLOW_RADIUS = 0.075f
    const val WISP_RADIUS = 0.016f
    const val WISP_COUNT = 6

    internal fun smooth(x: Double): Float {
        val t = x.coerceIn(0.0, 1.0).toFloat()
        return t * t * (3 - 2 * t)
    }

    /**
     * `now`：绝对时间（秒）；`reach`：舒展 / 送出的方向（引路光本地坐标，可空）。
     * 减弱动态效果时：不旋转、不飞、不摇晃。`particles`：光絮交给粒子（[GuideParticles]）时，面片只画核心、光波与几股的头
     * （面片位置当作小发射器的位置）。
     */
    fun sprites(m: GuideLightMachine, now: Double, reach: GuideVec?, reduceMotion: Boolean, particles: Boolean = false): List<GuideSprite> {
        val t = now - m.formStart
        val out = mutableListOf<GuideSprite>()
        fun core(r: Float, b: Float, at: GuideVec = GuideVec.ZERO) {
            out += GuideSprite(at, r, b, GuideSprite.Kind.CORE)
            out += GuideSprite(at, r * GLOW_RADIUS / CORE_RADIUS, b * 0.22f, GuideSprite.Kind.GLOW)
        }
        fun wisp(p: GuideVec, b: Float, r: Float = WISP_RADIUS) {
            if (particles) {
                // 粒子画法：光絮交给粒子；完成时收拢的几点改成小而实的光点
                if (m.form == GuideLightForm.FINISH) out += GuideSprite(p, r * 0.45f, b, GuideSprite.Kind.CORE)
                return
            }
            out += GuideSprite(p, r, b, GuideSprite.Kind.GLOW)
        }
        val spin = if (reduceMotion) 0.0 else 1.0
        when (m.form) {
            GuideLightForm.HIDDEN -> return emptyList()
            GuideLightForm.BREATHE -> {
                // 没声音时也轻轻呼吸（3 秒一次）；说话时随音量起伏；收拢预告时柔和收紧
                val a = m.audio.toFloat()
                val s = m.listeningSettle
                val idle = if (reduceMotion) 0f else 0.06f * sin(2 * PI * t / 3).toFloat()
                val contract = 1f - 0.25f * s
                core(CORE_RADIUS * (1 + 0.45f * a + idle) * contract, min(0.62f + 0.38f * a + 0.12f * s, 1f))
            }
            GuideLightForm.SWIRL -> {
                core(CORE_RADIUS * 0.9f, 0.72f)
                for (k in 0 until WISP_COUNT) {
                    val ang = 2 * PI * k / WISP_COUNT + spin * t * 2 * PI / 4.5
                    val r = 0.05f + 0.008f * sin(k * 1.7 + spin * t * 1.3).toFloat()
                    wisp(GuideVec(cos(ang).toFloat() * r, sin(ang).toFloat() * r, 0f), 0.42f)
                }
            }
            GuideLightForm.WAVE -> {
                core(CORE_RADIUS * 0.9f, 0.75f)
                val start = m.waveStart
                if (start != null) {
                    val stop = m.waveStop ?: now
                    var k = 0
                    while (true) {
                        val born = start + k * GuideLightTuning.WAVE_EVERY
                        if (born > stop || born > now) break
                        val p = (now - born) / GuideLightTuning.WAVE_LIFE
                        if (p < 1) {
                            val e = (1 - (1 - p).pow(2)).toFloat()
                            out += GuideSprite(GuideVec.ZERO, 0.05f + 0.3f * e, 0.15f * (1 - p).pow(1.5).toFloat(), GuideSprite.Kind.RING)
                        }
                        k++
                    }
                }
            }
            GuideLightForm.INHALE -> {
                core(CORE_RADIUS * (0.95f + 0.1f * sin(t * 2).toFloat()), 0.8f)
                for (k in 0 until WISP_COUNT) {
                    val ph = (t / 1.6 + k.toDouble() / WISP_COUNT) % 1.0
                    val ang = 2 * PI * k / WISP_COUNT + spin * t * 0.4
                    val r = 0.095f * (1 - ph).toFloat()
                    val b = 0.45f * sin(PI * ph).toFloat()
                    wisp(GuideVec(cos(ang).toFloat() * r, sin(ang).toFloat() * r, 0f), b)
                }
            }
            GuideLightForm.STRANDS -> {
                core(CORE_RADIUS * 0.85f, 0.72f)
                for (s in 0 until 3) for (j in 0 until 3) {
                    val ang = 2 * PI * s / 3 + spin * t * 2 * PI / 3.2 - j * 0.28
                    val r = 0.055f - j * 0.004f
                    val p = GuideVec(cos(ang).toFloat() * r, sin(ang).toFloat() * r, 0f)
                    if (particles) {
                        // 粒子画法：只留每股的头，股身是旋流的光絮
                        if (j == 0) out += GuideSprite(p, WISP_RADIUS * 0.45f, 0.5f, GuideSprite.Kind.CORE)
                    } else {
                        wisp(p, 0.5f - j * 0.14f)
                    }
                }
            }
            GuideLightForm.REACH -> {
                core(CORE_RADIUS * 0.9f, 0.82f)
                val d = reach?.normalized(GuideVec.UP) ?: GuideVec.UP
                val grow = if (reduceMotion) 1f else smooth(t / 0.5)
                for (k in 0 until 5) {
                    val dist = (0.03f + 0.028f * k) * (0.35f + 0.65f * grow)
                    wisp(d * dist, 0.55f - 0.09f * k)
                }
            }
            GuideLightForm.FLASH -> {
                val bump = if (reduceMotion) 0f else sin(PI * (t / 0.4).coerceIn(0.0, 1.0)).toFloat()
                core(CORE_RADIUS * (1 + 0.35f * bump), min(0.78f + 0.5f * bump, 1f))
            }
            GuideLightForm.STRETCH -> {
                core(CORE_RADIUS, 0.95f)
                val grow = if (reduceMotion) 1f else smooth(t / 0.5)
                for (k in -3..3) {
                    if (k == 0) continue
                    val x = k * 0.022f * grow
                    val shimmer = if (reduceMotion) 0f else 0.08f * sin(t * 3 + k).toFloat()
                    wisp(GuideVec(x, 0f, 0f), 0.6f - 0.1f * abs(k) + shimmer)
                }
            }
            GuideLightForm.FINISH -> {
                val tin = GuideLightTuning.GATHER_IN
                if (t < tin) {
                    // 先亮一下（约 0.2 秒）回到纯白，同时收拢成一点
                    val k = 1 - smooth(t / tin)
                    val bump = if (reduceMotion) 0f else sin(PI * (t / 0.2).coerceIn(0.0, 1.0)).toFloat()
                    core(CORE_RADIUS * (0.7f + 0.3f * k) * (1 + 0.4f * bump), min(0.95f + 0.4f * bump, 1f))
                    for (j in 0 until WISP_COUNT) {
                        val ang = 2 * PI * j / WISP_COUNT
                        val r = 0.05f * k
                        wisp(GuideVec(cos(ang).toFloat() * r, sin(ang).toFloat() * r, 0f), 0.4f * k)
                    }
                } else {
                    // 向结果的方向轻轻一送，然后消散
                    val p = (t - tin) / GuideLightTuning.SEND_OUT
                    val fade = 1 - smooth(p)
                    val travel = if (reduceMotion) 0f else 0.32f * (1 - (1 - min(p, 1.0)).pow(2)).toFloat()
                    val d = reach?.normalized(GuideVec.FORWARD) ?: GuideVec.FORWARD
                    core(CORE_RADIUS * 0.6f, 0.95f * fade, d * travel)
                }
            }
            GuideLightForm.SWAY -> {
                val x = if (reduceMotion) 0f else 0.012f * (sin(2 * PI * t / 0.9) * exp(-t / 1.2)).toFloat()
                core(CORE_RADIUS * 0.8f, 0.34f, GuideVec(x, 0f, 0f))
            }
            GuideLightForm.DIM -> core(CORE_RADIUS * 0.8f, 0.34f)
            GuideLightForm.FADE -> core(CORE_RADIUS * 0.85f, 0.5f)
        }
        return out
    }

    /** 放置结果：位置（与输入同一坐标系）与让实体 +Z 朝向用户的偏航（绕 +Y，弧度）。 */
    data class Placement(val position: GuideVec, val yaw: Float)

    /** 引路光放在哪（沉浸空间坐标）：此刻头的水平朝向正前方约 0.9 m、偏下 0.34 m（预览卡开着时 0.42 m，展开控制台时 0.21 m / 前 0.85 m）。 */
    fun anchor(
        head: GuideVec,
        forward: GuideVec,
        underPreview: Boolean = false,
        aboveDockDrawer: Boolean = false,
    ): Placement {
        var f = GuideVec(forward.x, 0f, forward.z)
        f = if (f.x * f.x + f.z * f.z < 1e-8f) GuideVec.FORWARD else f.normalized(GuideVec.FORWARD)
        val distance = when {
            underPreview -> GuideLightTuning.DISTANCE
            aboveDockDrawer -> GuideLightTuning.DISTANCE_ABOVE_DOCK_DRAWER
            else -> GuideLightTuning.DISTANCE
        }
        val drop = when {
            underPreview -> GuideLightTuning.DROP_UNDER_PREVIEW
            aboveDockDrawer -> GuideLightTuning.DROP_ABOVE_DOCK_DRAWER
            else -> GuideLightTuning.DROP
        }
        val p = head + f * distance - GuideVec(0f, drop, 0f)
        return Placement(p, atan2(-f.x, -f.z))
    }
}

// —— 按阶段取色 ——

/** 引路光的四部分各自的颜色（线性 RGB，乘在各自的亮度上）。 */
data class GuideLightColors(
    /** 光絮（粒子）。 */
    val particles: GuideVec,
    /** 核心（白热的小点）。 */
    val core: GuideVec,
    /** 柔光（核心外的光晕）。 */
    val glow: GuideVec,
    /** 光波（搜索时一圈圈扩散）。 */
    val wave: GuideVec,
) {
    /** 四部分里最大的通道差（判断过渡是否到位）。 */
    fun distance(o: GuideLightColors): Float =
        listOf(particles - o.particles, core - o.core, glow - o.glow, wave - o.wave).maxOf { maxOf(abs(it.x), abs(it.y), abs(it.z)) }

    companion object {
        /** 四部分同一种颜色（光波略暗一点）。 */
        fun all(c: GuideVec) = GuideLightColors(c, c, c, c * 0.9f)

        /** 从 a 到 b 的中间色（t = 0…1）。 */
        fun mix(a: GuideLightColors, b: GuideLightColors, t: Float): GuideLightColors {
            val k = t.coerceIn(0f, 1f)
            fun m(x: GuideVec, y: GuideVec) = x + (y - x) * k
            return GuideLightColors(m(a.particles, b.particles), m(a.core, b.core), m(a.glow, b.glow), m(a.wave, b.wave))
        }
    }
}

/**
 * 每个阶段的配色（star-map-ai.md 第 3 节「引路光的质感」）：
 * 核心始终白热；外圈光絮染一层淡色（约 40% 混白、饱和度低）；柔光是光絮色再混一半白；光波与光絮同色。
 */
class GuideLightPalette(val byPhase: Map<AgentPhase, GuideLightColors>, val fallback: GuideLightColors) {
    fun colors(phase: AgentPhase): GuideLightColors = byPhase[phase] ?: fallback

    companion object {
        /** 原来的暖白（线性）。 */
        val WARM = GuideVec(1.0f, 0.86f, 0.66f)
        /** 换阶段时颜色约 0.4 秒渐变：一阶跟随的时间常数（约 3 倍到位）。 */
        const val TRANSITION_TAU = 0.13
        /** 光絮混白的比例（规格「约 40% 混白」）。 */
        const val WHITE_MIX = 0.4f

        /** sRGB 十六进制 → 线性 RGB。 */
        fun linear(hex: Int): GuideVec {
            fun ch(v: Int): Float {
                val c = (v and 0xFF) / 255f
                return if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()
            }
            return GuideVec(ch(hex shr 16), ch(hex shr 8), ch(hex))
        }

        /** 一种阶段色 → 四部分：核心白、光絮 = 色 × 60% + 白 × 40%、柔光 = 光絮再混一半白、光波 = 光絮。`gain` < 1 表示整体变暗。 */
        fun tinted(hex: Int, gain: Float = 1f): GuideLightColors {
            val c = linear(hex)
            val white = GuideVec(1f, 1f, 1f)
            val motes = (c * (1 - WHITE_MIX) + white * WHITE_MIX) * gain
            val glow = (motes + white * gain) * 0.5f
            return GuideLightColors(motes, white, glow, motes)
        }

        /** 各阶段的色相（sRGB）与增益。数值是平台实现值，写在 star-map-ai.md「平台差异」。 */
        val HUES: Map<AgentPhase, Pair<Int, Float>> = mapOf(
            AgentPhase.LISTENING to (0x6FD6E3 to 1f),      // 淡青
            AgentPhase.UNDERSTANDING to (0xAFC6FF to 1f),  // 月白偏蓝
            AgentPhase.SEARCHING to (0xF3C66E to 1f),      // 浅金（光波同色）
            AgentPhase.READING to (0xFFDDB0 to 1f),        // 暖白
            AgentPhase.ORGANIZING to (0x86E3BC to 1f),     // 淡薄荷
            AgentPhase.MOVING to (0xFFDDB0 to 1f),         // 舒展：同阅读的暖白（规格没单列）
            AgentPhase.TAGGING to (0xF3C66E to 1f),        // 写标签：同搜索的浅金（规格没单列）
            AgentPhase.WRITING to (0xF2A2C0 to 1f),        // 淡玫瑰
            AgentPhase.DONE to (0xFFFFFF to 1f),           // 回到纯白
            AgentPhase.NOT_FOUND to (0x8D9EBA to 0.7f),    // 灰蓝、变暗
            AgentPhase.DID_NOT_HEAR to (0x8D9EBA to 0.7f),
            AgentPhase.FAILED to (0xC68A3E to 0.7f),       // 暗琥珀
            AgentPhase.STEP_LIMIT to (0xC68A3E to 0.7f),
        )

        /** 产品配色。 */
        val STANDARD = GuideLightPalette(HUES.mapValues { tinted(it.value.first, it.value.second) }, tinted(0xFFFFFF))
    }
}

// —— 水平光波扫过星 ——

object GuideWaveSweep {
    /** 一圈光波：速度（米 / 秒）、寿命（秒）、淡尽时的半径（米）。 */
    data class Plan(val speed: Float, val life: Double, val reach: Float)

    /** 按此刻最远的笔记星（到圆心的水平距离，米）定这一圈：扫到它再往外一点淡尽。 */
    fun plan(farthest: Float): Plan {
        val reach = min(max(farthest, 1f) + GuideLightTuning.WAVE_MARGIN, GuideLightTuning.WAVE_MAX_REACH)
        val speed = max(GuideLightTuning.WAVE_SPEED, reach / GuideLightTuning.WAVE_MAX_SWEEP.toFloat())
        return Plan(speed, (reach / speed).toDouble(), reach)
    }

    /** 一圈光波此刻的半径（米）。 */
    fun radius(age: Double, speed: Float = GuideLightTuning.WAVE_SPEED): Float = max(age, 0.0).toFloat() * speed

    /** 这一帧光波从 from 扩到 to（半径，米）时扫过了哪些星：`distances` 是每颗星到光波圆心的**水平**距离。 */
    fun crossed(from: Float, to: Float, distances: List<Float>): List<Int> {
        if (to <= from) return emptyList()
        return distances.indices.filter { distances[it] > from && distances[it] <= to }
    }

    /** 两点在水平面上的距离（只看 x、z）。 */
    fun horizontalDistance(a: GuideVec, b: GuideVec): Float {
        val dx = a.x - b.x
        val dz = a.z - b.z
        return sqrt(dx * dx + dz * dz)
    }

    /** 两点在三维空间中的真实距离（3D 球面搜索冲击波扫过判断用）。 */
    fun distance3D(a: GuideVec, b: GuideVec): Float = (a - b).length

    /** 一颗星被扫过后的亮度倍数（0.3 秒内轻轻一颤：亮起再落回）。`t`：扫过后的秒数。 */
    fun quiver(t: Double): Float {
        val x = t / GuideLightTuning.QUIVER_DURATION
        if (x < 0 || x >= 1) return 1f
        return 1 + GuideLightTuning.QUIVER_AMOUNT * sin(PI * x).toFloat()
    }

    /**
     * 搜索期间，相关的星等光波扫过才亮起（star-map-ai.md 第 3 节）：给出此刻能显示的点亮表（还没被扫过的先不亮）。
     * `gating` 为假（搜索结束、光波都散了，或减弱动态效果）时全部显示。
     */
    fun visibleRelevance(map: Map<String, Float>?, revealed: Set<String>, gating: Boolean): Map<String, Float>? {
        if (map == null || !gating) return map
        return map.filterKeys { it in revealed }
    }
}
