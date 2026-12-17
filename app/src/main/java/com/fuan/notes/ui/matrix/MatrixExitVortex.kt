package com.fuan.notes.ui.matrix

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 接听老式话筒后的「被线路带走」退场旋涡（纯逻辑，零 SDK 依赖，可单测）。
 *
 * 做法：各字符池照常写好本帧的方片后，再对缓冲做一遍就地后处理——把方片沿螺旋轨迹吸进话筒听筒（汇点），
 * 越近越快、越近越小、越近越白，并在身后追加一枚暗光迹。墙面字符不参与（只是逐渐熄灭），
 * 所以真正移动的只有满帧池里的一两千个字符，后处理是 O(n) 的简单数学。
 *
 * 时间线（自接通起，共 3 秒，保留手部滞后反应时间）：
 * - `0.00–0.30` 接通：全场时间冻结（由调用方冻结流动时钟），话筒白热一闪；
 * - `0.36–1.90` [Mode.WORLD]：空中落雨、悬浮词句从近到远卷入旋涡、绕着用户收进话筒；墙面 `0.35–2.00` 逐渐熄灭；
 * - `1.75–2.55` [Mode.HANDS]：世界已暗下来，只剩用户自己的代码之手，随后从近到远散开、被线路带走；
 * - `2.50–2.90` [Mode.PHONE]：话筒、电话线自身的代码收拢进听筒；
 * - `2.82–3.00` 全黑，回到笔记窗口。
 */
internal object MatrixExitVortex {
    const val DURATION = 3.0f
    const val CONNECT_S = 0.30f
    const val COLLAPSE_START = 2.50f
    /** 用户的代码之手开始被带走的时刻：世界卷走大半、房间基本暗下之后。 */
    const val HANDS_START = 1.75f
    /** 光迹落后主字符的时间（秒）。 */
    private const val TRAIL_LAG = 0.07f

    enum class Mode { WORLD, HANDS, PHONE }

    private val LITTLE = ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN

    /**
     * 计算源位置 `(x, y, z)` 在时刻 [t] 被吸向 [sink] 的位置。
     * 写入 [out]：`[x, y, z, scale, u]`；`scale = 0` 表示已收进听筒（不再可见），`u` 为该字符的吸入进度。
     */
    fun trajectory(x: Float, y: Float, z: Float, sink: P3, t: Float, mode: Mode, out: FloatArray) {
        val dx = x - sink.x; val dy = y - sink.y; val dz = z - sink.z
        val dist = sqrt(dx * dx + dy * dy + dz * dz)
        val az = atan2(dz, dx)
        val el = if (dist > 1e-4f) dy / dist else 0f
        // 延迟与时长都是位置的平滑函数（不依赖方片序号），移动中的手也不会闪烁
        val wobble = 0.5f + 0.5f * sin(3f * az + 4f * el)
        val delay: Float
        val dur: Float
        val swirl: Float
        when (mode) {
            Mode.WORLD -> {
                delay = CONNECT_S + 0.06f + 0.28f * min(dist / 2.5f, 1f) + 0.12f * wobble
                dur = 0.80f + 0.45f * min(dist / 3f, 1f)
                swirl = 2.1f + 0.9f * (0.5f + 0.5f * sin(2f * az + 1.3f))
            }
            Mode.HANDS -> {
                delay = HANDS_START + 0.18f * min(dist / 0.6f, 1f) + 0.07f * wobble
                dur = 0.55f
                swirl = 1.6f
            }
            Mode.PHONE -> {
                delay = COLLAPSE_START + 1.2f * min(dist, 0.12f)
                dur = 0.28f
                swirl = 1.1f
            }
        }
        val u = ((t - delay) / dur).coerceIn(0f, 1f)
        if (u <= 0f) {
            out[0] = x; out[1] = y; out[2] = z; out[3] = 1f; out[4] = 0f
            return
        }
        if (u >= 1f) {
            out[0] = sink.x; out[1] = sink.y; out[2] = sink.z; out[3] = 0f; out[4] = 1f
            return
        }
        // 先缓后急：像被引力吸住，越靠近汇点越快
        val e = u.pow(if (mode == Mode.PHONE) 1.6f else 2.2f)
        val phi = e * swirl
        val c = cos(phi); val s = sin(phi)
        val r = (1f - e).pow(1.1f)
        val rx = (dx * c - dz * s) * r
        val rz = (dx * s + dz * c) * r
        val lift = if (mode == Mode.WORLD) 0.07f * sin(e * 3.1415927f) * min(dist, 1.2f) else 0f
        val ry = dy * r + lift
        out[0] = sink.x + rx; out[1] = sink.y + ry; out[2] = sink.z + rz
        out[3] = 1f - 0.72f * e
        out[4] = u
    }

