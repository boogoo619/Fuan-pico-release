package com.fuan.notes.ui.matrix

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 空中雨幕、近景原文主雨柱「水滴四散弹跳飞溅」物理引擎、52 关节代码之手与冲击波：
 *
 * 1. **远近疏密分级 + 大跨度速度分级**：
 *    - 远中景环境雨 [AirField]（`> 1.28 m`）适当加密（最多 42 条流），身前触手可及区 [MatrixHeroRain] 收敛至 `5` 道稀疏低频主雨柱，中景环绕增至 `11` 道，避免手放在身前时被高频误触音效打扰；
 *    - 下落速度跨度拉开至 **`0.20～1.72 m/s`（8.6× 速度对比）**：慢雨如微尘悬落，快雨如流星掠下并拖出速度残影。
 * 2. **严格面向双眼的球面广告牌（Spherical Eye-Facing Billboard）**：
 *    - 远近所有字符雨滴、飞溅水珠与代码之手统一采用正交球面法线 `u = f × r`，彻底消除仰视雨滴时压扁成纸片的现象。
 * 3. **全手扫掠防漏接 + 水滴四面八方弹性飞溅物理**：
 *    - [PalmShield] 保持真实手掌 `5.6 cm` 半径（倾斜手掌不再缩圈），同时纳入五指中节至指尖 15 关节球与帧间位移扫掠防隧穿检测，仅在真实伸手探入落雨流时触发拦截与空间水滴声；
 *    - 雨滴撞上手掌或手指瞬间，模拟真实水滴撞击硬面的**360° 随机方位弹跳飞溅**（支持二次轻弹，弹起高度、散射半径及迸出的微缩飞沫子水滴数与该雨滴的下落速度直接联动）。
 * 4. **跨系统爆炸气浪联动**：
 *    - 空中「记忆残响」被触碰引爆时调用 [MatrixHeroRain.applyShockBlast] 并驱动 `FxFrame` 气浪波前，瞬间将周围下落中的字符雨向四周猛烈震飞排开。
 */
data class AirStream(
    val x: Float,
    val z: Float,
    val topY: Float,
    val bottomY: Float,
    val rows: Int,
    val seed: Int,
    val speed: Float,
    val trail: Float,
    val period: Float,
    val phase: Float,
    val fade: Float,
    val tickRate: Float,
)

class AirField(val streams: List<AirStream>)

object AirLayout {
    private const val GRID = 0.1f

    fun build(rooms: List<RoomTriangles>, viewer: P3): AirField? {
        if (rooms.isEmpty()) return null
        var floorY = Float.MAX_VALUE; var ceilY = -Float.MAX_VALUE
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE; var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        for (r in rooms) for (i in 0 until r.positions.size / 3) {
            val x = r.positions[i * 3]; val y = r.positions[i * 3 + 1]; val z = r.positions[i * 3 + 2]
            floorY = min(floorY, y); ceilY = max(ceilY, y)
            minX = min(minX, x); maxX = max(maxX, x); minZ = min(minZ, z); maxZ = max(maxZ, z)
        }
        val range = MatrixTuning.AIR_RANGE
        minX = max(minX, viewer.x - range); maxX = min(maxX, viewer.x + range)
        minZ = max(minZ, viewer.z - range); maxZ = min(maxZ, viewer.z + range)
        if (maxX - minX < 0.5f || maxZ - minZ < 0.5f || ceilY - floorY < 1.2f) return null
        val nx = ((maxX - minX) / GRID).toInt() + 1
        val nz = ((maxZ - minZ) / GRID).toInt() + 1
        val top = FloatArray(nx * nz) { floorY }
        val blocked = BooleanArray(nx * nz)
        for (r in rooms) for (f in 0 until r.triangleCount) {
            val a = r.p(r.indices[f * 3]); val b = r.p(r.indices[f * 3 + 1]); val c = r.p(r.indices[f * 3 + 2])
            val n = (b - a).cross(c - a).normalized()
            val x0 = min(a.x, min(b.x, c.x)); val x1 = max(a.x, max(b.x, c.x))
            val z0 = min(a.z, min(b.z, c.z)); val z1 = max(a.z, max(b.z, c.z))
            val i0 = ((x0 - minX) / GRID).toInt().coerceAtLeast(0); val i1 = ((x1 - minX) / GRID).toInt().coerceAtMost(nx - 1)
            val k0 = ((z0 - minZ) / GRID).toInt().coerceAtLeast(0); val k1 = ((z1 - minZ) / GRID).toInt().coerceAtMost(nz - 1)
            if (i0 > i1 || k0 > k1) continue
            val horizontal = abs(n.y) > MatrixTuning.HORIZONTAL_THRESHOLD
            val y = (a.y + b.y + c.y) / 3f
            for (i in i0..i1) for (k in k0..k1) {
                val cell = k * nx + i
                if (!horizontal) {
                    if (y > floorY + 0.05f && y < ceilY - 0.3f) blocked[cell] = true
                } else if (y < ceilY - 0.5f && y > top[cell]) {
                    top[cell] = y
                }
            }
        }
        val area = (maxX - minX) * (maxZ - minZ)
        // 远中景空中雨适度加浓，拉开与身前稀疏可触碰雨柱的层次感
        val wanted = min(42, (area * MatrixTuning.AIR_DENSITY * 0.72f).toInt())
        data class Spot(val x: Float, val z: Float, val bottom: Float, val dist: Float, val seed: Int)
        val spots = ArrayList<Spot>()
        val step = 0.35f
        var gx = floor(minX / step).toInt()
        while (gx * step < maxX) {
            var gz = floor(minZ / step).toInt()
            while (gz * step < maxZ) {
                val seed = MatrixHash.hash(91, gx, gz, 3)
                val x = (gx + MatrixHash.unit(seed, 1)) * step
                val z = (gz + MatrixHash.unit(seed, 2)) * step
                gz++
                if (x <= minX + 0.15f || x >= maxX - 0.15f || z <= minZ + 0.15f || z >= maxZ - 0.15f) continue
                val i = ((x - minX) / GRID).toInt(); val k = ((z - minZ) / GRID).toInt()
                if (i !in 0 until nx || k !in 0 until nz) continue
                var near = false
                for (di in -1..1) for (dk in -1..1) {
                    val ii = i + di; val kk = k + dk
                    if (ii in 0 until nx && kk in 0 until nz && blocked[kk * nx + ii]) near = true
                }
                if (near) continue
                val dx = x - viewer.x; val dz = z - viewer.z
                val dist = sqrt(dx * dx + dz * dz)
                // 1.28 m 以内交由带物理碰撞的 MatrixHeroRain 负责，保证手臂自然范围外才是无碰撞背景雨
                val minAirDist = max(MatrixTuning.AIR_CLEARANCE, 1.28f)
                if (dist < minAirDist || dist > range) continue
                spots += Spot(x, z, top[k * nx + i], dist, seed)
            }
            gx++
        }
        if (spots.isEmpty()) return null
        spots.sortBy { it.dist + MatrixHash.unit(it.seed, 5) * 1.2f }
        val chosen = spots.take(wanted)
        val cell = MatrixTuning.AIR_CELL
        val topY = ceilY - 0.15f
        val streams = ArrayList<AirStream>(chosen.size)
        for (s in chosen) {
            val rows = ((topY - s.bottom) / cell).toInt()
            if (rows <= 3) continue
            val h1 = MatrixHash.rnd(s.seed * 3 + 11)
            val h2 = MatrixHash.rnd(s.seed * 3 + 12)
            val h3 = MatrixHash.rnd(s.seed * 3 + 13)
            // 拉大速度对比：0.24× 慢速微雨 ~ 2.40× 疾速流星雨（10 倍跨度）
            val speedMult = 0.24f + 2.16f * h1.pow(1.85f)
            val trail = MatrixTuning.AIR_TRAIL * (0.50f + 0.45f * h2 + 0.35f * (speedMult / 2.4f))
            val fade = ((1.20f - s.dist / range).coerceIn(0.28f, 0.90f)) * MatrixTuning.AIR_BRIGHTNESS
            streams += AirStream(
                x = s.x, z = s.z, topY = topY, bottomY = s.bottom, rows = rows, seed = s.seed,
                speed = MatrixTuning.AIR_SPEED * speedMult,
                trail = trail,
                period = (rows + trail) * (1.42f + 1.05f * h3),
                phase = h3 * 7f,
                fade = fade,
                tickRate = 0.8f + 2.8f * h2,
            )
        }
        return if (streams.isEmpty()) null else AirField(streams)
    }
}

