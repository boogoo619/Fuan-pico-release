package com.fuan.notes.ui.matrix

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 空中「记忆残响（Memory Echoes）」纯绿锐利长句渲染与「念力解构 · 旋流化风消散」系统：
 *
 * 1. **纯正矩阵绿 + 极高锐度字模 [MatrixEchoAtlas]**（`2048 × 2048` 透明底，`16 × 16` 共 256 格，每格 `128 px`）：
 *    - 采用 `Paint.Style.FILL` + `Typeface.NORMAL`（无描边加粗、无模糊外晕），配合 `BlendingMode.TRANSPARENT`
 *      与纯正矩阵翠绿顶点色 [GlyphColor.pureMatrixGreen]，汉字笔画锋利通透、不被后方墙面杂光冲淡。
 * 2. **长句高丰度静谧浮游**：
 *    - 同屏在前方与两侧净空（`1.05～2.40 m`、`±70°`）错落悬停 **8～9 条** 10～28 字长句与标题/双链，固定在三维空间静谧呼吸。
 * 3. **超能力触碰交互 —— 「指尖多米诺解构波 · 旋流微尘化风消散」**（取代生硬的三维爆炸）：
 *    - 当手指或手掌轻触/拂过词句的某一处时，词句不会整条瞬间炸开，而是**从触碰点向左右两端荡开一道乱码解构涟漪**；
 *    - 波前扫过的字符依次高频闪烁逆向编译为片假名、轻盈浮起脱离字列，随后受**三维螺旋旋流场（3D Helical Curl Flow）**与你的挥手尾流牵引，
 *      像一缕失重的翡翠荧光烟尘般随手势盘旋上浮、边流淌边**平滑缩小为微光星尘消散于无形**，同时无声拨开周围下落的雨丝。
 */
internal class MatrixEchoAtlas private constructor(
    val bitmap: Bitmap,
    val uv: FloatArray,
    val cellAdvanceRatio: FloatArray,
    private val charToCell: Map<String, Int>,
    val cipherStart: Int,
    val cipherCount: Int,
) {
    fun cellOf(ch: String): Int = charToCell[ch] ?: (cipherStart + ((ch.hashCode() and 0x7FFF) % cipherCount))

    companion object {
        const val COLUMNS = 16
        const val ROWS = 16
        private const val TOTAL = COLUMNS * ROWS
        private const val CELL = 128
        private const val CIPHER_COUNT = 26

        fun build(digest: MatrixNoteDigest): MatrixEchoAtlas {
            val unique = LinkedHashSet<String>()
            fun collect(s: String) {
                var i = 0
                while (i < s.length && unique.size < TOTAL - CIPHER_COUNT) {
                    val cp = s.codePointAt(i)
                    i += Character.charCount(cp)
                    if (!Character.isWhitespace(cp)) unique += String(Character.toChars(cp))
                }
            }
            collect(digest.title)
            digest.highlights.forEach(::collect)
            digest.phrases.forEach(::collect)

            val w = COLUMNS * CELL
            val h = ROWS * CELL
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.TRANSPARENT)
            val canvas = Canvas(bmp)

            val cjkFont = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            val latinFont = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                color = Color.WHITE
                textAlign = Paint.Align.CENTER
                style = Paint.Style.FILL
            }

            val map = HashMap<String, Int>(unique.size * 2)
            val advances = FloatArray(TOTAL) { 0.85f }

            fun drawCrispGlyph(slot: Int, ch: String, mirror: Boolean = false) {
                val cx = (slot % COLUMNS) * CELL + CELL / 2f
                val cy = (slot / COLUMNS) * CELL + CELL / 2f
                val cp = ch.codePointAt(0)
                val isCjk = cp >= 0x2E80
                paint.typeface = if (isCjk) cjkFont else latinFont
                val fontSize = CELL * (if (isCjk) 0.70f else 0.74f)
                paint.textSize = fontSize
                val measuredRatio = (paint.measureText(ch) / fontSize).coerceIn(0.42f, 1.06f)
                advances[slot] = if (isCjk) max(0.98f, measuredRatio) else max(0.56f, measuredRatio)

                val fm = paint.fontMetrics
                val baselineOffset = -(fm.ascent + fm.descent) * 0.5f

                canvas.save()
                canvas.clipRect(cx - CELL / 2f + 4f, cy - CELL / 2f + 4f, cx + CELL / 2f - 4f, cy + CELL / 2f - 4f)
                canvas.translate(cx, cy)
                if (mirror) canvas.scale(-1f, 1f)
                canvas.drawText(ch, 0f, baselineOffset, paint)
                canvas.restore()
            }

            var cursor = 0
            for (ch in unique) {
                map[ch] = cursor
                drawCrispGlyph(cursor, ch, mirror = false)
                cursor++
            }
            val cipherStart = cursor
            val katas = "ｱｲｳｴｵｶｷｸｹｺｻｼｽｾｿﾀﾁﾂﾃﾄﾅﾆﾇﾈﾉﾊﾋﾌﾍﾎ01234579"
            for (k in 0 until CIPHER_COUNT) {
                val slot = cipherStart + k
                if (slot >= TOTAL) break
                drawCrispGlyph(slot, katas[k % katas.length].toString(), mirror = k % 2 == 1)
            }

            val uv = FloatArray(TOTAL * 8)
            val invU = 1f / COLUMNS
            val invV = 1f / ROWS
            for (g in 0 until TOTAL) {
                val u0 = (g % COLUMNS) * invU
                val u1 = u0 + invU
                val vTop = 1f - (g / COLUMNS) * invV
                val vBottom = vTop - invV
                val o = g * 8
                uv[o] = u0; uv[o + 1] = vBottom
                uv[o + 2] = u1; uv[o + 3] = vBottom
                uv[o + 4] = u1; uv[o + 5] = vTop
                uv[o + 6] = u0; uv[o + 7] = vTop
            }
            return MatrixEchoAtlas(bmp, uv, advances, map, cipherStart, CIPHER_COUNT)
        }
    }
}

