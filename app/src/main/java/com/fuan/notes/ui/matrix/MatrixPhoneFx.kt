package com.fuan.notes.ui.matrix

import java.nio.ByteBuffer
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * 老式硬连线话筒的「代码视觉」渲染（写入满帧特效池，零额外 DrawCall）。
 *
 * 设计取向：像电影结尾尼奥「看见矩阵」时的特工——物体没有材质、没有高光，形体完全由贴合曲面、
 * 顺世界重力流淌的绿色代码定义；与代码组成的房间是同一套字形、同一套亮度阶梯。
 *
 * - **常态**：每个字符格贴在曲面上（随曲面透视缩短，不是漂浮的贴纸），按列下落的代码雨扫过表面，
 *   白热雨头 + 翡翠尾迹；掠射角处基础亮度更高，形成柔和的轮廓勾边，杯缘略亮；
 * - **浮现「雨落成形」**：字符从上方 5～12 cm 处像雨滴一样加速落下，落进各自的位置并闪一下白，约 0.6 s 凝成话筒；
 * - **振铃**：每一响有一道亮带从听筒扫到话筒，字符随亮带微微抬起、乱码加速——声音在代码里可见，没有卡通圆环；
 * - **接通「被线路带走」**（第二次修订）：话筒定格为旋涡的汇点，白热一闪后持续「吸气」——亮带从话筒扫向听筒，
 *   电话线和地面细线上的代码反向上涌；全场被吸入的字符由 [MatrixExitVortex] 后处理完成，最后话筒自身收拢进听筒；
 * - **取消**：字符化雨坠落，更暗、更快。
 */
internal object MatrixPhoneFx {
    private const val CELL = MatrixPhoneGeometry.SKIN_PITCH
    private const val HALF = CELL * 0.47f
    private const val SURFACE_OFFSET = 0.0016f
    private const val SPAN_ROWS = 50f

    private const val SUMMON_FALL = 0.24f
    const val ANSWER_DURATION = MatrixExitVortex.DURATION
    const val DISMISS_DURATION = 0.55f

    private const val CORD_CELL = 0.0036f
    private const val CORD_HALF = CORD_CELL * 0.46f
    private const val THREAD_CELL = 0.0135f
    private const val THREAD_HALF = THREAD_CELL * 0.42f

    fun emit(
        phone: PhoneFxVisual,
        eye: P3,
        realTime: Float,
        level: Float,
        positions: ByteBuffer,
        attrs: ByteBuffer,
        uv: FloatArray,
        startCount: Int,
        maxQuads: Int,
    ): Int {
        var emitted = startCount
        emitted = emitSkin(phone, eye, realTime, level, positions, attrs, uv, emitted, maxQuads)
        emitted = emitCord(phone, eye, realTime, level, positions, attrs, uv, emitted, maxQuads)
        emitted = emitThread(phone, eye, realTime, level, positions, attrs, uv, emitted, maxQuads)
        emitted = emitCollapseStar(phone, eye, positions, attrs, uv, emitted, maxQuads)
        return emitted
    }

    /** 话筒收拢进听筒时，汇点处一颗针尖大小的白热星芒（不超过 1.4 cm），随即熄灭。 */
    private fun emitCollapseStar(
        phone: PhoneFxVisual,
        eye: P3,
        positions: ByteBuffer,
        attrs: ByteBuffer,
        uv: FloatArray,
        startCount: Int,
        maxQuads: Int,
    ): Int {
        if (phone.phase != PhoneFxPhase.ANSWERED || startCount >= maxQuads) return startCount
        val p = (phone.outAge - (MatrixExitVortex.COLLAPSE_START + 0.04f)) / 0.30f
        if (p <= 0f || p >= 1f) return startCount
        val pulse = kotlin.math.sin(p * 3.1415927f)
        val s = phone.sink
        val color = GlyphColor.fx(pulse, 0.95f)
        val half = 0.0025f + 0.0045f * pulse
        return if (writeEyeBillboardQuad(positions, attrs, s.x, s.y, s.z, half, half, eye.x, eye.y, eye.z, uv, MatrixRoomAtlas.CELL_HOT_CORE * 8, color)) {
            startCount + 1
        } else {
            startCount
        }
    }

    private fun smooth01(x: Float): Float {
        val u = x.coerceIn(0f, 1f)
        return u * u * (3f - 2f * u)
    }

    private fun glyphAt(seed: Int, tick: Int): Int =
        ((MatrixHash.pcg(seed * 31 + tick * 7919).toLong() and 0xFFFF_FFFFL) % MatrixRoomAtlas.GLYPHS).toInt()