/**
 * 一只手对空中落雨的全手拦截模型（纯几何，可供单测直接构造验证）：
 * - [center]：真实掌心中心（手腕至中指根部加权中心）；
 * - [upNormal]：始终翻转到朝上的手掌法线（`upNormal.y >= 0`），无论掌心托雨还是手背挡雨都能弹飞水滴；
 * - [radius]：保持真实手掌有效半径（默认 [DEFAULT_PALM_RADIUS] = `5.6 cm`，倾斜手掌时**不再缩小**，消除边缘隐形空气墙）；
 * - [fingerCapsules]：五指中节、远节与指尖 15 个碰撞球心（半径 [fingerRadius] = [DEFAULT_FINGER_RADIUS] = `1.8 cm`），配合帧间线段扫掠，伸指也能精准弹飞雨滴；
 * - [velocity]：手掌当前三维运动速度，挥手拍击雨滴时把挥手速度直接传递给弹飞的水珠。
 */
internal class PalmShield(
    val center: P3,
    rawNormal: P3,
    baseRadius: Float = DEFAULT_PALM_RADIUS,
    val velocity: P3 = P3.ZERO,
    val fingerCapsules: Array<P3> = emptyArray(),
    val fingerRadius: Float = DEFAULT_FINGER_RADIUS,
    val handSlot: Int = 0,
) {
    val upNormal: P3 = (if (rawNormal.y >= 0f) rawNormal else -rawNormal).let {
        if (it.lengthSquared() < 1e-6f) P3.UP else it.normalized()
    }
    val radius: Float = baseRadius

    companion object {
        const val DEFAULT_PALM_RADIUS = 0.056f
        const val DEFAULT_FINGER_RADIUS = 0.018f
        private val FINGER_JOINTS = intArrayOf(3, 4, 5, 8, 9, 10, 13, 14, 15, 18, 19, 20, 23, 24, 25)

        fun fromVisual(hand: CodeHandVisual, velocity: P3 = P3.ZERO): PalmShield {
            val wrist = hand.joints.getOrNull(1) ?: hand.palmCenter
            val midBase = hand.joints.getOrNull(12) ?: hand.palmCenter
            val idxBase = hand.joints.getOrNull(7) ?: hand.palmCenter
            val litBase = hand.joints.getOrNull(22) ?: hand.palmCenter
            val canopyCenter = wrist * 0.45f + midBase * 0.55f
            val cross = (idxBase - wrist).cross(litBase - wrist)
            val n = if (cross.lengthSquared() > 1e-8f) cross.normalized() else P3.UP
            val fingers = Array(FINGER_JOINTS.size) { k ->
                hand.joints.getOrNull(FINGER_JOINTS[k]) ?: canopyCenter
            }
            return PalmShield(
                center = canopyCenter,
                rawNormal = n,
                baseRadius = DEFAULT_PALM_RADIUS,
                velocity = velocity,
                fingerCapsules = fingers,
                fingerRadius = DEFAULT_FINGER_RADIUS,
                handSlot = if (hand.isRight) 1 else 0,
            )
        }
    }
}

/**
 * 近景笔记原文主雨柱与「水滴撞掌四散弹跳飞溅 + 残响爆炸气浪震退」有状态粒子引擎（SoA 零对象分配）。
 */
internal class MatrixHeroRain {
    internal data class HandImpact(
        val handSlot: Int,
        val count: Int,
        val maxSpeedNorm: Float,
        val lastPoint: P3,
    )

    internal class ImpactSummary(
        val count: Int,
        val maxSpeedNorm: Float,
        val lastPoint: P3,
        val handImpacts: List<HandImpact> = emptyList(),
    )

    private class Emitter(
        var baseX: Float = 0f,
        var baseZ: Float = 0f,
        var x: Float = 0f,
        var z: Float = 0f,
        var topY: Float = 2.4f,
        var bottomY: Float = 0f,
        var fallSpeed: Float = 0.55f,
        var emitAccum: Float = 0f,
        var seqIndex: Int = 0,
        var charCursor: Int = 0,
        var ribbonRemaining: Int = 12,
        var gapRemaining: Float = 0f,
        var highlightRibbon: Boolean = false,
        var nearReach: Boolean = true,
        var seed: Int = 1,
    )

    private val emitters = Array(EMITTER_COUNT) { Emitter(seed = it * 197 + 13) }
    private var emittersConfigured = false
    private var anchorEye = P3.ZERO
    private var cachedFloorY = 0f
    private var cachedRooms: List<RoomTriangles> = emptyList()
    private var sequences: List<IntArray> = listOf(IntArray(12) { it })

    // 雨滴粒子状态：0 = 空闲，1 = 自由竖直落雨，2 = 撞击手掌/爆炸后向四面八方弹跳飞溅
    private val state = ByteArray(MAX_DROPLETS)
    private val bounces = ByteArray(MAX_DROPLETS)
    private val px = FloatArray(MAX_DROPLETS)
    private val py = FloatArray(MAX_DROPLETS)
    private val pz = FloatArray(MAX_DROPLETS)
    private val vx = FloatArray(MAX_DROPLETS)
    private val vy = FloatArray(MAX_DROPLETS)
    private val vz = FloatArray(MAX_DROPLETS)
    private val bottomLimit = FloatArray(MAX_DROPLETS)
    private val glyph = IntArray(MAX_DROPLETS)
    private val baseLum = FloatArray(MAX_DROPLETS)
    private val cyanGlow = FloatArray(MAX_DROPLETS)
    private val scaleMul = FloatArray(MAX_DROPLETS)
    private val splashJitter = FloatArray(MAX_DROPLETS)
    private val splashAge = FloatArray(MAX_DROPLETS)
    private val splashLife = FloatArray(MAX_DROPLETS)
    private val isLead = BooleanArray(MAX_DROPLETS)
    private val seedArr = IntArray(MAX_DROPLETS)
    private var cursor = 0
    private var splashCounter = 1
    private val slotImpactCounts = IntArray(MatrixHandAudioSpec.HAND_COUNT)
    private val slotMaxSpeedNorm = FloatArray(MatrixHandAudioSpec.HAND_COUNT)
    private val slotLastPoint = arrayOf(P3.ZERO, P3.ZERO)

    fun setNoteDigest(digest: MatrixNoteDigest) {
        if (digest.streamSequences.isNotEmpty()) {
            sequences = digest.streamSequences
        }
    }

