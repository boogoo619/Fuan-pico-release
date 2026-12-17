package com.fuan.notes.core.ai

import kotlin.math.exp
import kotlin.math.sin

/** 丝带以中心为原点，位移单位为 dp，Y 轴朝下。 */
internal data class GuideSilkFrame(
    val phase: Float = 0f,
    val width: Float = 1f,
    val height: Float = 1f,
    val highlight: Float = 0f,
    val x: Float = 0f,
    val y: Float = 0f,
    val alpha: Float = 0f,
)

/** 同一次请求持续积累相位，工具切换只改变流速与姿态。 */
internal class GuideSilkAnimator {
    private var start = Double.NaN
    private var last = 0.0
    private var phase = 0.0
    private var speed = 1f
    private var width = 1f
    private var height = 1f
    private var x = 0f
    private var y = 0f

    fun frame(machine: GuideLightMachine, now: Double, reduceMotion: Boolean, reach: GuideVec?): GuideSilkFrame {
        val form = machine.form
        val elapsed = now - machine.formStart
        val finishing = form == GuideLightForm.FINISH
        val send = if (finishing) smooth((elapsed - GuideLightTuning.GATHER_IN) / GuideLightTuning.SEND_OUT) else 0f
        val alpha = machine.opacity(now) * (1f - send)
        if (reduceMotion) return GuideSilkFrame(alpha = alpha)

        val fresh = start != machine.appearStart
        if (fresh) {
            start = machine.appearStart
            last = start
            phase = 0.0
        }
        val dt = (now - last).coerceIn(0.0, 0.1)
        last = now
        val k = if (fresh) 1f else (1.0 - exp(-dt / 0.19)).toFloat()
        fun follow(rate: Float, span: Float, lift: Float) {
            speed += (rate - speed) * k
            width += (span - width) * k
            height += (lift - height) * k
        }
        when (form) {
            GuideLightForm.BREATHE -> {
                val voice = machine.audio.toFloat()
                val settle = machine.listeningSettle
                follow(0.66f + voice, 0.74f + voice * 0.34f - settle * 0.28f, 0.65f + voice * 0.65f - settle * 0.36f)
            }
            GuideLightForm.WAVE -> follow(1.36f, 1.12f, 0.92f)
            GuideLightForm.INHALE -> follow(0.72f, 0.84f, 0.85f)
            GuideLightForm.STRANDS -> follow(1.05f, 0.98f, 1.22f)
            GuideLightForm.REACH, GuideLightForm.STRETCH -> follow(1.16f, 1.1f, 0.79f)
            GuideLightForm.SWAY, GuideLightForm.DIM -> follow(0.36f, 0.76f, 0.52f)
            GuideLightForm.FINISH, GuideLightForm.FADE -> if (fresh) follow(1f, 1f, 1f)
            else -> follow(1f, 1f, 1f)
        }
        phase += dt * speed * 2.1
        val direction = reach?.normalized(GuideVec.UP) ?: GuideVec.UP
        val reaching = form == GuideLightForm.REACH
        x += ((if (reaching) direction.x * 12f else 0f) - x) * k
        y += ((if (reaching) -direction.y * 7f else 0f) - y) * k
        val gather = if (finishing) smooth(elapsed / GuideLightTuning.GATHER_IN) else 0f
        val flash = if (form == GuideLightForm.FLASH) sin(smooth(elapsed / 0.55) * Math.PI).toFloat() else 0f
        val open = smooth((now - start) / 0.48)
        val breath = sin(phase * 0.63).toFloat()
        return GuideSilkFrame(
            phase = phase.toFloat(),
            width = width * (0.58f + 0.42f * open + 0.04f * breath) * (1f - 0.78f * gather),
            height = height * (0.56f + 0.44f * open + 0.07f * breath) * (1f - 0.65f * gather),
            highlight = gather + flash * 0.72f,
            x = x + direction.x * 78f * send,
            y = y - direction.y * 32f * send,
            alpha = alpha,
        )
    }

    private fun smooth(value: Double): Float {
        val t = value.coerceIn(0.0, 1.0).toFloat()
        return t * t * (3f - 2f * t)
    }
}