    private fun emitSkin(
        phone: PhoneFxVisual,
        eye: P3,
        t: Float,
        level: Float,
        positions: ByteBuffer,
        attrs: ByteBuffer,
        uv: FloatArray,
        startCount: Int,
        maxQuads: Int,
    ): Int {
        var emitted = startCount
        val skin = MatrixPhoneGeometry.codeSkin
        val live = phone.phase == PhoneFxPhase.LIVE
        val answered = phone.phase == PhoneFxPhase.ANSWERED
        val dismissing = phone.phase == PhoneFxPhase.DISMISSING
        val a = phone.outAge
        val vis = if (answered) 1f else level
        if (vis <= 0.01f) return emitted
        // 收拢结束后话筒已被带走
        if (answered && a > MatrixExitVortex.COLLAPSE_START + 0.30f) return emitted

        val exx = phone.ex.x; val exy = phone.ex.y; val exz = phone.ex.z
        val eyx = phone.ey.x; val eyy = phone.ey.y; val eyz = phone.ey.z
        val ezx = phone.ez.x; val ezy = phone.ez.y; val ezz = phone.ez.z
        val cx = phone.center.x; val cy = phone.center.y; val cz = phone.center.z
        val topY = cy + 0.105f

        val ringEnv = if (live) phone.ringEnvelope else 0f
        val sweep = if (ringEnv > 0.01f) MatrixPhoneGeometry.ringSweep(phone.ringPhase) else -1f
        val ringFront = if (sweep >= 0f) 0.090f - sweep * 0.180f else -1f
        val approach = phone.earApproach
        val speedMul = 1f + 0.9f * approach + (if (answered) 1.6f else 0f)
        val connectFlash = if (answered) exp(-a / 0.11f) else 0f
        // 接通后的「吸气」：随旋涡把世界吸进来，话筒越来越亮，亮带从话筒一遍遍扫向听筒
        val absorb = if (answered) smooth01((a - 0.35f) / 1.60f) else 0f
        val inhaleFront = if (answered && a > 0.32f) -0.090f + fract(a * 2.6f) * 0.180f else -1f

        for (i in 0 until skin.count) {
            if (emitted + 2 >= maxQuads) break
            val lx = skin.lx[i]; val ly = skin.ly[i]; val lz = skin.lz[i]
            val wx = cx + exx * lx + eyx * ly + ezx * lz
            val wy = cy + exy * lx + eyy * ly + ezy * lz
            val wz = cz + exz * lx + eyz * ly + ezz * lz
            val snx = skin.nx[i]; val sny = skin.ny[i]; val snz = skin.nz[i]
            val nwx = exx * snx + eyx * sny + ezx * snz
            val nwy = exy * snx + eyy * sny + ezy * snz
            val nwz = exz * snx + eyz * sny + ezz * snz
            var vx = eye.x - wx; var vy = eye.y - wy; var vz = eye.z - wz
            val dist = sqrt(vx * vx + vy * vy + vz * vz)
            if (dist < 1e-3f) continue
            vx /= dist; vy /= dist; vz /= dist
            val ndv = nwx * vx + nwy * vy + nwz * vz
            val seed = skin.seed[i]
            val r1 = MatrixHash.rnd(seed)
            val r2 = MatrixHash.rnd(seed * 3 + 1)
            val topness = skin.topness[i]

            // —— 取消：字符自上而下脱离表面，变回落雨 ——
            if (dismissing) {
                val td = 0.02f + 0.16f * topness + 0.08f * r1
                if (a >= td) {
                    val ft = a - td
                    val life = 0.34f
                    val fade = 1f - ft / life
                    if (fade <= 0f) continue
                    val fall = 0.10f * ft + 1.30f * ft * ft
                    val px = wx + nwx * 0.002f
                    val py = wy - fall
                    val pz = wz + nwz * 0.002f
                    val backDim = if (ndv < 0f) 0.5f else 1f
                    val lum = fade.pow(1.3f) * 0.55f * backDim
                    val headStyle = ft < 0.07f
                    val g = glyphAt(seed, floor(t * 16f + r2 * 7f).toInt())
                    val cell = if (headStyle) MatrixRoomAtlas.HEAD_OFFSET + g else g
                    val color = GlyphColor.LEVELS[GlyphColor.level(lum, headStyle, 0f)]
                    if (color != 0 && writeEyeBillboardQuad(positions, attrs, px, py, pz, HALF * 1.05f, HALF * 1.05f, eye.x, eye.y, eye.z, uv, cell * 8, color)) {
                        emitted++
                    }
                    // 速度残影：下落越快，上方拖出的暗尾越明显（与房间落雨同一语言）
                    val speed = 0.10f + 2.6f * ft
                    if (speed > 0.35f && emitted < maxQuads) {
                        val tailColor = GlyphColor.LEVELS[GlyphColor.level(lum * 0.42f, false, 0f)]
                        val tg = glyphAt(seed + 5, floor(t * 9f).toInt())
                        if (tailColor != 0 && writeEyeBillboardQuad(positions, attrs, px, py + speed * 0.022f, pz, HALF * 0.9f, HALF * 0.9f, eye.x, eye.y, eye.z, uv, tg * 8, tailColor)) {
                            emitted++
                        }
                    }
                    continue
                }
            }
            if (ndv < -0.05f) continue

            // —— 表面代码雨：列在局部参数空间里稳定，下落方向按世界重力 ——
            val col = skin.column[i]
            val speed = (24f + 20f * MatrixHash.rnd(col * 7919 + 17)) * speedMul
            val trail = 10f + 10f * MatrixHash.rnd(col * 131 + 5)
            val period = SPAN_ROWS + trail + 18f + 30f * MatrixHash.rnd(col * 977 + 3)
            val row = (topY - wy) / CELL
            val head = fract(t * speed / period + MatrixHash.rnd(col * 31 + 11)) * period
            val along = head - row
            var isHead = false
            var lum = when {
                along >= 0f && along < 1f -> { isHead = true; 1f }
                along >= 1f && along < trail -> { val k = 1f - (along - 1f) / trail; 0.85f * k * k }
                else -> 0f
            }
            val fres = 1f - ndv.coerceIn(0f, 1f)
            val base = 0.10f + 0.30f * fres * fres + (if (skin.rim[i]) 0.14f else 0f)
            if (lum < base) lum = base
            var cyan = 0.22f * approach
            var lift = 0f

            if (ringFront > -0.5f) {
                val d = (ly - ringFront) / 0.016f
                val band = exp(-d * d) * ringEnv
                if (band > 0.02f) {
                    lum = max(lum, 0.35f + 0.65f * band)
                    cyan = max(cyan, 0.75f * band)
                    lift = 0.0013f * band
                    if (band > 0.6f) isHead = true
                }
            }
            lum = min(1f, lum * (1f + 0.28f * approach))

            var drop = 0f
            if (live) {
                val delay = 0.24f * r1 + 0.12f * topness
                val u = (phone.liveAge - delay) / SUMMON_FALL
                if (u <= 0f) continue
                if (u < 1f) {
                    drop = (0.05f + 0.07f * r2) * (1f - u * u)
                    isHead = true
                    lum = 0.95f
                    cyan = max(cyan, 0.35f)
                } else {
                    val flash = exp(-(phone.liveAge - delay - SUMMON_FALL) / 0.09f)
                    if (flash > 0.05f) {
                        lum = max(lum, 0.5f + 0.5f * flash)
                        cyan = max(cyan, 0.6f * flash)
                        if (flash > 0.4f) isHead = true
                    }
                }
            }
            if (answered) {
                lum = maxOf(lum, 0.30f + 0.70f * connectFlash, 0.32f + 0.40f * absorb)
                cyan = maxOf(cyan, 0.85f * connectFlash, 0.55f * absorb)
                if (connectFlash > 0.45f) isHead = true
                if (inhaleFront > -0.5f) {
                    val d = (ly - inhaleFront) / 0.020f
                    val band = exp(-d * d) * (0.35f + 0.65f * absorb)
                    if (band > 0.03f) {
                        lum = max(lum, 0.45f + 0.55f * band)
                        cyan = max(cyan, 0.80f * band)
                        if (band > 0.55f) isHead = true
                    }
                }
            }
            if (dismissing) lum *= 0.8f

            val tickRate = if (isHead) 16f else 3.5f + 10f * ringEnv + 6f * connectFlash + 9f * absorb
            val g = glyphAt(seed, floor(t * tickRate + r2 * 7f).toInt())
            val cell = if (isHead) MatrixRoomAtlas.HEAD_OFFSET + g else g
            val color = GlyphColor.LEVELS[GlyphColor.level(lum * vis, isHead, cyan)]
            if (color == 0) continue

            // 字符朝向：贴合曲面，掠射角处轻微转向视线以保住轮廓可读性；字头按世界重力朝上
            var qnx = nwx + vx * 0.55f * fres
            var qny = nwy + vy * 0.55f * fres
            var qnz = nwz + vz * 0.55f * fres
            val ql = sqrt(qnx * qnx + qny * qny + qnz * qnz).coerceAtLeast(1e-5f)
            qnx /= ql; qny /= ql; qnz /= ql
            var ux = -qnx * qny
            var uy = 1f - qny * qny
            var uz = -qnz * qny
            var ul = sqrt(ux * ux + uy * uy + uz * uz)
            if (ul < 0.2f) {
                val d = eyx * qnx + eyy * qny + eyz * qnz
                ux = eyx - qnx * d; uy = eyy - qny * d; uz = eyz - qnz * d
                ul = sqrt(ux * ux + uy * uy + uz * uz).coerceAtLeast(1e-5f)
            }
            ux /= ul; uy /= ul; uz /= ul
            val rx = uy * qnz - uz * qny
            val ry = uz * qnx - ux * qnz
            val rz = ux * qny - uy * qnx

            val off = SURFACE_OFFSET + lift
            writeQuad(
                positions, attrs,
                wx + nwx * off, wy + nwy * off + drop, wz + nwz * off,
                rx * HALF, ry * HALF, rz * HALF,
                ux * HALF, uy * HALF, uz * HALF,
                uv, cell * 8, color,
            )
            emitted++
        }
        return emitted
    }