    /** 按用户当前位置与朝向：身前触手区（0.40～0.80 m）稀疏布置 5 道低频雨柱，中景环绕（0.98～1.50 m）布置 11 道活跃雨柱。 */
    fun configureAroundUser(eye: P3, headForward: P3, floorY: Float, rooms: List<RoomTriangles>) {
        anchorEye = eye
        cachedFloorY = floorY
        cachedRooms = rooms
        val baseYaw = if (headForward.x * headForward.x + headForward.z * headForward.z < 1e-5f) 0f
        else atan2(-headForward.x, -headForward.z)
        val roomCeil = rooms.maxOfOrNull { it.maxY() }?.takeIf { it > eye.y + 0.3f } ?: (eye.y + 1.15f)
        val topY = min(roomCeil - 0.08f, eye.y + 1.05f)

        for (i in 0 until EMITTER_COUNT) {
            val em = emitters[i]
            val s = MatrixHash.hash(i, 73, 19, 41)
            val nearReach = i < NEAR_EMITTER_COUNT
            em.nearReach = nearReach
            val angleOffset = if (nearReach) {
                val halfSpan = max(1f, (NEAR_EMITTER_COUNT - 1) * 0.5f)
                ((i - halfSpan) / halfSpan) * 1.18f + (MatrixHash.unit(s, 1) - 0.5f) * 0.14f
            } else {
                ((i - NEAR_EMITTER_COUNT).toFloat() / (EMITTER_COUNT - NEAR_EMITTER_COUNT)) * 6.2831853f + 0.35f
            }
            val wantedDist = if (nearReach) {
                0.40f + (i % 3) * 0.16f + MatrixHash.unit(s, 2) * 0.08f
            } else {
                0.98f + MatrixHash.unit(s, 2) * 0.52f
            }
            val yaw = baseYaw + angleOffset
            val clear = if (rooms.isEmpty()) wantedDist + 0.3f
            else MatrixTextPlacement.clearDistanceAll(rooms, eye, yaw, wantedDist + 0.15f, 0f, scale = 0.15f)
            val dist = min(wantedDist, (clear - 0.08f).coerceAtLeast(0.36f))
            val wx = eye.x - sin(yaw) * dist
            val wz = eye.z - cos(yaw) * dist
            val surfaceFloor = findHighestFloorUnder(rooms, wx, wz, floorY, topY - 0.45f)

            em.baseX = wx; em.baseZ = wz
            em.x = wx; em.z = wz
            em.topY = topY
            em.bottomY = surfaceFloor
            em.seqIndex = i % max(1, sequences.size)
            if (!emittersConfigured) {
                em.fallSpeed = rollRibbonSpeed(s xor (i * 977))
                em.charCursor = i * 3
                if (nearReach) {
                    em.ribbonRemaining = 5 + (i % 6)
                    em.gapRemaining = 0.40f + MatrixHash.unit(s, 4) * 2.20f
                } else {
                    em.ribbonRemaining = 7 + (i % 8)
                    em.gapRemaining = MatrixHash.unit(s, 4) * 0.90f
                }
                em.highlightRibbon = i % 3 == 0
            }
        }
        if (!emittersConfigured) {
            emittersConfigured = true
            // 预热初始落雨，进场瞬间即可在空中看到快慢错落的原文雨丝
            val emptyShields = emptyList<PalmShield>()
            repeat(32) { stepSimulation(0.05f, emptyShields) }
        }
    }

    /**
     * 拉大速度差异（Point 5）：
     * - 约 32% 为慢速悬落微雨（`0.20 ~ 0.36 m/s`）
     * - 约 38% 为中速韵律雨串（`0.50 ~ 0.88 m/s`）
     * - 约 30% 为高速流星雨线（`1.12 ~ 1.72 m/s`）
     */
    private fun rollRibbonSpeed(seed: Int): Float {
        val tier = MatrixHash.rnd(seed * 17 + 5)
        val u = MatrixHash.rnd(seed * 31 + 19)
        return when {
            tier < 0.32f -> 0.20f + 0.16f * u
            tier < 0.70f -> 0.50f + 0.38f * u
            else -> 1.12f + 0.60f * u
        }
    }