    /**
     * 就地改写 `[from, to)` 内方片的位置与颜色，使其沿旋涡吸入 [sink]。
     * [appendAt] ≥ 0 时，在其后追加光迹方片（不超过 [capacity]），返回追加的数量。
     */
    fun pull(
        positions: ByteBuffer,
        attrs: ByteBuffer,
        from: Int,
        to: Int,
        sink: P3,
        t: Float,
        mode: Mode,
        appendAt: Int = -1,
        capacity: Int = 0,
    ): Int {
        if (to <= from) return 0
        val main = FloatArray(5)
        val trail = FloatArray(5)
        val vx = FloatArray(4); val vy = FloatArray(4); val vz = FloatArray(4)
        var appended = 0
        for (q in from until to) {
            val pb = q * 48
            var cx = 0f; var cy = 0f; var cz = 0f
            for (k in 0 until 4) {
                vx[k] = positions.getFloat(pb + k * 12)
                vy[k] = positions.getFloat(pb + k * 12 + 4)
                vz[k] = positions.getFloat(pb + k * 12 + 8)
                cx += vx[k]; cy += vy[k]; cz += vz[k]
            }
            cx *= 0.25f; cy *= 0.25f; cz *= 0.25f
            // 空槽（零面积退化方片）跳过
            if (vx[0] == vx[2] && vy[0] == vy[2] && vz[0] == vz[2]) continue

            trajectory(cx, cy, cz, sink, t, mode, main)
            val u = main[4]
            if (u <= 0f) continue
            val e = u.pow(2.2f)
            val fade = 1f - smooth01((u - 0.82f) / 0.18f)
            val gain = 1f + 0.5f * e
            val white = 0.7f * e

            // 光迹：同一字符稍早一刻的位置，暗而略小，拉出旋涡的流线
            if (appendAt >= 0 && main[3] > 0f && u > 0.10f && appendAt + appended < capacity) {
                trajectory(cx, cy, cz, sink, t - TRAIL_LAG, mode, trail)
                if (trail[3] > 0f) {
                    val tq = appendAt + appended
                    val tb = tq * 48
                    val ts = trail[3] * 0.85f
                    for (k in 0 until 4) {
                        positions.putFloat(tb + k * 12, trail[0] + (vx[k] - cx) * ts)
                        positions.putFloat(tb + k * 12 + 4, trail[1] + (vy[k] - cy) * ts)
                        positions.putFloat(tb + k * 12 + 8, trail[2] + (vz[k] - cz) * ts)
                        val ab = pb + k * 12
                        val tab = tb + k * 12
                        attrs.putFloat(tab, attrs.getFloat(ab))
                        attrs.putFloat(tab + 4, attrs.getFloat(ab + 4))
                        attrs.putInt(tab + 8, scaleColor(attrs.getInt(ab + 8), 0.42f * fade, white * 0.6f))
                    }
                    appended++
                }
            }

            val sc = main[3]
            for (k in 0 until 4) {
                positions.putFloat(pb + k * 12, main[0] + (vx[k] - cx) * sc)
                positions.putFloat(pb + k * 12 + 4, main[1] + (vy[k] - cy) * sc)
                positions.putFloat(pb + k * 12 + 8, main[2] + (vz[k] - cz) * sc)
                val ab = pb + k * 12 + 8
                attrs.putInt(ab, scaleColor(attrs.getInt(ab), gain * fade, white))
            }
        }
        return appended
    }

    /** 线性顶点色（与 [GlyphColor.pack] 同一字节序）：先向白热混合 [white]，再整体乘 [gain]（含透明度）。 */
    internal fun scaleColor(rgba: Int, gain: Float, white: Float): Int {
        if (rgba == 0) return 0
        val r: Int; val g: Int; val b: Int; val a: Int
        if (LITTLE) {
            r = rgba and 0xFF; g = (rgba ushr 8) and 0xFF; b = (rgba ushr 16) and 0xFF; a = (rgba ushr 24) and 0xFF
        } else {
            r = (rgba ushr 24) and 0xFF; g = (rgba ushr 16) and 0xFF; b = (rgba ushr 8) and 0xFF; a = rgba and 0xFF
        }
        val m = max(r, max(g, b)).toFloat()
        val w = white.coerceIn(0f, 1f)
        fun ch(v: Int) = ((v + (m - v) * w) * gain).toInt().coerceIn(0, 255)
        val nr = ch(r); val ng = ch(g); val nb = ch(b)
        val na = (a * min(gain, 1f)).toInt().coerceIn(0, 255)
        return if (LITTLE) nr or (ng shl 8) or (nb shl 16) or (na shl 24)
        else (nr shl 24) or (ng shl 16) or (nb shl 8) or na
    }

    /** 接通后房间墙面的熄灭进度 0..1（`0.35 → 2.00 s` 平滑熄灭，墙面字符不移动）。 */
    fun roomDim(t: Float): Float = smooth01((t - 0.35f) / 1.65f)

    /** 接通后满帧池（被吸入的字符）的整体可见度：一直保持明亮，最后 `2.82 → 3.00 s` 才熄灭。 */
    fun fxLevel(t: Float): Float = 1f - smooth01((t - 2.82f) / 0.18f)

    private fun smooth01(x: Float): Float {
        val u = x.coerceIn(0f, 1f)
        return u * u * (3f - 2f * u)
    }
}