    /** 螺旋电话线：字符沿线身排列，信号（代码）顺着硬连线向下流。 */
    private fun emitCord(
        phone: PhoneFxVisual,
        eye: P3,
        t: Float,
        level: Float,
        positions: ByteBuffer,
        attrs: ByteBuffer,
        uv: FloatArray,
        startCount: Int,
        maxQuads: Int,
    ): Int {
        var emitted = startCount
        val answered = phone.phase == PhoneFxPhase.ANSWERED
        val dismissing = phone.phase == PhoneFxPhase.DISMISSING
        val live = phone.phase == PhoneFxPhase.LIVE
        val vis = if (answered) 1f else level
        val a = phone.outAge
        if (dismissing && a > 0.36f) return emitted
        val n = MatrixPhoneGeometry.CORD_SKIN_COUNT
        val rows = MatrixPhoneGeometry.CORD_LENGTH / CORD_CELL
        if (answered && a > MatrixExitVortex.COLLAPSE_START + 0.30f) return emitted
        // 常态：代码顺线往下流；接通后反向，沿硬连线上涌进话筒
        val head = if (answered) (rows + 4f) - fract(a * 3.0f) * (rows + 18f) else fract(t * 0.95f + 0.21f) * (rows + 26f)

        for (k in 0 until n) {
            if (emitted + 2 >= maxQuads) break
            val u = (k + 0.5f) / n
            if (live && phone.liveAge < 0.16f + u * 0.28f) continue
            val p = cordWorld(phone, MatrixPhoneGeometry.cordSpinePoint(u))
            val pn = cordWorld(phone, MatrixPhoneGeometry.cordSpinePoint(min(1f, u + 0.012f)))
            var tx = pn.x - p.x; var ty = pn.y - p.y; var tz = pn.z - p.z
            val tl = sqrt(tx * tx + ty * ty + tz * tz).coerceAtLeast(1e-6f)
            tx /= tl; ty /= tl; tz /= tl
            // 字头朝线身上方（-切线），正面朝向视线
            val upx = -tx; val upy = -ty; val upz = -tz
            var vx = eye.x - p.x; var vy = eye.y - p.y; var vz = eye.z - p.z
            val vl = sqrt(vx * vx + vy * vy + vz * vz).coerceAtLeast(1e-5f)
            vx /= vl; vy /= vl; vz /= vl
            var rx = upy * vz - upz * vy
            var ry = upz * vx - upx * vz
            var rz = upx * vy - upy * vx
            val rl = sqrt(rx * rx + ry * ry + rz * rz)
            if (rl < 1e-4f) continue
            rx /= rl; ry /= rl; rz /= rl
            val fx = ry * upz - rz * upy
            val fy = rz * upx - rx * upz
            val fz = rx * upy - ry * upx

            val seed = 7700 + k * 53
            val row = u * rows
            val along = if (answered) row - head else head - row
            var isHead = false
            var lum = when {
                along >= 0f && along < 1f -> { isHead = true; 0.95f }
                along >= 1f && along < 14f -> 0.75f * (1f - (along - 1f) / 14f).pow(1.6f)
                else -> 0f
            }
            lum = max(lum, 0.11f)
            var cyan = 0.2f * phone.earApproach
            if (answered) {
                val absorb = smooth01((a - 0.35f) / 1.60f)
                lum = max(lum, 0.22f + 0.30f * absorb)
                cyan = max(cyan, if (isHead) 0.85f else 0.45f * absorb)
            }
            if (dismissing) lum *= (1f - a / 0.36f).coerceAtLeast(0f)

            val g = glyphAt(seed, floor(t * (if (isHead) 14f else 4f)).toInt())
            val cell = if (isHead) MatrixRoomAtlas.HEAD_OFFSET + g else g
            val color = GlyphColor.LEVELS[GlyphColor.level(lum * vis, isHead, cyan)]
            if (color == 0) continue
            val off = 0.0028f
            writeQuad(
                positions, attrs,
                p.x + fx * off, p.y + fy * off, p.z + fz * off,
                rx * CORD_HALF, ry * CORD_HALF, rz * CORD_HALF,
                upx * CORD_HALF, upy * CORD_HALF, upz * CORD_HALF,
                uv, cell * 8, color,
            )
            emitted++
        }
        return emitted
    }