    /**
     * 推进一帧粒子下落与水滴四散弹跳物理（不再往手掌上方强制瞬移补柱，由用户主动伸手接雨）。
     */
    fun stepSimulation(simDt: Float, shields: List<PalmShield>): ImpactSummary {
        if (simDt <= 1e-5f) return ImpactSummary(0, 0f, P3.ZERO)
        val dt = simDt.coerceAtMost(0.06f)

        // 1. 各主雨柱按句序吐出新字符雨滴（近身 5 柱稀疏低频、中景 11 柱相对活跃）
        if (emittersConfigured) {
            val spacing = MatrixTuning.AIR_CELL * 1.38f
            for (em in emitters) {
                if (em.gapRemaining > 0f) {
                    em.gapRemaining -= dt
                    continue
                }
                em.emitAccum += em.fallSpeed * dt
                while (em.emitAccum >= spacing) {
                    em.emitAccum -= spacing
                    val seq = sequences[em.seqIndex % sequences.size]
                    val lead = em.charCursor == 0
                    val g = seq[em.charCursor % seq.size]
                    em.charCursor++
                    spawnDroplet(
                        x = em.x, y = em.topY - em.emitAccum, z = em.z,
                        fallSpeed = em.fallSpeed,
                        bottomY = em.bottomY,
                        glyphIdx = g,
                        lead = lead,
                        highlight = em.highlightRibbon,
                        seed = em.seed * 31 + em.charCursor,
                    )
                    em.ribbonRemaining--
                    if (em.ribbonRemaining <= 0) {
                        em.seqIndex = (em.seqIndex + 1) % sequences.size
                        em.charCursor = 0
                        val nextSeed = em.seed * 59 + em.seqIndex * 131 + (++splashCounter)
                        em.fallSpeed = rollRibbonSpeed(nextSeed)
                        // 换串时在基准位置附近 ±11 cm 随机微移列位，消除空间固定死角
                        em.x = em.baseX + (MatrixHash.rnd(nextSeed + 3) - 0.5f) * 0.22f
                        em.z = em.baseZ + (MatrixHash.rnd(nextSeed + 9) - 0.5f) * 0.22f
                        em.highlightRibbon = ((em.seqIndex + em.seed) % 3 == 0)
                        if (em.nearReach) {
                            em.ribbonRemaining = 5 + (nextSeed and 5)
                            em.gapRemaining = 1.25f + MatrixHash.rnd(nextSeed + 17) * 1.60f
                        } else {
                            em.ribbonRemaining = 7 + (nextSeed and 7)
                            em.gapRemaining = 0.42f + MatrixHash.rnd(nextSeed + 17) * 0.85f
                        }
                        break
                    }
                }
            }
        }

        // 2. 更新每颗雨滴粒子的下落与撞手 360° 随机水滴弹跳飞溅
        var palmImpacts = 0
        var maxImpactSpeedNorm = 0f
        var latestImpactPos = P3.ZERO
        slotImpactCounts[0] = 0
        slotImpactCounts[1] = 0
        slotMaxSpeedNorm[0] = 0f
        slotMaxSpeedNorm[1] = 0f

        for (i in 0 until MAX_DROPLETS) {
            val st = state[i]
            if (st == STATE_DEAD) continue

            val oldX = px[i]; val oldY = py[i]; val oldZ = pz[i]
            var dvx = vx[i]; var dvy = vy[i]; var dvz = vz[i]
            cyanGlow[i] = max(0f, cyanGlow[i] - 1.75f * dt)
            splashJitter[i] = max(0f, splashJitter[i] - dt)

            if (st == STATE_SPLASHING) {
                splashAge[i] += dt
                if (splashAge[i] >= splashLife[i]) {
                    state[i] = STATE_DEAD
                    continue
                }
                // 弹飞中的水珠受柔和重力与阻尼牵引，边划出弧线边逐渐缩小消散
                dvy -= 2.35f * dt
                val airDrag = exp(-1.05f * dt)
                dvx *= airDrag
                dvz *= airDrag
            }

            var x = oldX + dvx * dt
            var y = oldY + dvy * dt
            var z = oldZ + dvz * dt

            // 检测是否撞上手掌或手指（支持最多 2 次弹跳：首次高弹飞溅，落回掌面还可再做一次小跳）
            val canBounce = bounces[i] < 2 && (st == STATE_FALLING || dvy < -0.05f)
            if (canBounce && shields.isNotEmpty()) {
                for (sh in shields) {
                    val prevCx = sh.center.x - sh.velocity.x * dt
                    val prevCy = sh.center.y - sh.velocity.y * dt
                    val prevCz = sh.center.z - sh.velocity.z * dt
                    val n = sh.upNormal

                    val oldH = (oldX - prevCx) * n.x + (oldY - prevCy) * n.y + (oldZ - prevCz) * n.z
                    val newH = (x - sh.center.x) * n.x + (y - sh.center.y) * n.y + (z - sh.center.z) * n.z
                    val rx = x - sh.center.x; val ry = y - sh.center.y; val rz = z - sh.center.z
                    val tx = rx - n.x * newH
                    val ty = ry - n.y * newH
                    val tz = rz - n.z * newH
                    val r2 = tx * tx + ty * ty + tz * tz

                    var hit = false
                    var hitPosX = x; var hitPosY = y; var hitPosZ = z
                    // A. 扫掠穿越手掌主伞面检测（再快的雨滴或上抬挥手都不会穿掌漏判）
                    if (((oldH >= -0.012f && newH <= 0.018f) || newH in -0.018f..0.016f) && r2 <= sh.radius * sh.radius) {
                        hit = true
                        hitPosX = sh.center.x + tx + n.x * 0.008f
                        hitPosY = sh.center.y + ty + n.y * 0.008f
                        hitPosZ = sh.center.z + tz + n.z * 0.008f
                    } else if (sh.fingerCapsules.isNotEmpty()) {
                        // B. 五指中节至指尖球体 + 帧间位移线段扫掠防隧穿拦截检测
                        val sx = x - oldX; val sy = y - oldY; val sz = z - oldZ
                        val segLen2 = sx * sx + sy * sy + sz * sz
                        val fr2 = sh.fingerRadius * sh.fingerRadius
                        for (fp in sh.fingerCapsules) {
                            val t = if (segLen2 > 1e-8f) {
                                (((fp.x - oldX) * sx + (fp.y - oldY) * sy + (fp.z - oldZ) * sz) / segLen2).coerceIn(0f, 1f)
                            } else 1f
                            val cx = oldX + sx * t
                            val cy = oldY + sy * t
                            val cz = oldZ + sz * t
                            val fdx = cx - fp.x; val fdy = cy - fp.y; val fdz = cz - fp.z
                            if (fdx * fdx + fdy * fdy + fdz * fdz <= fr2) {
                                hit = true
                                hitPosX = fp.x + n.x * 0.009f
                                hitPosY = max(cy, fp.y) + n.y * 0.008f
                                hitPosZ = fp.z + n.z * 0.009f
                                break
                            }
                        }
                    }

                    if (hit) {
                        val relVx = dvx - sh.velocity.x
                        val relVy = dvy - sh.velocity.y
                        val relVz = dvz - sh.velocity.z
                        val normalIn = abs(relVx * n.x + relVy * n.y + relVz * n.z)
                        val totalIn = sqrt(relVx * relVx + relVy * relVy + relVz * relVz)
                        val impactSpeed = max(normalIn, totalIn * 0.78f).coerceIn(0.18f, 2.80f)
                        val speedNorm = ((impactSpeed - 0.20f) / 1.45f).coerceIn(0f, 1f)

                        // 构造掌面正交切向量基 (t1, t2)，使水滴在 360° 全方位随机炸跳开
                        val ref = if (abs(n.x) < 0.8f) P3(1f, 0f, 0f) else P3(0f, 0f, 1f)
                        val t1 = n.cross(ref).normalized()
                        val t2 = n.cross(t1).normalized()

                        val salt = (++splashCounter) * 7919 + i * 131 + seedArr[i]
                        val theta = MatrixHash.rnd(salt) * 6.2831853f
                        val hBounce = MatrixHash.rnd(salt xor 0x5A39)
                        val hSpread = MatrixHash.rnd(salt xor 0x1F73)

                        val isFirstHop = bounces[i] == 0.toByte()
                        val hopScale = if (isFirstHop) 1.0f else 0.50f
                        // 弹跳力度整体收敛至 80%：更克制优雅的水珠轻弹质感，同时保持与下落速度的清晰联动
                        val vnOut = (0.096f + impactSpeed * (0.280f + 0.304f * hBounce)) * hopScale
                        val vtMag = (0.104f + impactSpeed * (0.272f + 0.448f * hSpread)) * (if (isFirstHop) 1.0f else 0.65f)

                        val cosT = cos(theta); val sinT = sin(theta)
                        // 360° 随机飞溅方向 + 手掌倾斜坡度微偏置
                        val dirX = t1.x * cosT + t2.x * sinT + n.x * 0.28f
                        val dirY = t1.y * cosT + t2.y * sinT
                        val dirZ = t1.z * cosT + t2.z * sinT + n.z * 0.28f

                        x = hitPosX; y = hitPosY; z = hitPosZ
                        dvx = n.x * vnOut + dirX * vtMag + sh.velocity.x * 0.35f
                        dvy = n.y * vnOut + dirY * vtMag + max(0f, sh.velocity.y * 0.38f)
                        dvz = n.z * vnOut + dirZ * vtMag + sh.velocity.z * 0.35f

                        state[i] = STATE_SPLASHING
                        bounces[i] = (bounces[i] + 1).toByte()
                        cyanGlow[i] = max(cyanGlow[i], 0.62f + 0.35f * speedNorm)
                        splashJitter[i] = 0.18f
                        if (isFirstHop) {
                            splashAge[i] = 0f
                            splashLife[i] = 0.50f + 0.36f * speedNorm
                        } else {
                            splashLife[i] = max(splashLife[i], splashAge[i] + 0.26f)
                        }

                        if (isFirstHop) {
                            palmImpacts++
                            if (speedNorm > maxImpactSpeedNorm) maxImpactSpeedNorm = speedNorm
                            latestImpactPos = P3(x, y, z)
                            val slot = sh.handSlot.coerceIn(0, MatrixHandAudioSpec.HAND_COUNT - 1)
                            slotImpactCounts[slot]++
                            if (speedNorm > slotMaxSpeedNorm[slot]) slotMaxSpeedNorm[slot] = speedNorm
                            slotLastPoint[slot] = latestImpactPos

                            // 中高速雨滴撞击掌面时额外迸溅出 1~2 颗朝相反随机角度轻弹并渐缩消失的微缩水珠飞沫
                            if (impactSpeed >= 0.68f) {
                                val extraCount = if (impactSpeed >= 1.18f) 2 else 1
                                for (sp in 1..extraCount) {
                                    val spTheta = theta + sp * 2.15f + (MatrixHash.rnd(salt + sp * 97) - 0.5f) * 0.7f
                                    val spCos = cos(spTheta); val spSin = sin(spTheta)
                                    val spVt = vtMag * (0.76f + 0.38f * MatrixHash.rnd(salt + sp * 193))
                                    val spVn = vnOut * (0.65f + 0.38f * MatrixHash.rnd(salt + sp * 311))
                                    spawnSplashBead(
                                        x = x, y = y, z = z,
                                        vx = n.x * spVn + (t1.x * spCos + t2.x * spSin) * spVt + sh.velocity.x * 0.28f,
                                        vy = n.y * spVn + (t1.y * spCos + t2.y * spSin) * spVt,
                                        vz = n.z * spVn + (t1.z * spCos + t2.z * spSin) * spVt + sh.velocity.z * 0.28f,
                                        bottomY = bottomLimit[i],
                                        glyphIdx = (glyph[i] + sp * 7) % MatrixRoomAtlas.GLYPHS,
                                        scale = 0.58f + 0.15f * speedNorm,
                                        seed = salt + sp * 613,
                                    )
                                }
                            }
                        }
                        break
                    }
                }
            }

            if (y <= bottomLimit[i]) {
                state[i] = STATE_DEAD
                continue
            }
            px[i] = x; py[i] = y; pz[i] = z
            vx[i] = dvx; vy[i] = dvy; vz[i] = dvz
        }
        val handImpacts = if (palmImpacts > 0) {
            val list = ArrayList<HandImpact>(MatrixHandAudioSpec.HAND_COUNT)
            for (slot in 0 until MatrixHandAudioSpec.HAND_COUNT) {
                val c = slotImpactCounts[slot]
                if (c > 0) {
                    list += HandImpact(slot, c, slotMaxSpeedNorm[slot], slotLastPoint[slot])
                }
            }
            list
        } else {
            emptyList()
        }
        return ImpactSummary(palmImpacts, maxImpactSpeedNorm, latestImpactPos, handImpacts)
    }