/**
 * 管理空中同时悬停的 8～9 条锐利纯绿长句及其「多米诺念力解构 → 旋流微尘消散」粒子池（72/90 FPS 零 GC 更新）。
 */
internal class MatrixEchoController(
    val digest: MatrixNoteDigest,
    val atlas: MatrixEchoAtlas,
) {
    internal class DissolveTrigger(val origin: P3, val handVel: P3)

    private class PhraseGlyph(val cell: Int, val localX: Float, val seed: Int)

    private class EchoSlot {
        var active = false
        var text = ""
        var isTitle = false
        var isBulletTimeClimax = false
        var center = P3.ZERO
        var right = P3(1f, 0f, 0f)
        var charSize = 0.024f
        var halfSpan = 0.20f
        var glyphs: Array<PhraseGlyph> = emptyArray()
        var age = 0f
        var delayLeft = 0f
        var condenseDur = 0.68f
        var holdDur = 5.8f
        var dissolveDur = 1.15f

        // 念力触碰后的渐进多米诺解构状态
        var unraveling = false
        var unravelTouchX = 0f
        var unravelAge = 0f
        var unravelHandVel = P3.ZERO
        var glyphPeeled: BooleanArray = BooleanArray(0)
    }

    private val slots = Array(MAX_SLOTS) { EchoSlot() }
    private var phraseCursor = 0
    private var spawnCooldown = 0.42f
    private var spawnedTotal = 0
    private var seedCounter = 17

    // 念力旋流星尘粒子池（SoA 零分配）
    private val pActive = BooleanArray(MAX_PARTICLES)
    private val pCell = IntArray(MAX_PARTICLES)
    private val pX = FloatArray(MAX_PARTICLES)
    private val pY = FloatArray(MAX_PARTICLES)
    private val pZ = FloatArray(MAX_PARTICLES)
    private val pVx = FloatArray(MAX_PARTICLES)
    private val pVy = FloatArray(MAX_PARTICLES)
    private val pVz = FloatArray(MAX_PARTICLES)
    private val pAge = FloatArray(MAX_PARTICLES)
    private val pLife = FloatArray(MAX_PARTICLES)
    private val pHalf = FloatArray(MAX_PARTICLES)
    private val pFlash = FloatArray(MAX_PARTICLES)
    private val pSwirl = FloatArray(MAX_PARTICLES)
    private val pBuoyancy = FloatArray(MAX_PARTICLES)
    private val pSeed = IntArray(MAX_PARTICLES)
    private var pCursor = 0

    private val prevHandPos = arrayOf<P3?>(null, null)

    /** 立掌触发尼奥子弹时间：沿微码折光涟漪扩散半径在环场净空同步定格显影最多 8 条笔记主标题、双链与长句。 */
    fun onBulletTimeEnter(shockOrigin: P3, eye: P3, headForward: P3, rooms: List<RoomTriangles>) {
        val picks = LinkedHashSet<String>()
        picks += digest.title
        digest.phrases.forEach { if (picks.size < 8) picks += it }
        digest.highlights.forEach { if (picks.size < 8) picks += it }

        val baseYaw = if (headForward.x * headForward.x + headForward.z * headForward.z < 1e-5f) 0f
        else atan2(-headForward.x, -headForward.z)
        val offsetsYaw = floatArrayOf(0f, -0.48f, 0.48f, -0.92f, 0.92f, -0.26f, 0.28f, -1.22f)
        val offsetsY = floatArrayOf(0.20f, 0.04f, -0.06f, 0.26f, -0.16f, -0.26f, 0.34f, 0.08f)
        val targetsDist = floatArrayOf(1.28f, 1.50f, 1.46f, 1.78f, 1.74f, 1.96f, 2.05f, 1.65f)

        picks.forEachIndexed { idx, phrase ->
            val slot = slots.firstOrNull { !it.active }
                ?: slots.minByOrNull { if (it.isBulletTimeClimax) 999f else -it.age }
                ?: return@forEachIndexed
            val yaw = baseYaw + offsetsYaw.getOrElse(idx) { 0f }
            val dy = offsetsY.getOrElse(idx) { 0f }
            val wantedDist = targetsDist.getOrElse(idx) { 1.55f }
            val pos = resolveSafeSpot(rooms, eye, yaw, dy, wantedDist) ?: return@forEachIndexed
            val distFromPalm = (pos - shockOrigin).length()
            val waveDelay = (distFromPalm / MatrixTuning.SHOCKWAVE_SPEED).coerceIn(0.04f, 0.65f)
            configureSlot(
                slot = slot,
                phrase = phrase,
                center = pos,
                eye = eye,
                isTitle = idx == 0,
                climax = true,
                delay = waveDelay,
            )
        }
    }

    /** 放下手掌解除子弹时间：悬停词句从中心向两侧柔和解构随雨流淌消散。 */
    fun onBulletTimeRelease() {
        for (slot in slots) {
            if (!slot.active) continue
            if (slot.delayLeft > 0f) {
                slot.active = false
                continue
            }
            if (!slot.unraveling) {
                slot.unraveling = true
                slot.unravelTouchX = 0f
                slot.unravelAge = 0f
                slot.unravelHandVel = P3(0f, -0.85f, 0f)
            }
        }
    }

    /**
     * 每帧推进残响凝结/呼吸/消散、指尖念力多米诺解构与旋流微尘消散。
     */
    fun tickAndRender(
        dt: Float,
        flowDt: Float,
        realTime: Float,
        level: Float,
        frozen: Float,
        dissolveExit: Float,
        eye: P3,
        headForward: P3,
        hands: List<CodeHandVisual>,
        rooms: List<RoomTriangles>,
        positions: ByteBuffer,
        attrs: ByteBuffer,
        maxQuads: Int = CAPACITY,
    ): Pair<Int, DissolveTrigger?> {
        positions.position(0); positions.limit(positions.capacity())
        attrs.position(0); attrs.limit(attrs.capacity())

        // 1. 计算双手真实挥动速度并检测指尖/手掌轻触词句触发「念力解构涟漪」
        var trigger: DissolveTrigger? = null
        val handVels = Array(2) { P3.ZERO }
        for (h in hands) {
            val idx = if (h.isRight) 1 else 0
            val prev = prevHandPos[idx]
            if (prev != null && dt > 1e-4f) {
                handVels[idx] = ((h.palmCenter - prev) * (1f / dt)).let { v ->
                    val l = v.length()
                    if (l > 3.6f) v * (3.6f / l) else v
                }
            }
            prevHandPos[idx] = h.palmCenter
        }
        if (hands.isEmpty()) { prevHandPos[0] = null; prevHandPos[1] = null }

        if (dissolveExit < 0.05f) {
            for (slot in slots) {
                if (!slot.active || slot.unraveling || slot.delayLeft > 0f || slot.age < 0.16f) continue
                for (h in hands) {
                    val hVel = handVels[if (h.isRight) 1 else 0]
                    val hitPoint = findTouchPointOnEcho(slot, h)
                    if (hitPoint != null) {
                        slot.unraveling = true
                        slot.unravelTouchX = (hitPoint - slot.center).dot(slot.right)
                        slot.unravelAge = 0f
                        slot.unravelHandVel = hVel
                        trigger = DissolveTrigger(hitPoint, hVel)
                        break
                    }
                }
            }
        }

        // 2. 常态自动维持 8～9 条长句在空间不同景深与高低层次错落浮现
        val isFrozen = frozen > 0.45f
        if (!isFrozen && dissolveExit <= 0.01f) {
            spawnCooldown -= dt
            val activeCount = slots.count { it.active && !it.unraveling }
            if (spawnCooldown <= 0f && activeCount < TARGET_AMBIENT_ECHOES) {
                if (trySpawnAmbientEcho(eye, headForward, rooms)) {
                    spawnCooldown = if (spawnedTotal <= 4) 0.26f else (0.48f + (seedCounter % 4) * 0.11f)
                } else {
                    spawnCooldown = 0.25f
                }
            }
        }

        // 3. 更新活跃长句（若正处于念力解构态，则推进多米诺解构波，将扫过的字符逐个剥离进旋流星尘池）
        var emitted = 0
        val uv = atlas.uv
        for (slot in slots) {
            if (!slot.active) continue
            if (slot.delayLeft > 0f) {
                slot.delayLeft -= dt
                continue
            }
            if (slot.unraveling) {
                slot.unravelAge += dt
                val allPeeled = stepSlotUnraveling(slot, eye)
                if (allPeeled) {
                    slot.active = false
                    continue
                }
            } else {
                val timeStep = if (isFrozen) {
                    if (slot.age < slot.condenseDur) dt else 0f
                } else {
                    max(dt, flowDt * 0.65f)
                }
                slot.age += timeStep
                val totalLife = slot.condenseDur + slot.holdDur + slot.dissolveDur
                if (slot.age >= totalLife) {
                    slot.active = false
                    continue
                }
            }
            emitted = emitEchoSlot(slot, realTime, level, frozen, dissolveExit, eye, positions, attrs, uv, emitted, maxQuads)
        }

        // 4. 更新并绘制三维念力旋流化尘粒子池（边盘旋流淌边平滑缩小消散）
        val pDt = if (isFrozen) dt * 0.18f else dt
        emitted = stepAndEmitParticles(pDt, realTime, level, frozen, eye, positions, attrs, uv, emitted, maxQuads)

        return emitted to trigger
    }

    /**
     * 推进单条词句从触碰点向两侧蔓延的念力解构波：
     * 波前抵达每个字符时，将其无声剥离为盘旋流淌的翡翠星尘缕。
     * @return 该句所有字符是否均已剥离完毕。
     */
    private fun stepSlotUnraveling(slot: EchoSlot, eye: P3): Boolean {
        val glyphs = slot.glyphs
        if (glyphs.isEmpty()) return true
        // 首帧仅剥离指尖正下方 1.3 cm 内的单颗受触字符，随后以 0.24 m/s（约每 100ms 剥离一字）向两侧清晰递进蔓延
        val waveReach = UNRAVEL_CONTACT_HALF + slot.unravelAge * UNRAVEL_WAVE_SPEED
        val toEye = (eye - slot.center).normalized()
        val downwardRelease = slot.unravelHandVel.y < -0.45f &&
            abs(slot.unravelHandVel.x) + abs(slot.unravelHandVel.z) < 0.15f
        var remaining = 0

        for (i in glyphs.indices) {
            if (slot.glyphPeeled[i]) continue
            val g = glyphs[i]
            val dist = abs(g.localX - slot.unravelTouchX)
            if (dist <= waveReach) {
                slot.glyphPeeled[i] = true
                peelGlyphIntoWisps(slot, g, toEye, downwardRelease)
            } else {
                remaining++
            }
        }
        return remaining == 0
    }

    /** 将单个被解构波扫过的字符转化为 1 枚顺手势盘旋上浮并逐渐缩小的原字流光 + 2 枚细微星尘代码絮。 */
    private fun peelGlyphIntoWisps(slot: EchoSlot, g: PhraseGlyph, toEye: P3, downwardRelease: Boolean) {
        val h1 = MatrixHash.rnd(g.seed * 13 + 1)
        val h2 = MatrixHash.rnd(g.seed * 13 + 5)
        val h3 = MatrixHash.rnd(g.seed * 13 + 9)
        val baseHalf = slot.charSize * 0.54f
        val startPos = slot.center + slot.right * g.localX + P3(0f, 0.010f, 0f) + toEye * 0.012f
        val alongSign = if (g.localX >= slot.unravelTouchX) 1f else -1f

        val handFollow = slot.unravelHandVel * 0.44f
        val upLift = if (downwardRelease) (-0.35f - 0.45f * h1) else (0.14f + 0.24f * h1)
        val lateralGlide = slot.right * (alongSign * (0.08f + 0.16f * h2))
        val depthCurl = toEye * ((h3 - 0.42f) * 0.22f)
        val primaryVel = handFollow + lateralGlide + depthCurl + P3(0f, upLift, 0f)
        val swirlSign = if ((g.seed and 1) == 0) 1f else -1f

        // 主字符流光：起始保持与词句完全一致的自然字号（不突兀放大），在盘旋漂流中平滑缩小至 0
        spawnParticle(
            cell = g.cell,
            pos = startPos,
            vel = primaryVel,
            half = baseHalf * 1.02f,
            life = 1.05f + 0.55f * h1,
            flash = 0.72f,
            swirl = swirlSign * (3.2f + 2.6f * h2),
            buoyancy = if (downwardRelease) -0.95f else (0.24f + 0.18f * h3),
            seed = g.seed,
        )

        // 伴生 2 缕极细微的荧光代码星尘絮，环绕主字盘旋逸散
        for (sp in 0..1) {
            val spSeed = g.seed * 37 + sp * 733 + 11
            val a = MatrixHash.rnd(spSeed) * 6.2831853f
            val rSpd = 0.12f + 0.22f * MatrixHash.rnd(spSeed + 3)
            val wispOffsetVel = P3(cos(a) * rSpd, (MatrixHash.rnd(spSeed + 5) - 0.25f) * 0.24f, sin(a) * rSpd)
            val cipherCell = atlas.cipherStart + ((spSeed and 0x7FFF) % atlas.cipherCount)
            spawnParticle(
                cell = cipherCell,
                pos = startPos + P3((h2 - 0.5f) * 0.014f, (h3 - 0.5f) * 0.014f, 0f),
                vel = primaryVel * 0.82f + wispOffsetVel,
                half = baseHalf * (0.42f + 0.18f * MatrixHash.rnd(spSeed + 7)),
                life = 0.72f + 0.48f * MatrixHash.rnd(spSeed + 9),
                flash = 0.55f,
                swirl = -swirlSign * (4.5f + 3.0f * MatrixHash.rnd(spSeed + 13)),
                buoyancy = if (downwardRelease) -0.80f else 0.30f,
                seed = spSeed,
            )
        }
    }

    private fun trySpawnAmbientEcho(eye: P3, headForward: P3, rooms: List<RoomTriangles>): Boolean {
        val slot = slots.firstOrNull { !it.active } ?: return false
        val baseYaw = if (headForward.x * headForward.x + headForward.z * headForward.z < 1e-5f) 0f
        else atan2(-headForward.x, -headForward.z)

        val isOpeningTitle = spawnedTotal == 0
        val list = digest.phrases
        val phrase = if (isOpeningTitle) {
            digest.title
        } else {
            var picked = list[(phraseCursor++) % list.size]
            for (k in 0 until min(list.size, 6)) {
                if (slots.none { it.active && it.text == picked }) break
                picked = list[(phraseCursor++) % list.size]
            }
            picked
        }
        val isTitle = phrase == digest.title

        for (attempt in 0..9) {
            val s = ++seedCounter
            val yawOffset = if (isOpeningTitle && attempt == 0) {
                0f
            } else {
                val u = ((spawnedTotal * 0.618034f + attempt * 0.27f) % 1f) * 2f - 1f
                u * 1.22f
            }
            val dy = if (isOpeningTitle) 0.16f else (-0.34f + MatrixHash.unit(s, attempt + 3) * 0.82f)
            val wantedDist = if (isOpeningTitle) 1.32f else (1.04f + MatrixHash.unit(s, attempt + 5) * 1.32f)
            val pos = resolveSafeSpot(rooms, eye, baseYaw + yawOffset, dy, wantedDist) ?: continue
            val overlaps = slots.any { other ->
                other.active &&
                    abs(other.center.y - pos.y) < 0.16f &&
                    (other.center - pos).length() < (other.halfSpan + 0.26f)
            }
            if (overlaps) continue
            spawnedTotal++
            configureSlot(slot, phrase, pos, eye, isTitle = isTitle, climax = false, delay = 0f)
            return true
        }
        return false
    }

    private fun resolveSafeSpot(rooms: List<RoomTriangles>, eye: P3, yaw: Float, dy: Float, wantedDist: Float): P3? {
        val slope = dy / wantedDist.coerceAtLeast(0.5f)
        val clear = if (rooms.isEmpty()) wantedDist + 0.3f
        else MatrixTextPlacement.clearDistanceAll(rooms, eye, yaw, wantedDist + 0.18f, slope, scale = 0.32f)
        if (clear < 0.68f) return null
        val dist = min(wantedDist, clear - 0.14f).coerceAtLeast(0.62f)
        val fx = -sin(yaw); val fz = -cos(yaw)
        return P3(eye.x + fx * dist, eye.y + slope * dist, eye.z + fz * dist)
    }

    private fun configureSlot(
        slot: EchoSlot,
        phrase: String,
        center: P3,
        eye: P3,
        isTitle: Boolean,
        climax: Boolean,
        delay: Float,
    ) {
        val cpLen = phrase.codePointCount(0, phrase.length)
        val charSize = when {
            isTitle -> 0.032f
            phrase in digest.highlights && cpLen <= 12 -> 0.025f
            cpLen >= 20 -> 0.021f
            else -> 0.023f
        }
        val tempCells = ArrayList<Int>(cpLen)
        val tempAdv = ArrayList<Float>(cpLen)
        var i = 0
        while (i < phrase.length) {
            val cp = phrase.codePointAt(i)
            i += Character.charCount(cp)
            if (Character.isWhitespace(cp)) {
                tempCells += -1
                tempAdv += charSize * 0.48f
                continue
            }
            val ch = String(Character.toChars(cp))
            val c = atlas.cellOf(ch)
            tempCells += c
            tempAdv += atlas.cellAdvanceRatio[c] * charSize * 1.08f
        }
        if (tempCells.none { it >= 0 }) return
        val totalWidth = tempAdv.sum()
        var cursorX = -totalWidth * 0.5f
        val builtList = ArrayList<PhraseGlyph>(tempCells.size)
        for (idx in tempCells.indices) {
            val adv = tempAdv[idx]
            val cx = cursorX + adv * 0.5f
            cursorX += adv
            val cell = tempCells[idx]
            if (cell >= 0) {
                builtList += PhraseGlyph(cell, cx, MatrixHash.hash(seedCounter, idx, cell, 37))
            }
        }
        val built = builtList.toTypedArray()

        val toEye = P3(eye.x - center.x, 0f, eye.z - center.z).let {
            if (it.lengthSquared() < 1e-5f) P3(0f, 0f, 1f) else it.normalized()
        }
        val right = P3.UP.cross(toEye).normalized()

        slot.active = true
        slot.text = phrase
        slot.isTitle = isTitle
        slot.isBulletTimeClimax = climax
        slot.center = center
        slot.right = right
        slot.charSize = charSize
        slot.halfSpan = totalWidth * 0.5f + ECHO_HALF_SPAN_PAD
        slot.glyphs = built
        slot.age = 0f
        slot.delayLeft = delay
        slot.condenseDur = if (climax) 0.42f else 0.68f
        slot.holdDur = if (isTitle) 6.8f else 5.6f
        slot.dissolveDur = 1.20f
        slot.unraveling = false
        slot.unravelTouchX = 0f
        slot.unravelAge = 0f
        slot.unravelHandVel = P3.ZERO
        slot.glyphPeeled = BooleanArray(built.size)
    }

    private fun findTouchPointOnEcho(slot: EchoSlot, hand: CodeHandVisual): P3? =
        findTouchPointOnSegment(slot.center, slot.right, slot.halfSpan, hand)

    private fun spawnParticle(
        cell: Int,
        pos: P3,
        vel: P3,
        half: Float,
        life: Float,
        flash: Float,
        swirl: Float,
        buoyancy: Float,
        seed: Int,
    ) {
        val idx = (pCursor++) % MAX_PARTICLES
        pActive[idx] = true
        pCell[idx] = cell
        pX[idx] = pos.x; pY[idx] = pos.y; pZ[idx] = pos.z
        pVx[idx] = vel.x; pVy[idx] = vel.y; pVz[idx] = vel.z
        pAge[idx] = 0f
        pLife[idx] = life
        pHalf[idx] = half
        pFlash[idx] = flash
        pSwirl[idx] = swirl
        pBuoyancy[idx] = buoyancy
        pSeed[idx] = seed
    }

    private fun emitEchoSlot(
        slot: EchoSlot,
        realTime: Float,
        level: Float,
        frozen: Float,
        dissolveExit: Float,
        eye: P3,
        positions: ByteBuffer,
        attrs: ByteBuffer,
        uv: FloatArray,
        startEmitted: Int,
        maxQuads: Int,
    ): Int {
        var emitted = startEmitted
        val glyphs = slot.glyphs
        if (glyphs.isEmpty()) return emitted

        val toEye = (eye - slot.center).normalized()
        val up = toEye.cross(slot.right).normalized()
        val half = slot.charSize * 0.54f
        val dissolveStart = slot.condenseDur + slot.holdDur
        val waveReach = if (slot.unraveling) (UNRAVEL_CONTACT_HALF + slot.unravelAge * UNRAVEL_WAVE_SPEED) else -1f
        val preShimmerReach = waveReach + PRE_SHIMMER_SPAN

        val count = glyphs.size
        for (i in 0 until count) {
            if (emitted >= maxQuads) break
            if (slot.unraveling && slot.glyphPeeled[i]) continue

            val g = glyphs[i]
            val h1 = MatrixHash.rnd(g.seed * 3 + 1)
            val staggerIn = (i.toFloat() / max(1, count - 1)) * 0.28f
            val uIn = ((slot.age - staggerIn) / max(0.15f, slot.condenseDur - 0.20f)).coerceIn(0f, 1f)
            if (uIn <= 0.005f) continue
            val easeIn = 1f - (1f - uIn).pow(3)

            var dropY = (1f - easeIn) * (0.20f + 0.12f * h1)
            var alpha = min(1f, uIn / 0.22f)
            var garbled = uIn < 0.62f
            var flash = if (uIn in 0.54f..0.78f) (1f - abs(uIn - 0.66f) / 0.12f).coerceAtLeast(0f) * 0.65f else 0f
            var liftTowardEye = 0f

            // 多米诺解构波前紧邻的 1~1.5 个字符（3.4 cm 窄带）闪出亮白翠绿并高频逆向编译为乱码，更远处的字纹丝不动保持清晰纯绿等待波前抵达
            if (slot.unraveling) {
                val dist = abs(g.localX - slot.unravelTouchX)
                if (dist <= preShimmerReach) {
                    val w = ((preShimmerReach - dist) / PRE_SHIMMER_SPAN).coerceIn(0f, 1f)
                    garbled = true
                    flash = max(flash, w * 0.92f)
                    dropY += 0.009f * w
                    liftTowardEye = 0.012f * w
                }
            } else if (slot.age > dissolveStart) {
                val staggerOut = h1 * 0.38f
                val uOut = ((slot.age - dissolveStart - staggerOut) / max(0.2f, slot.dissolveDur - 0.35f)).coerceIn(0f, 1f)
                dropY -= 0.55f * uOut * uOut
                alpha *= (1f - uOut)
                if (uOut > 0.32f) garbled = true
            }

            if (dissolveExit > 0.01f) {
                dropY -= dissolveExit * dissolveExit * (0.35f + 0.4f * h1)
                alpha *= (1f - dissolveExit)
            }

            val lum = alpha * level * (if (slot.isTitle) 1.0f else 0.94f)
            if (lum <= 0.015f) continue

            val breathY = sin(realTime * 1.8f + i * 0.38f + h1 * 2.5f) * 0.0022f * (1f - frozen)
            val pos = slot.center + slot.right * g.localX + P3(0f, dropY + breathY, 0f) + toEye * liftTowardEye
            val cell = if (garbled) {
                val rate = if (slot.unraveling) 26f else 14f
                val tick = floor(realTime * rate + i * 3f).toInt()
                atlas.cipherStart + (((g.seed xor (tick * 7919)) and 0x7FFF) % atlas.cipherCount)
            } else {
                g.cell
            }
            val rVec = slot.right * half
            val uVec = up * half
            writeQuad(
                positions, attrs,
                pos.x, pos.y, pos.z,
                rVec.x, rVec.y, rVec.z,
                uVec.x, uVec.y, uVec.z,
                uv, cell * 8,
                GlyphColor.pureMatrixGreen(lum, max(flash, frozen * 0.22f)),
            )
            emitted++
        }
        return emitted
    }

    private fun stepAndEmitParticles(
        pDt: Float,
        realTime: Float,
        level: Float,
        frozen: Float,
        eye: P3,
        positions: ByteBuffer,
        attrs: ByteBuffer,
        uv: FloatArray,
        startEmitted: Int,
        maxQuads: Int,
    ): Int {
        var emitted = startEmitted
        for (i in 0 until MAX_PARTICLES) {
            if (!pActive[i]) continue
            val u = (pAge[i] / pLife[i]).coerceIn(0f, 1f)
            if (pDt > 0f) {
                pAge[i] += pDt
                if (pAge[i] >= pLife[i]) {
                    pActive[i] = false
                    continue
                }
                // 三维螺旋旋流场（Curl Swirl）：速度方向平滑盘旋弯曲，配合微浮力形成轻烟/萤火般的超能力流淌轨迹
                val rotAngle = pSwirl[i] * pDt * (1f - 0.45f * u)
                val ca = cos(rotAngle)
                val sa = sin(rotAngle)
                val rvx = pVx[i] * ca - pVz[i] * sa
                val rvz = pVx[i] * sa + pVz[i] * ca
                val drag = exp(-1.55f * pDt)
                pVx[i] = rvx * drag
                pVz[i] = rvz * drag

                val buoy = pBuoyancy[i] * (1f - 0.65f * u)
                val waveY = sin(realTime * 4.2f + (pSeed[i] and 31)) * 0.16f
                pVy[i] = pVy[i] * exp(-1.45f * pDt) + (buoy + waveY) * pDt

                pX[i] += pVx[i] * pDt
                pY[i] += pVy[i] * pDt
                pZ[i] += pVz[i] * pDt
            }
            if (emitted >= maxQuads) continue

            // 盘旋漂流途中从原字号平滑缩小至 0，后半段化作闪烁微缩片假名星尘消融于空气
            val shrink = (1f - u).pow(0.80f)
            val lum = (1f - u.pow(1.75f)) * level
            if (lum <= 0.02f || shrink <= 0.03f) continue

            val cell = if (u > 0.44f) {
                val tick = floor(realTime * 15f + pSeed[i]).toInt()
                atlas.cipherStart + (((pSeed[i] + tick * 97) and 0x7FFF) % atlas.cipherCount)
            } else {
                pCell[i]
            }
            val flash = max(pFlash[i] * (1f - u * 3.5f).coerceAtLeast(0f), frozen * 0.28f)
            val px = pX[i]
            val py = pY[i] + (if (frozen > 0.1f) sin(realTime * 28f + i) * 0.0014f * frozen else 0f)
            val pz = pZ[i]

            val h = pHalf[i] * shrink
            val color = GlyphColor.pureMatrixGreen(lum, flash)
            if (color != 0 && writeEyeBillboardQuad(positions, attrs, px, py, pz, h, h, eye.x, eye.y, eye.z, uv, cell * 8, color)) {
                emitted++
            }
        }
        return emitted
    }

    companion object {
        const val CAPACITY = 2_400
        private const val MAX_SLOTS = 14
        private const val TARGET_AMBIENT_ECHOES = 9
        private const val MAX_PARTICLES = 960
        internal const val TOUCH_DISSOLVE_RADIUS = 0.055f
        internal const val ECHO_HALF_SPAN_PAD = 0.012f
        /** 触碰首帧仅剥离指尖落点半径 1.3 cm 内的单颗字符，绝不整片同时散开。 */
        private const val UNRAVEL_CONTACT_HALF = 0.013f
        /** 波前紧邻预闪烁乱码窄带（3.4 cm ≈ 1.4 个字符宽），让传导边缘锐利可辨。 */
        private const val PRE_SHIMMER_SPAN = 0.034f
        /** 多米诺解构波沿句子向两端推进的速度（0.24 m/s ≈ 每秒逐字剥离约 10 个字，肉眼可清晰看见从触点往两侧一字一字散开）。 */
        private const val UNRAVEL_WAVE_SPEED = 0.24f

        /** 判断手部五指指尖或掌心是否真实触及给定空间词句线段（纯几何，可供单测直接验证）。 */
        internal fun findTouchPointOnSegment(
            center: P3,
            right: P3,
            halfSpan: Float,
            hand: CodeHandVisual,
        ): P3? {
            val pts = arrayOf(
                hand.joints.getOrNull(10),
                hand.joints.getOrNull(15),
                hand.joints.getOrNull(5),
                hand.joints.getOrNull(20),
                hand.joints.getOrNull(25),
                hand.palmCenter,
            )
            for (pt in pts) {
                if (pt == null) continue
                val rel = pt - center
                val along = rel.dot(right).coerceIn(-halfSpan, halfSpan)
                val closest = center + right * along
                if ((pt - closest).length() <= TOUCH_DISSOLVE_RADIUS) return pt
            }
            return null
        }
    }
}