    /** 电话线末端垂向地面的一缕代码细线：硬连线「接入矩阵」；接通时信号沿它奔向地面。 */
    private fun emitThread(
        phone: PhoneFxVisual,
        eye: P3,
        t: Float,
        level: Float,
        positions: ByteBuffer,
        attrs: ByteBuffer,
        uv: FloatArray,
        startCount: Int,
        maxQuads: Int,
    ): Int {
        var emitted = startCount
        if (phone.phase == PhoneFxPhase.DISMISSING) return emitted
        val answered = phone.phase == PhoneFxPhase.ANSWERED
        val tip = cordWorld(phone, MatrixPhoneGeometry.cordSpinePoint(1f))
        val length = min(tip.y - phone.floorY - 0.02f, 1.15f)
        if (length < 0.10f) return emitted
        val rows = (length / THREAD_CELL).toInt()

        val headRow: Float
        val trail: Float
        val gain: Float
        var visibleRows = rows
        if (answered) {
            // 代码从地面沿细线上涌、汇入电话线（反向），话筒收拢前熄灭
            headRow = rows - fract(phone.outAge * 1.2f) * (rows + 22f)
            trail = 22f
            gain = 0.85f * (1f - smooth01((phone.outAge - (MatrixExitVortex.COLLAPSE_START - 0.40f)) / 0.30f))
        } else {
            val grow = (phone.liveAge - 0.42f) * 1.8f
            if (grow <= 0f) return emitted
            visibleRows = min(rows, (grow / THREAD_CELL).toInt())
            headRow = fract(t * 0.42f + 0.37f) * (rows + 18f)
            trail = 16f
            gain = 0.55f * level
        }
        if (gain <= 0.01f) return emitted
        val hi = if (answered) min(visibleRows - 1, (headRow + trail).toInt()) else min(visibleRows - 1, floor(headRow).toInt())
        val lo = if (answered) max(0, floor(headRow).toInt()) else max(0, (headRow - trail).toInt())
        for (r in lo..hi) {
            if (emitted >= maxQuads) break
            val along = if (answered) r - headRow else headRow - r
            if (along < 0f || along >= trail) continue
            val head = along < 1f
            val depthFade = 1f - 0.55f * r / rows.coerceAtLeast(1)
            val lum = (if (head) 1f else 0.85f * (1f - along / trail).pow(1.5f)) * gain * depthFade
            val g = glyphAt(9300 + r * 41, floor(t * 10f).toInt())
            val cell = if (head) MatrixRoomAtlas.HEAD_OFFSET + g else g
            val color = GlyphColor.LEVELS[GlyphColor.level(lum, head, if (answered && head) 0.7f else 0f)]
            if (color == 0) continue
            if (writeEyeBillboardQuad(positions, attrs, tip.x, tip.y - (r + 0.5f) * THREAD_CELL, tip.z, THREAD_HALF, THREAD_HALF, eye.x, eye.y, eye.z, uv, cell * 8, color)) {
                emitted++
            }
        }
        return emitted
    }

    /** 与 [MatrixScene] 中电话线实体的 `Quat(Z, swayX) * Quat(X, swayZ)` 摆动严格一致。 */
    private fun cordWorld(phone: PhoneFxVisual, p: P3): P3 {
        val cosX = kotlin.math.cos(phone.cordSwayX); val sinX = kotlin.math.sin(phone.cordSwayX)
        val cosZ = kotlin.math.cos(phone.cordSwayZ); val sinZ = kotlin.math.sin(phone.cordSwayZ)
        val y1 = p.y * cosZ - p.z * sinZ
        val z1 = p.y * sinZ + p.z * cosZ
        val x2 = p.x * cosX - y1 * sinX
        val y2 = p.x * sinX + y1 * cosX
        return P3(phone.cordSocket.x + x2, phone.cordSocket.y + y2, phone.cordSocket.z + z1)
    }

    private fun fract(x: Float): Float = x - floor(x)
}