    /**
     * 当空中「记忆残响」被指尖念力触碰化风消散时，柔和的念力斥力气场将周围 [radius] 米内下落的雨滴无声拨开并渐缩消融（也可由单测传入自定义 [peakImpulse]）。
     */
    fun applyShockBlast(origin: P3, radius: Float = 1.15f, peakImpulse: Float = 0.78f, handVel: P3 = P3.ZERO): Int {
        val r2 = radius * radius
        var affected = 0
        for (i in 0 until MAX_DROPLETS) {
            if (state[i] == STATE_DEAD) continue
            val dx = px[i] - origin.x
            val dy = py[i] - origin.y
            val dz = pz[i] - origin.z
            val d2 = dx * dx + dy * dy + dz * dz
            if (d2 >= r2) continue
            val dist = sqrt(d2).coerceAtLeast(0.04f)
            val invD = 1f / dist
            val falloff = (1f - dist / radius).pow(1.40f)
            val impulse = peakImpulse * falloff
            vx[i] += dx * invD * impulse + handVel.x * 0.32f * falloff
            vy[i] = max(vy[i] * 0.45f, -0.15f) + dy * invD * impulse * 0.55f + 0.22f * falloff
            vz[i] += dz * invD * impulse + handVel.z * 0.32f * falloff
            state[i] = STATE_SPLASHING
            bounces[i] = 1
            splashAge[i] = 0f
            splashLife[i] = 0.65f + 0.35f * (1f - falloff)
            cyanGlow[i] = max(cyanGlow[i], (0.35f + 0.45f * falloff).coerceAtMost(0.85f))
            splashJitter[i] = max(splashJitter[i], 0.20f * falloff)
            affected++
        }
        return affected
    }

    /** 发射近景物理雨滴与飞溅水珠方片（全部采用严格面向双眼的球面广告牌）。 */
    fun emit(
        frame: MatrixFxAnimator.FxFrame,
        positions: ByteBuffer,
        attrs: ByteBuffer,
        uv: FloatArray,
        startEmitted: Int,
        maxQuads: Int,
    ): Int {
        var emitted = startEmitted
        val baseHalf = MatrixTuning.AIR_CELL * MatrixTuning.GLYPH_FILL * 0.52f
        val eye = frame.eye
        val sonarOn = frame.sonarRadius < 50f
        val shockOn = frame.shockRadius >= 0f

        for (i in 0 until MAX_DROPLETS) {
            val st = state[i]
            if (st == STATE_DEAD) continue
            if (emitted + 2 >= maxQuads) break

            val x = px[i]
            var y = py[i]
            val z = pz[i]
            var lum = baseLum[i]
            var cyan = max(cyanGlow[i], if (frame.frozen > 0.05f && (isLead[i] || st == STATE_SPLASHING)) frame.frozen * 0.85f else 0f)

            if (sonarOn) {
                val dx = x - frame.sonarOrigin.x; val dy = y - frame.sonarOrigin.y; val dz = z - frame.sonarOrigin.z
                val d = sqrt(dx * dx + dy * dy + dz * dz)
                if (d > frame.sonarRadius + 0.15f) continue
                val band = 1f - abs(d - frame.sonarRadius) / MatrixTuning.SONAR_BAND
                if (band > 0f) { lum = max(lum, band * 0.95f); cyan = max(cyan, band) }
            }
            if (shockOn) {
                val dx = x - frame.shockOrigin.x; val dy = y - frame.shockOrigin.y; val dz = z - frame.shockOrigin.z
                val d = sqrt(dx * dx + dy * dy + dz * dz)
                val ring = 1f - abs(d - frame.shockRadius) / 0.32f
                if (ring > 0f) { lum = max(lum, ring); cyan = max(cyan, ring) }
            }

            var shrink = 1f
            if (st == STATE_SPLASHING) {
                val u = (splashAge[i] / max(0.10f, splashLife[i])).coerceIn(0f, 1f)
                // 落在手上弹飞出去的过程中平滑缩小至 0，如微缩数字水珠在空中蒸发消散
                shrink = (1f - u).pow(0.82f)
                lum = max(lum, 0.90f) * (1f - u.pow(2.1f))
            }
            lum *= frame.level
            // 话筒显示时在周围留出 11 cm 柔和静默净空，避免落雨干扰复古话筒剪影
            val ph = frame.phone
            if (ph != null && ph.presence > 0.12f) {
                val pdx = x - ph.center.x; val pdy = y - ph.center.y; val pdz = z - ph.center.z
                val pd2 = pdx * pdx + pdy * pdy + pdz * pdz
                if (pd2 < 0.12f * 0.12f) {
                    val clear = ((sqrt(pd2) - 0.055f) / 0.065f).coerceIn(0f, 1f)
                    lum *= 1f - ph.presence * (1f - clear)
                }
            }
            if (lum <= 0.020f || shrink <= 0.03f) continue

            if (frame.frozen > 0.1f) {
                y += sin(frame.realTime * 34f + i * 0.7f) * 0.0014f * frame.frozen
            }

            // 撞手刚弹飞的 0.22s 内字符高频随机跳变，凸显数字水珠炸开的灵动感
            val activeGlyph = if (splashJitter[i] > 0f) {
                val tick = floor(frame.realTime * 28f + i * 5f).toInt()
                ((MatrixHash.pcg(seedArr[i] + tick * 7919).toLong() and 0xFFFF_FFFFL) % MatrixRoomAtlas.GLYPHS).toInt()
            } else {
                glyph[i]
            }

            val headStyle = isLead[i] || st == STATE_SPLASHING || cyan > 0.42f
            val cellIdx = if (headStyle) MatrixRoomAtlas.HEAD_OFFSET + activeGlyph else activeGlyph
            val color = GlyphColor.LEVELS[GlyphColor.level(lum, headStyle, cyan)]
            if (color == 0) continue

            val sHalf = baseHalf * scaleMul[i] * shrink
            if (writeEyeBillboardQuad(positions, attrs, x, y, z, sHalf, sHalf, eye.x, eye.y, eye.z, uv, cellIdx * 8, color)) {
                emitted++
            }

            // 高速下落雨线或飞溅水珠在速度反方向补一颗拉伸微暗尾迹，强化速度反差与弹跳轨迹感
            val speed = sqrt(vx[i] * vx[i] + vy[i] * vy[i] + vz[i] * vz[i])
            if ((st == STATE_SPLASHING && speed > 0.22f || speed > 1.02f) && emitted < maxQuads) {
                val dtTrail = if (st == STATE_SPLASHING) 0.026f else 0.018f
                val tx = x - vx[i] * dtTrail
                val ty = y - vy[i] * dtTrail
                val tz = z - vz[i] * dtTrail
                val trailColor = GlyphColor.LEVELS[GlyphColor.level(lum * 0.50f, false, cyan * 0.55f)]
                if (trailColor != 0) {
                    val tHalf = sHalf * 0.76f
                    if (writeEyeBillboardQuad(positions, attrs, tx, ty, tz, tHalf, tHalf, eye.x, eye.y, eye.z, uv, activeGlyph * 8, trailColor)) {
                        emitted++
                    }
                }
            }
        }
        return emitted
    }

    /** 单元测试查询快照。 */
    internal data class DropletSnapshot(
        val position: P3,
        val velocity: P3,
        val state: Int,
        val bounces: Int,
        val visualScale: Float,
    )

    internal fun activeSnapshots(): List<DropletSnapshot> {
        val out = ArrayList<DropletSnapshot>()
        for (i in 0 until MAX_DROPLETS) {
            val st = state[i]
            if (st != STATE_DEAD) {
                val shrink = if (st == STATE_SPLASHING) {
                    val u = (splashAge[i] / max(0.10f, splashLife[i])).coerceIn(0f, 1f)
                    (1f - u).pow(0.82f)
                } else 1f
                out += DropletSnapshot(
                    position = P3(px[i], py[i], pz[i]),
                    velocity = P3(vx[i], vy[i], vz[i]),
                    state = st.toInt(),
                    bounces = bounces[i].toInt(),
                    visualScale = scaleMul[i] * shrink,
                )
            }
        }
        return out
    }

    internal fun injectDropletForTest(pos: P3, fallSpeed: Float = 0.55f, bottomY: Float = 0f, glyphIdx: Int = 0, seed: Int = 42) {
        spawnDroplet(pos.x, pos.y, pos.z, fallSpeed, bottomY, glyphIdx, lead = true, highlight = true, seed = seed)
    }

    private fun spawnDroplet(
        x: Float, y: Float, z: Float,
        fallSpeed: Float,
        bottomY: Float,
        glyphIdx: Int,
        lead: Boolean,
        highlight: Boolean,
        seed: Int,
    ) {
        val idx = (cursor++) % MAX_DROPLETS
        state[idx] = STATE_FALLING
        bounces[idx] = 0
        px[idx] = x; py[idx] = y; pz[idx] = z
        vx[idx] = 0f; vy[idx] = -fallSpeed; vz[idx] = 0f
        bottomLimit[idx] = bottomY
        glyph[idx] = glyphIdx.coerceIn(0, MatrixRoomAtlas.GLYPHS - 1)
        isLead[idx] = lead
        scaleMul[idx] = 1f
        splashJitter[idx] = 0f
        splashAge[idx] = 0f
        splashLife[idx] = 1f
        baseLum[idx] = when {
            lead -> 0.96f
            highlight -> 0.78f
            else -> 0.46f + 0.28f * MatrixHash.rnd(seed)
        }
        cyanGlow[idx] = if (lead && highlight) 0.42f else 0f
        seedArr[idx] = seed
    }

    private fun spawnSplashBead(
        x: Float, y: Float, z: Float,
        vx: Float, vy: Float, vz: Float,
        bottomY: Float,
        glyphIdx: Int,
        scale: Float,
        seed: Int,
    ) {
        val idx = (cursor++) % MAX_DROPLETS
        state[idx] = STATE_SPLASHING
        bounces[idx] = 2 // 飞沫子水滴不再继续分裂
        px[idx] = x; py[idx] = y; pz[idx] = z
        this.vx[idx] = vx; this.vy[idx] = vy; this.vz[idx] = vz
        bottomLimit[idx] = bottomY
        glyph[idx] = glyphIdx.coerceIn(0, MatrixRoomAtlas.GLYPHS - 1)
        isLead[idx] = true
        scaleMul[idx] = scale
        splashJitter[idx] = 0.22f
        splashAge[idx] = 0f
        splashLife[idx] = 0.36f + 0.22f * scale
        baseLum[idx] = 0.95f
        cyanGlow[idx] = 0.92f
        seedArr[idx] = seed
    }

    private fun findHighestFloorUnder(rooms: List<RoomTriangles>, x: Float, z: Float, defaultFloor: Float, maxSurfaceY: Float): Float {
        var best = defaultFloor
        for (r in rooms) {
            for (f in 0 until r.triangleCount) {
                val a = r.p(r.indices[f * 3]); val b = r.p(r.indices[f * 3 + 1]); val c = r.p(r.indices[f * 3 + 2])
                if (x < min(a.x, min(b.x, c.x)) - 0.03f || x > max(a.x, max(b.x, c.x)) + 0.03f) continue
                if (z < min(a.z, min(b.z, c.z)) - 0.03f || z > max(a.z, max(b.z, c.z)) + 0.03f) continue
                val n = (b - a).cross(c - a).normalized()
                if (abs(n.y) <= MatrixTuning.HORIZONTAL_THRESHOLD) continue
                val y = (a.y + b.y + c.y) / 3f
                if (y in best..maxSurfaceY) best = y
            }
        }
        return best
    }

    val userAnchor: P3 get() = anchorEye

    companion object {
        // 身前稀疏 5 道低频可触碰雨柱 + 中景 11 道环绕雨柱（共 16 道）
        const val EMITTER_COUNT = 16
        const val NEAR_EMITTER_COUNT = 5
        const val MAX_DROPLETS = 720
        const val STATE_DEAD: Byte = 0
        const val STATE_FALLING: Byte = 1
        const val STATE_SPLASHING: Byte = 2
    }
}

/** 72/90 FPS 满帧空间特效合批渲染器：52 关节代码之手 + 冲击波 + 近景水滴弹跳主雨 + 远中景球面广告牌环境雨。 */
internal object MatrixFxAnimator {
    /** 本帧老式话筒（表皮 + 电话线 + 细线）方片所在区间 `[start, end)`；之前是代码之手，之后是雨与特效。供退场旋涡分段处理。 */
    var phoneRangeStart = 0
        private set
    var phoneRangeEnd = 0
        private set
    private val decay76 = FloatArray(1024) { (0.76.pow(it / 32.0) * 0.80).toFloat() }

    class FxFrame(
        val flowTime: Float,
        val realTime: Float,
        val level: Float,
        val eye: P3,
        val sonarOrigin: P3,
        val sonarRadius: Float,
        val frozen: Float,
        val charge: Float = 0f,
        val chargeOrigin: P3? = null,
        val shockOrigin: P3 = P3.ZERO,
        val shockRadius: Float = -1f,
        val shockAge: Float = 0f,
        val echoBlastOrigin: P3 = P3.ZERO,
        val echoBlastRadius: Float = -1f,
        val echoBlastAge: Float = 1f,
        val hands: List<CodeHandVisual> = emptyList(),
        val phone: PhoneFxVisual? = null,
    )

    fun render(
        air: AirField?,
        heroRain: MatrixHeroRain?,
        frame: FxFrame,
        positions: ByteBuffer,
        attrs: ByteBuffer,
        maxQuads: Int = MatrixTuning.FX_POOL_CAP,
    ): Int {
        positions.position(0); positions.limit(positions.capacity())
        attrs.position(0); attrs.limit(attrs.capacity())
        if (frame.level <= 0.004f) return 0

        val uv = MatrixRoomAtlas.uv
        var emitted = 0

        // 1. 52 关节微缩绿色矩阵代码之手
        for (hand in frame.hands) {
            emitted = emitCodeHand(hand, frame, positions, attrs, uv, emitted, maxQuads)
        }

        // 1b. 左手老式硬连线话筒：贴合曲面的代码雨表皮 + 电话线信号 + 垂地代码细线
        val phoneFx = frame.phone
        phoneRangeStart = emitted
        if (phoneFx != null && emitted + 24 < maxQuads) {
            emitted = MatrixPhoneFx.emit(phoneFx, frame.eye, frame.realTime, frame.level, positions, attrs, uv, emitted, maxQuads)
        }
        phoneRangeEnd = emitted

        // 2. 子弹时间蓄力掌心收束光环
        val chargeOrigin = frame.chargeOrigin
        if (frame.charge > 0.01f && chargeOrigin != null && emitted + 36 < maxQuads) {
            emitted = emitChargeRing(chargeOrigin, frame.charge, frame.realTime, frame.level, frame.eye, positions, attrs, uv, emitted, maxQuads)
        }

        // 3. 子弹时间空间冲击波光环
        if (frame.shockRadius >= 0f && frame.shockAge < 1f) {
            emitted = emitShockwave(frame.shockOrigin, frame.shockRadius, frame.shockAge, frame.level, frame.eye, positions, attrs, uv, emitted, maxQuads)
        }

        // 3b. 触碰记忆残响爆发时的局部翡翠冲击气浪光环
        if (frame.echoBlastRadius >= 0f && frame.echoBlastAge < 1f) {
            emitted = emitEchoBlastRing(frame.echoBlastOrigin, frame.echoBlastRadius, frame.echoBlastAge, frame.level, frame.eye, positions, attrs, uv, emitted, maxQuads)
        }

        // 4. 近景笔记原文主雨柱与水滴四散弹跳飞溅
        if (heroRain != null && emitted < maxQuads) {
            emitted = heroRain.emit(frame, positions, attrs, uv, emitted, maxQuads)
        }

        // 5. 远中景环境点缀雨（全部采用球面广告牌正对用户双眼，并响应残响爆炸气浪推斥）
        if (air != null) {
            val cell = MatrixTuning.AIR_CELL
            val half = cell * MatrixTuning.GLYPH_FILL * 0.5f
            val sonarOn = frame.sonarRadius < 50f
            val shockOn = frame.shockRadius >= 0f
            val blastOn = frame.echoBlastRadius >= 0f && frame.echoBlastAge < 1f
            val eye = frame.eye

            for (s in air.streams) {
                if (emitted >= maxQuads) break
                val headRow = fract(frame.flowTime * s.speed / s.period + s.phase) * s.period - s.trail
                val trailCeil = ceil(s.trail).toInt()

                for (step in 0..trailCeil) {
                    if (emitted >= maxQuads) break
                    val rFloat = floor(headRow) - step
                    var r = rFloat.toInt()
                    if (r < 0) r += (ceil(-r.toFloat() / s.period).toInt() * s.period).toInt()
                    if (r !in 0 until s.rows) continue
                    var along = headRow - r
                    along -= s.period * floor(along / s.period)
                    if (along < 0f || along >= s.trail) continue

                    val head = along < 1.05f
                    var lum = if (head) s.fade else decay76[min(1023, (along * 32f).toInt())] * s.fade
                    if (!head && MatrixHash.rnd(s.seed xor (r * -1640531535)) < 0.12f) lum *= 0.25f

                    var px = s.x
                    var py = s.topY - (r + 0.5f) * cell
                    var pz = s.z
                    var cyan = if (frame.frozen > 0.05f && head) frame.frozen * 0.85f else 0f

                    // 念力消散气场拂过时，远中景雨丝如轻纱般柔和向两侧让开
                    if (blastOn) {
                        val bdx = px - frame.echoBlastOrigin.x
                        val bdy = py - frame.echoBlastOrigin.y
                        val bdz = pz - frame.echoBlastOrigin.z
                        val bd2 = bdx * bdx + bdy * bdy + bdz * bdz
                        if (bd2 < 1.35f * 1.35f) {
                            val bd = sqrt(bd2).coerceAtLeast(0.05f)
                            if (bd <= frame.echoBlastRadius + 0.22f) {
                                val envelope = (1f - bd / 1.35f).coerceAtLeast(0f) * sin(frame.echoBlastAge * 3.1415927f)
                                val push = 0.18f * envelope
                                val invBd = 1f / bd
                                px += bdx * invBd * push
                                pz += bdz * invBd * push
                                lum = max(lum, envelope * 0.65f)
                            }
                        }
                    }

                    if (sonarOn) {
                        val dx = px - frame.sonarOrigin.x; val dy = py - frame.sonarOrigin.y; val dz = pz - frame.sonarOrigin.z
                        val d = sqrt(dx * dx + dy * dy + dz * dz)
                        if (d > frame.sonarRadius + 0.15f) continue
                        val band = 1f - abs(d - frame.sonarRadius) / MatrixTuning.SONAR_BAND
                        if (band > 0f) { lum = max(lum, band * 0.8f); cyan = max(cyan, band) }
                    }
                    if (shockOn) {
                        val dx = px - frame.shockOrigin.x; val dy = py - frame.shockOrigin.y; val dz = pz - frame.shockOrigin.z
                        val d = sqrt(dx * dx + dy * dy + dz * dz)
                        val ring = 1f - abs(d - frame.shockRadius) / 0.34f
                        if (ring > 0f) { lum = max(lum, ring * 0.9f); cyan = max(cyan, ring) }
                    }

                    lum *= frame.level
                    if (lum <= 0.025f) continue

                    if (frame.frozen > 0.1f && head) {
                        py += sin(frame.realTime * 32f + s.seed * 0.17f) * 0.0018f * frame.frozen
                    }
                    val tick = floor(frame.flowTime * s.tickRate + along * 0.5f + s.phase * 2f).toInt()
                    val baseGlyph = ((MatrixHash.pcg(s.seed * 7919 + r * 104729 + tick * 15485863).toLong() and 0xFFFF_FFFFL) % MatrixRoomAtlas.GLYPHS).toInt()
                    val cellIdx = if (head || cyan > 0.45f) MatrixRoomAtlas.HEAD_OFFSET + baseGlyph else baseGlyph
                    val color = GlyphColor.LEVELS[GlyphColor.level(lum, head, cyan)]
                    if (color == 0) continue

                    if (writeEyeBillboardQuad(positions, attrs, px, py, pz, half, half, eye.x, eye.y, eye.z, uv, cellIdx * 8, color)) {
                        emitted++
                    }
                }
            }
        }
        return emitted
    }

    private fun emitCodeHand(
        hand: CodeHandVisual,
        frame: FxFrame,
        positions: ByteBuffer,
        attrs: ByteBuffer,
        uv: FloatArray,
        startCount: Int,
        maxQuads: Int,
    ): Int {
        var emitted = startCount
        val eye = frame.eye
        val level = frame.level
        if (emitted < maxQuads) {
            emitted = emitBillboard(
                hand.palmCenter, 0.016f, MatrixRoomAtlas.CELL_AURA,
                GlyphColor.fx((0.32f + 0.35f * hand.energy) * level, hand.energy * 0.7f),
                eye, positions, attrs, uv, emitted,
            )
        }
        val joints = hand.joints
        for (idx in joints.indices) {
            if (emitted + 2 >= maxQuads) break
            val p = joints[idx]
            val isTip = idx in CodeHandVisual.TIP_INDICES
            val seed = (if (hand.isRight) 9001 else 4007) + idx * 131
            val tick = floor(frame.realTime * (8f + (idx % 5) * 1.6f) - idx * 0.35f).toInt()
            val g = ((MatrixHash.pcg(seed + tick * 7919).toLong() and 0xFFFF_FFFFL) % MatrixRoomAtlas.GLYPHS).toInt()
            val half = if (isTip) 0.0034f else if (idx <= 1) 0.0048f else 0.0039f
            val lum = (if (isTip) 0.96f else 0.74f + 0.22f * sin(frame.realTime * 6f + idx)) * level
            val cyan = max(hand.energy, if (isTip) 0.55f + 0.35f * hand.pinch else 0.12f)
            emitted = emitBillboard(
                p, half, MatrixRoomAtlas.HEAD_OFFSET + g,
                GlyphColor.fx(lum, cyan),
                eye, positions, attrs, uv, emitted,
            )
            if (isTip && emitted < maxQuads) {
                val coreHalf = 0.0026f + 0.0024f * hand.pinch
                emitted = emitBillboard(
                    p, coreHalf, MatrixRoomAtlas.CELL_HOT_CORE,
                    GlyphColor.fx((0.55f + 0.45f * hand.pinch) * level, 0.85f),
                    eye, positions, attrs, uv, emitted,
                )
            }
        }
        for (pair in CodeHandVisual.BONE_MIDPOINTS) {
            if (emitted + 2 >= maxQuads) break
            val a = joints.getOrNull(pair.first) ?: continue
            val b = joints.getOrNull(pair.second) ?: continue
            for (step in 1..2) {
                val frac = step / 3f
                val pt = a + (b - a) * frac
                val tick = floor(frame.realTime * 10f + pair.first + step).toInt()
                val g = ((MatrixHash.pcg(pair.second * 313 + step * 53 + tick * 97).toLong() and 0xFFFF_FFFFL) % MatrixRoomAtlas.GLYPHS).toInt()
                emitted = emitBillboard(
                    pt, 0.0030f, g,
                    GlyphColor.fx((0.52f + 0.3f * hand.energy) * level, hand.energy * 0.5f),
                    eye, positions, attrs, uv, emitted,
                )
            }
        }
        return emitted
    }

    private fun emitChargeRing(
        origin: P3,
        charge: Float,
        realTime: Float,
        level: Float,
        eye: P3,
        positions: ByteBuffer,
        attrs: ByteBuffer,
        uv: FloatArray,
        startCount: Int,
        maxQuads: Int,
    ): Int {
        var emitted = startCount
        val toEye = (eye - origin).normalized()
        val right = P3.UP.cross(toEye).let { if (it.lengthSquared() < 1e-5f) P3(1f, 0f, 0f) else it.normalized() }
        val up = toEye.cross(right).normalized()

        // 双层反向旋入掌心的精密微缩代码涡流（字径仅 5~8 mm，与代码之手融为一体，彻底去掉突兀的大光球）
        val outerCount = 28
        val outerR = mix(0.135f, 0.022f, charge * charge)
        for (i in 0 until outerCount) {
            if (emitted >= maxQuads) break
            val spiral = (i % 4) * 0.018f * (1f - charge)
            val a = (i.toFloat() / outerCount) * 6.2831853f + realTime * (4.2f + 4.5f * charge)
            val r = outerR + spiral
            val pt = origin + right * (cos(a) * r) + up * (sin(a) * r)
            val g = MatrixRoomAtlas.HEAD_OFFSET + ((i * 7 + floor(realTime * 16f).toInt()) % MatrixRoomAtlas.GLYPHS)
            val microHalf = 0.0028f + 0.0013f * charge
            emitted = emitBillboard(
                pt, microHalf, g,
                GlyphColor.fx((0.38f + 0.60f * charge) * level, 0.25f + 0.65f * charge),
                eye, positions, attrs, uv, emitted,
            )
        }
        val innerCount = 14
        val innerR = mix(0.068f, 0.010f, charge)
        for (i in 0 until innerCount) {
            if (emitted >= maxQuads) break
            val a = (i.toFloat() / innerCount) * 6.2831853f - realTime * 7.5f
            val pt = origin + right * (cos(a) * innerR) + up * (sin(a) * innerR)
            emitted = emitBillboard(
                pt, 0.0020f + 0.0012f * charge, MatrixRoomAtlas.CELL_HOT_CORE,
                GlyphColor.fx((0.40f + 0.55f * charge) * level, 0.75f),
                eye, positions, attrs, uv, emitted,
            )
        }
        if (emitted < maxQuads) {
            // 掌心仅保留一颗 6~11 mm 的精细星芒针尖核，绝不遮挡代码手掌
            emitted = emitBillboard(
                origin, 0.0032f + 0.0038f * charge, MatrixRoomAtlas.CELL_HOT_CORE,
                GlyphColor.fx(charge * 0.90f * level, 0.92f),
                eye, positions, attrs, uv, emitted,
            )
        }
        return emitted
    }

    private fun emitShockwave(
        origin: P3,
        radius: Float,
        age: Float,
        level: Float,
        eye: P3,
        positions: ByteBuffer,
        attrs: ByteBuffer,
        uv: FloatArray,
        startCount: Int,
        maxQuads: Int,
    ): Int {
        var emitted = startCount
        val fade = (1f - age).pow(1.45f) * level
        if (fade <= 0.015f) return emitted
        // 彻底去掉原先 7.2 cm 的大圆球！改为 120 枚仅 5~9 mm 的细密微码与针尖星尘组成的极薄空间折光涟漪线
        val ringCount = 120
        val leadHalf = 0.0026f + 0.0020f * (1f - age)
        for (i in 0 until ringCount) {
            if (emitted + 2 >= maxQuads) break
            val a = (i.toFloat() / ringCount) * 6.2831853f + age * 0.45f
            val yWave = sin(a * 4f + age * 7f) * 0.016f * radius.coerceAtMost(2.0f)
            val jitterR = radius + sin(i * 19.7f) * 0.012f
            val pt = P3(origin.x + cos(a) * jitterR, origin.y + yWave, origin.z + sin(a) * jitterR)
            val isPinpoint = i % 3 == 0
            val cell = if (isPinpoint) MatrixRoomAtlas.CELL_HOT_CORE else (MatrixRoomAtlas.HEAD_OFFSET + ((i * 13) % MatrixRoomAtlas.GLYPHS))
            val half = if (isPinpoint) leadHalf * 0.78f else leadHalf
            emitted = emitBillboard(
                pt, half, cell,
                GlyphColor.fx(fade * (if (isPinpoint) 0.95f else 0.80f), 0.78f),
                eye, positions, attrs, uv, emitted,
            )
            // 波前内侧留一层极淡的微尘余韵（仅 3.5 mm），营造空气被时间波纹切开的细腻折光质感
            if (i % 3 == 1 && radius > 0.18f && emitted < maxQuads) {
                val trailR = radius - 0.06f - (i % 5) * 0.022f
                val inner = P3(origin.x + cos(a) * trailR, origin.y - yWave * 0.4f, origin.z + sin(a) * trailR)
                val g = (i * 17) % MatrixRoomAtlas.GLYPHS
                emitted = emitBillboard(
                    inner, 0.0020f, g,
                    GlyphColor.fx(fade * 0.48f, 0.45f),
                    eye, positions, attrs, uv, emitted,
                )
            }
        }
        return emitted
    }

    private fun emitEchoBlastRing(
        origin: P3,
        radius: Float,
        age: Float,
        level: Float,
        eye: P3,
        positions: ByteBuffer,
        attrs: ByteBuffer,
        uv: FloatArray,
        startCount: Int,
        maxQuads: Int,
    ): Int {
        var emitted = startCount
        val fade = sin(age * 3.1415927f) * (1f - age * 0.6f) * level
        if (fade <= 0.015f) return emitted
        // 念力触碰点的极细微光涟漪丝（仅 3~4 mm 微尘旋涡，无爆炸光环）
        val count = 24
        val softR = min(radius * 0.42f, 0.48f)
        for (i in 0 until count) {
            if (emitted >= maxQuads) break
            val phi = ((i * 0.618034f) % 1f) * 3.1415927f
            val theta = (i.toFloat() / count) * 6.2831853f * 2f + age * 4.2f
            val sinP = sin(phi)
            val pt = P3(
                origin.x + sinP * cos(theta) * softR,
                origin.y + cos(phi) * softR * 0.65f + age * 0.08f,
                origin.z + sinP * sin(theta) * softR,
            )
            emitted = emitBillboard(
                pt, 0.0022f * (1f - 0.5f * age), MatrixRoomAtlas.CELL_HOT_CORE,
                GlyphColor.fx(fade * 0.62f, 0.35f),
                eye, positions, attrs, uv, emitted,
            )
        }
        return emitted
    }

    private fun emitBillboard(
        center: P3,
        half: Float,
        cell: Int,
        rgba: Int,
        eye: P3,
        positions: ByteBuffer,
        attrs: ByteBuffer,
        uv: FloatArray,
        emitted: Int,
    ): Int {
        if (rgba == 0) return emitted
        return if (writeEyeBillboardQuad(positions, attrs, center.x, center.y, center.z, half, half, eye.x, eye.y, eye.z, uv, cell * 8, rgba)) {
            emitted + 1
        } else {
            emitted
        }
    }
}

/** 一只代码之手的 26 关节快照（Stage 坐标）。 */
class CodeHandVisual(
    val isRight: Boolean,
    val palmCenter: P3,
    val joints: Array<P3>,
    val fingertips: Array<P3>,
    val pinch: Float,
    val energy: Float,
) {
    companion object {
        val TIP_INDICES = intArrayOf(5, 10, 15, 20, 25)
        val BONE_MIDPOINTS = arrayOf(
            2 to 3, 3 to 4, 4 to 5,
            6 to 7, 7 to 8, 8 to 9, 9 to 10,
            11 to 12, 12 to 13, 13 to 14, 14 to 15,
            16 to 17, 17 to 18, 18 to 19, 19 to 20,
            21 to 22, 22 to 23, 23 to 24, 24 to 25,
        )
    }
}
