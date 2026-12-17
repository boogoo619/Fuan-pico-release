package com.fuan.notes.ui.matrix

import com.pico.spatial.sense.base.SemanticLabelType
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// 矩阵模式的房间渲染内核：
// 1. 后台将所有房间三角网格编译为一个全局按列索引的稀疏表面场 RoomField（零 Long 装箱、带家具/墙角折边检测）；
// 2. 每帧按「列（WallColumn）」O(1) 计算雨头区间，跳过 75%+ 的纯黑区域，仅发射发光活跃方片（上限 ROOM_POOL_CAP）；
// 3. 原生集成「球面数字声呐显影」与「子弹时间冲击波凝结微颤」。

/** 一个面属于房间的哪一类，决定字号与基底亮度。 */
enum class SurfaceClass { AUTO, WALL, FLOOR, CEILING, FURNITURE }

/** 一块三角网格（Stage 内容坐标，米）。 */
class RoomTriangles(
    val positions: FloatArray,
    val indices: IntArray,
    val classes: Array<SurfaceClass>? = null,
) {
    val triangleCount get() = indices.size / 3
    fun p(i: Int) = P3(positions[i * 3], positions[i * 3 + 1], positions[i * 3 + 2])

    fun minY(): Float { var m = Float.MAX_VALUE; for (i in 1 until positions.size step 3) m = min(m, positions[i]); return m }
    fun maxY(): Float { var m = -Float.MAX_VALUE; for (i in 1 until positions.size step 3) m = max(m, positions[i]); return m }

    companion object {
        fun concat(parts: List<RoomTriangles>): RoomTriangles {
            if (parts.isEmpty()) return RoomTriangles(FloatArray(0), IntArray(0))
            if (parts.size == 1) return parts[0]
            val pos = FloatArray(parts.sumOf { it.positions.size })
            val idx = IntArray(parts.sumOf { it.indices.size })
            val cls = Array(idx.size / 3) { SurfaceClass.AUTO }
            var pOff = 0; var iOff = 0
            for (part in parts) {
                part.positions.copyInto(pos, pOff)
                val base = pOff / 3
                for (k in part.indices.indices) idx[iOff + k] = part.indices[k] + base
                part.classes?.copyInto(cls, iOff / 3)
                pOff += part.positions.size; iOff += part.indices.size
            }
            return RoomTriangles(pos, idx, cls)
        }

        fun box(min: P3, max: P3, cls: SurfaceClass = SurfaceClass.AUTO): RoomTriangles {
            val p = listOf(
                P3(min.x, min.y, min.z), P3(max.x, min.y, min.z), P3(max.x, max.y, min.z), P3(min.x, max.y, min.z),
                P3(min.x, min.y, max.z), P3(max.x, min.y, max.z), P3(max.x, max.y, max.z), P3(min.x, max.y, max.z),
            )
            val faces = intArrayOf(
                0, 1, 2, 0, 2, 3, 4, 6, 5, 4, 7, 6, 0, 3, 7, 0, 7, 4,
                1, 5, 6, 1, 6, 2, 0, 4, 5, 0, 5, 1, 3, 2, 6, 3, 6, 7,
            )
            val pos = FloatArray(24).also { a -> p.forEachIndexed { i, v -> a[i * 3] = v.x; a[i * 3 + 1] = v.y; a[i * 3 + 2] = v.z } }
            return RoomTriangles(pos, faces, Array(12) { cls })
        }
    }
}

/** 虚拟房间：4 × 4 × 2.8 m 的四面墙加地板、天花板，前方一张桌子，左边一个柜子。 */
object VirtualRoom {
    fun triangles(): RoomTriangles = RoomTriangles.concat(
        listOf(
            RoomTriangles.box(P3(-2f, 0f, -2.2f), P3(2f, 2.8f, 1.8f)),
            RoomTriangles.box(P3(-0.6f, 0f, -1.4f), P3(0.6f, 0.74f, -0.8f), SurfaceClass.FURNITURE),
            RoomTriangles.box(P3(-2f, 0f, -1.3f), P3(-1.55f, 1.8f, -0.3f), SurfaceClass.FURNITURE),
        ),
    )
}

fun SemanticLabelType.toSurfaceClass(): SurfaceClass = when (this) {
    SemanticLabelType.WALL, SemanticLabelType.DOOR, SemanticLabelType.WINDOW, SemanticLabelType.OPENING,
    SemanticLabelType.VIRTUAL_WALL, SemanticLabelType.CURTAIN, SemanticLabelType.WALL_ART,
    SemanticLabelType.BEAM, SemanticLabelType.COLUMN -> SurfaceClass.WALL
    SemanticLabelType.FLOOR, SemanticLabelType.STAIRWAY -> SurfaceClass.FLOOR
    SemanticLabelType.CEILING -> SurfaceClass.CEILING
    SemanticLabelType.UNKNOWN -> SurfaceClass.AUTO
    else -> SurfaceClass.FURNITURE
}

/** 开放寻址原生 Long 集合，取代 HashSet<Long> 消除布局阶段十万级 Long 装箱 GC。 */
internal class LongOpenSet(expected: Int) {
    private var mask: Int
    private var keys: LongArray
    private var size = 0
    private var growAt: Int

    init {
        var cap = 32
        val target = max(32, expected * 2)
        while (cap < target) cap = cap shl 1
        mask = cap - 1
        keys = LongArray(cap) { EMPTY }
        growAt = (cap * 3) ushr 2
    }

    fun add(key: Long): Boolean {
        val k = if (key == EMPTY) EMPTY + 1 else key
        var idx = mixHash(k) and mask
        while (true) {
            val cur = keys[idx]
            if (cur == EMPTY) {
                keys[idx] = k
                if (++size >= growAt) rehash()
                return true
            }
            if (cur == k) return false
            idx = (idx + 1) and mask
        }
    }

    fun has(key: Long): Boolean {
        val k = if (key == EMPTY) EMPTY + 1 else key
        var idx = mixHash(k) and mask
        while (true) {
            val cur = keys[idx]
            if (cur == EMPTY) return false
            if (cur == k) return true
            idx = (idx + 1) and mask
        }
    }

    private fun rehash() {
        val old = keys
        val newCap = old.size shl 1
        val next = LongArray(newCap) { EMPTY }
        val newMask = newCap - 1
        for (k in old) {
            if (k == EMPTY) continue
            var idx = mixHash(k) and newMask
            while (next[idx] != EMPTY) idx = (idx + 1) and newMask
            next[idx] = k
        }
        keys = next
        mask = newMask
        growAt = (newCap * 3) ushr 2
    }

    private fun mixHash(k: Long): Int = ((k xor (k ushr 32)).toInt() * -1640531527)

    companion object {
        private const val EMPTY = Long.MIN_VALUE
    }
}

/**
 * 全屋编译后的稀疏表面场（不可变快照，后台构建，多线程只读）：
 * - 竖直与倾斜面按空间列 [colCount] 分组，同列槽位连续排布，每帧先算列级雨头再挑选活跃槽位；
 * - 水平面（地面 / 桌面 / 天花板）仅保留有字的稀疏点位 [flatCount]；
 * - 家具折边与墙角槽位带 [slotContour] 标记，在声呐显影与子弹时间冲击波下勾勒真实房间立体骨架。
 */
class RoomField(
    val slotCount: Int,
    // 竖直列数组（长度 colCount）
    val colCount: Int,
    val colStart: IntArray,
    val colEnd: IntArray,
    val colSeed: IntArray,
    val colSpeed: FloatArray,
    val colTrail: FloatArray,
    val colPeriod: FloatArray,
    val colPhase: FloatArray,
    val colCycleRate: FloatArray,
    val colCyclePhase: FloatArray,
    val colTickRate: FloatArray,
    val colHasContour: BooleanArray,
    // 竖直槽位数组（按列连续存放）
    val wallX: FloatArray, val wallY: FloatArray, val wallZ: FloatArray,
    val wallRx: FloatArray, val wallRy: FloatArray, val wallRz: FloatArray,
    val wallUx: FloatArray, val wallUy: FloatArray, val wallUz: FloatArray,
    val wallRow: IntArray,
    val wallDark: BooleanArray,
    val wallContour: BooleanArray,
    // 水平稀疏点位数组（长度 flatCount）
    val flatCount: Int,
    val flatX: FloatArray, val flatY: FloatArray, val flatZ: FloatArray,
    val flatRx: FloatArray, val flatRy: FloatArray, val flatRz: FloatArray,
    val flatUx: FloatArray, val flatUy: FloatArray, val flatUz: FloatArray,
    val flatSeed: IntArray,
    val flatBaseLum: FloatArray,
    val flatInterval: FloatArray,
    val flatPhase: FloatArray,
    val flatContour: BooleanArray,
    val minP: P3,
    val maxP: P3,
)

/** 房间稀疏池单帧动画参数。 */
class RoomAnimFrame(
    /** 矩阵流逝时间（秒，子弹时间悬停时停滞，放手暴雨时加速）。 */
    val flowTime: Float,
    /** 真实墙钟时间（秒，用于进场声呐波、子弹时间悬停高频微颤与冲击波扩散）。 */
    val realTime: Float,
    /** 进退场总亮度系数 0…1。 */
    val level: Float,
    /** 用户参考中心（用于进场球面声呐扫描波）。 */
    val sonarOrigin: P3,
    /** 进场声呐当前半径（米）；>= 999 表示进场扫描已完成。 */
    val sonarRadius: Float,
    /** 子弹时间凝结程度 0…1。 */
    val frozen: Float,
    /** 子弹时间冲击波源点与当前半径（米）；半径 < 0 表示无活跃冲击波。 */
    val shockOrigin: P3 = P3.ZERO,
    val shockRadius: Float = -1f,
)

/** 将多块房间三角网格编译为一个全局 [RoomField]。 */
object RoomFieldBuilder {
    fun build(meshes: List<RoomTriangles>, viewer: P3, topY: Float): RoomField? {
        if (meshes.isEmpty()) return null
        val merged = RoomTriangles.concat(meshes)
        if (merged.triangleCount == 0) return null

        // 第一步：快速检测折边（桌沿、柜角、墙角，相邻面法线夹角 > 36° 或家具外边界），打进 8 cm 三维体素集合
        val contourVoxels = detectCreaseVoxels(merged)

        // 临时收集竖直槽位与水平槽位
        val maxSlots = MatrixTuning.MAX_SLOTS_TOTAL
        var tmpWallCount = 0
        val wColKey = LongArray(maxSlots)
        val wColSeed = IntArray(maxSlots)
        val wZone = IntArray(maxSlots)
        val wRowsTotal = IntArray(maxSlots)
        val wRow = IntArray(maxSlots)
        val wPos = FloatArray(maxSlots * 3)
        val wRight = FloatArray(maxSlots * 3)
        val wUp = FloatArray(maxSlots * 3)
        val wContour = BooleanArray(maxSlots)

        val maxFlat = maxSlots / 4
        var fCount = 0
        val fPos = FloatArray(maxFlat * 3)
        val fRight = FloatArray(maxFlat * 3)
        val fUp = FloatArray(maxFlat * 3)
        val fSeed = IntArray(maxFlat)
        val fBase = FloatArray(maxFlat)
        val fInterval = FloatArray(maxFlat)
        val fPhase = FloatArray(maxFlat)
        val fContour = BooleanArray(maxFlat)

        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        fun expandBounds(px: Float, py: Float, pz: Float, r: Float) {
            if (px - r < minX) minX = px - r; if (py - r < minY) minY = py - r; if (pz - r < minZ) minZ = pz - r
            if (px + r > maxX) maxX = px + r; if (py + r > maxY) maxY = py + r; if (pz + r > maxZ) maxZ = pz + r
        }

        val seen = LongOpenSet(262_144)

        for (f in 0 until merged.triangleCount) {
            if (tmpWallCount >= maxSlots && fCount >= maxFlat) break
            val ia = merged.indices[f * 3]; val ib = merged.indices[f * 3 + 1]; val ic = merged.indices[f * 3 + 2]
            val a = merged.p(ia); val b = merged.p(ib); val c = merged.p(ic)
            var n = (b - a).cross(c - a)
            val len = n.length()
            if (len < 1e-8f) continue
            n = n * (1f / len)
            if (n.dot(viewer - (a + b + c) * (1f / 3f)) < 0f) n = -n
            val horizontal = abs(n.y) > MatrixTuning.HORIZONTAL_THRESHOLD
            var cls = merged.classes?.getOrNull(f) ?: SurfaceClass.AUTO
            if (cls == SurfaceClass.AUTO) cls = if (horizontal) (if (n.y > 0f) SurfaceClass.FLOOR else SurfaceClass.CEILING) else SurfaceClass.WALL
            val s = when (cls) {
                SurfaceClass.FURNITURE -> MatrixTuning.FURNITURE_CELL
                SurfaceClass.CEILING -> MatrixTuning.CEILING_CELL
                SurfaceClass.FLOOR -> MatrixTuning.FLOOR_CELL
                else -> if (horizontal) MatrixTuning.FLOOR_CELL else MatrixTuning.WALL_CELL
            }
            val ceiling = cls == SurfaceClass.CEILING || (cls != SurfaceClass.FURNITURE && n.y < 0f)
            val share = if (ceiling) MatrixTuning.CEILING_SHARE else MatrixTuning.FLOOR_SHARE
            val topRow = ceil(topY / s).toInt()
            val rows = ceil((topY + MatrixTuning.TOP_MARGIN) / s).toInt()
            val axis = if (horizontal) 0 else if (abs(n.x) >= abs(n.z)) 1 else 2
            val tag = axis + 4 * cls.ordinal
            // 竖直面横向列距略宽于单字高度（约 1.85 倍），既让字缩小到 1.5 cm 精致锐利，又保持列间黑缝与低槽位总数
            val sx = if (horizontal) s else s * MatrixTuning.WALL_COL_PITCH_RATIO

            val ax: Float; val ay: Float; val bx: Float; val by: Float; val cx: Float; val cy: Float
            when (axis) {
                0 -> { ax = a.x / sx; ay = a.z / s; bx = b.x / sx; by = b.z / s; cx = c.x / sx; cy = c.z / s }
                1 -> { ax = a.z / sx; ay = a.y / s; bx = b.z / sx; by = b.y / s; cx = c.z / sx; cy = c.y / s }
                else -> { ax = a.x / sx; ay = a.y / s; bx = b.x / sx; by = b.y / s; cx = c.x / sx; cy = c.y / s }
            }
            val e1x = bx - ax; val e1y = by - ay; val e2x = cx - ax; val e2y = cy - ay
            val area = e1x * e2y - e1y * e2x
            if (abs(area) < 1e-5f) continue
            val minI = floor(min(ax, min(bx, cx))).toInt(); val maxI = floor(max(ax, max(bx, cx))).toInt()
            val minJ = floor(min(ay, min(by, cy))).toInt(); val maxJ = floor(max(ay, max(by, cy))).toInt()
            if ((maxI - minI).toLong() * (maxJ - minJ) > 160_000L) continue

            val right = (if (horizontal) (P3(1f, 0f, 0f) - n * n.x) else P3.UP.cross(n)).normalized()
            val up = n.cross(right)
            val invArea = 1f / area

            for (i in minI..maxI) {
                for (j in minJ..maxJ) {
                    val dx = i + 0.5f - ax; val dy = j + 0.5f - ay
                    val w1 = (dx * e2y - dy * e2x) * invArea
                    val w2 = (e1x * dy - e1y * dx) * invArea
                    val w0 = 1f - w1 - w2
                    if (w0 < -1e-4f || w1 < -1e-4f || w2 < -1e-4f) continue
                    val px = a.x * w0 + b.x * w1 + c.x * w2
                    val py = a.y * w0 + b.y * w1 + c.y * w2
                    val pz = a.z * w0 + b.z * w1 + c.z * w2
                    val hx = px - viewer.x; val hz = pz - viewer.z
                    val dist = sqrt(hx * hx + hz * hz)
                    val keep = if (dist <= MatrixTuning.FAR_START) 1f else (MatrixTuning.FAR_START / dist).let { it * it }
                    val isContour = isNearCrease(contourVoxels, px, py, pz)
                    if (horizontal) {
                        if (fCount >= maxFlat) continue
                        val seed = MatrixHash.hash(tag, i, j, (py / 0.1f).roundToInt())
                        if (!isContour) {
                            if (MatrixHash.rnd(seed * 5 + 1) >= share) continue
                            if (keep < 1f && MatrixHash.rnd(seed * 13 + 7) >= keep) continue
                        } else if (MatrixHash.rnd(seed * 5 + 1) >= 0.55f) continue
                        val depthVal = py
                        val fine = (depthVal / s).roundToInt()
                        if (!seen.add(cellKey(tag, i, j, fine))) continue
                        val jx = MatrixHash.unit(seed, 1) - 0.5f; val jy = MatrixHash.unit(seed, 2) - 0.5f
                        val angle = MatrixHash.unit(seed, 3) * 6.2831853f
                        val ca = cos(angle); val sa = sin(angle)
                        val srx = right.x * ca + up.x * sa
                        val sry = right.y * ca + up.y * sa
                        val srz = right.z * ca + up.z * sa
                        val sux = n.y * srz - n.z * sry
                        val suy = n.z * srx - n.x * srz
                        val suz = n.x * sry - n.y * srx
                        val shift = s * 0.42f
                        val cxPos = px + (right.x * jx + up.x * jy) * shift + n.x * MatrixTuning.SURFACE_OFFSET
                        val cyPos = py + (right.y * jx + up.y * jy) * shift + n.y * MatrixTuning.SURFACE_OFFSET
                        val czPos = pz + (right.z * jx + up.z * jy) * shift + n.z * MatrixTuning.SURFACE_OFFSET
                        val half = s * MatrixTuning.GLYPH_FILL * (0.55f + 0.4f * MatrixHash.unit(seed, 4)) * 0.5f
                        val idx = fCount++
                        val o = idx * 3
                        fPos[o] = cxPos; fPos[o + 1] = cyPos; fPos[o + 2] = czPos
                        fRight[o] = srx * half; fRight[o + 1] = sry * half; fRight[o + 2] = srz * half
                        fUp[o] = sux * half; fUp[o + 1] = suy * half; fUp[o + 2] = suz * half
                        fSeed[idx] = seed
                        val bright = if (ceiling) MatrixTuning.CEILING_BRIGHTNESS else MatrixTuning.FLOOR_BRIGHTNESS
                        fBase[idx] = (0.12f + 0.22f * MatrixHash.rnd(seed * 5 + 4)) * bright + (if (isContour) 0.08f else 0f)
                        fInterval[idx] = 3f + 9f * MatrixHash.rnd(seed * 5 + 2)
                        fPhase[idx] = MatrixHash.rnd(seed * 5 + 3)
                        fContour[idx] = isContour
                        expandBounds(cxPos, cyPos, czPos, half)
                    } else {
                        if (tmpWallCount >= maxSlots) continue
                        val depthVal = if (axis == 1) px else pz
                        val coarse = (depthVal / 0.25f).roundToInt()
                        val cSeed = MatrixHash.hash(tag, i, coarse, 0)
                        if (keep < 1f && MatrixHash.rnd(cSeed * 13 + 7) >= keep) continue
                        val fine = (depthVal / s).roundToInt()
                        if (!seen.add(cellKey(tag, i, j, fine))) continue
                        val zone = MatrixHash.hash(tag, floor(i * sx / 0.5f).toInt(), coarse, 7)
                        val half = s * MatrixTuning.GLYPH_FILL * 0.5f
                        val cxPos = px + n.x * MatrixTuning.SURFACE_OFFSET
                        val cyPos = py + n.y * MatrixTuning.SURFACE_OFFSET
                        val czPos = pz + n.z * MatrixTuning.SURFACE_OFFSET
                        val idx = tmpWallCount++
                        val o = idx * 3
                        wColKey[idx] = ((tag.toLong() and 0xFFL) shl 48) or ((i.toLong() and 0xFFFFFFL) shl 24) or (coarse.toLong() and 0xFFFFFFL)
                        wColSeed[idx] = cSeed
                        wZone[idx] = zone
                        wRowsTotal[idx] = rows
                        wRow[idx] = topRow - j
                        wPos[o] = cxPos; wPos[o + 1] = cyPos; wPos[o + 2] = czPos
                        wRight[o] = right.x * half; wRight[o + 1] = right.y * half; wRight[o + 2] = right.z * half
                        wUp[o] = up.x * half; wUp[o + 1] = up.y * half; wUp[o + 2] = up.z * half
                        wContour[idx] = isContour
                        expandBounds(cxPos, cyPos, czPos, half)
                    }
                }
            }
        }

        if (tmpWallCount == 0 && fCount == 0) return null

        // 第二步：用无装箱原生 LongArray 排序（高 32 位为列哈希桶、低 32 位为源下标），真机耗时从 ~900 ms 降至 < 15 ms
        val sortKeys = LongArray(tmpWallCount)
        for (k in 0 until tmpWallCount) {
            val h = wColKey[k] xor (wColKey[k] ushr 29)
            sortKeys[k] = (h shl 32) or (k.toLong() and 0xFFFF_FFFFL)
        }
        java.util.Arrays.sort(sortKeys)

        var cols = 0
        for (k in 0 until tmpWallCount) {
            val curSrc = (sortKeys[k] and 0xFFFF_FFFFL).toInt()
            val prevSrc = if (k > 0) (sortKeys[k - 1] and 0xFFFF_FFFFL).toInt() else -1
            if (k == 0 || wColKey[curSrc] != wColKey[prevSrc]) cols++
        }

        val colStart = IntArray(cols)
        val colEnd = IntArray(cols)
        val colSeed = IntArray(cols)
        val colSpeed = FloatArray(cols)
        val colTrail = FloatArray(cols)
        val colPeriod = FloatArray(cols)
        val colPhase = FloatArray(cols)
        val colCycleRate = FloatArray(cols)
        val colCyclePhase = FloatArray(cols)
        val colTickRate = FloatArray(cols)
        val colHasContour = BooleanArray(cols)

        val wallX = FloatArray(tmpWallCount); val wallY = FloatArray(tmpWallCount); val wallZ = FloatArray(tmpWallCount)
        val wallRx = FloatArray(tmpWallCount); val wallRy = FloatArray(tmpWallCount); val wallRz = FloatArray(tmpWallCount)
        val wallUx = FloatArray(tmpWallCount); val wallUy = FloatArray(tmpWallCount); val wallUz = FloatArray(tmpWallCount)
        val wallRow = IntArray(tmpWallCount)
        val wallDark = BooleanArray(tmpWallCount)
        val wallContour = BooleanArray(tmpWallCount)

        var cIdx = -1
        var prevKey = Long.MIN_VALUE
        val gap = mix(8f, 1.5f, MatrixTuning.WALL_RAIN)
        for (outIdx in 0 until tmpWallCount) {
            val src = (sortKeys[outIdx] and 0xFFFF_FFFFL).toInt()
            val key = wColKey[src]
            val seed = wColSeed[src]
            if (outIdx == 0 || key != prevKey) {
                if (cIdx >= 0) colEnd[cIdx] = outIdx
                cIdx++
                prevKey = key
                colStart[cIdx] = outIdx
                colSeed[cIdx] = seed
                val h1 = MatrixHash.rnd(seed * 3 + 1)
                val h2 = MatrixHash.rnd(seed * 3 + 2)
                val h3 = MatrixHash.rnd(seed * 3 + 3)
                val zr = MatrixHash.rnd(wZone[src] * 7 + 5)
                val spread = MatrixTuning.WALL_SPREAD
                val zoneFactor = mix(0.65f, mix(0.25f, 1.75f, zr * zr), spread)
                val colFactor = mix(1f, 0.35f + 1.55f * h1 * h1, spread)
                val trail = MatrixTuning.WALL_TRAIL * (0.5f + h2)
                colSpeed[cIdx] = MatrixTuning.WALL_SPEED * zoneFactor * colFactor
                colTrail[cIdx] = trail
                colPeriod[cIdx] = min(wRowsTotal[src] + trail, trail * gap)
                colPhase[cIdx] = h3
                colCycleRate[cIdx] = 1f / (6f + 10f * h3)
                colCyclePhase[cIdx] = h1
                colTickRate[cIdx] = 1f + 3f * h2
            }
            val o = src * 3
            wallX[outIdx] = wPos[o]; wallY[outIdx] = wPos[o + 1]; wallZ[outIdx] = wPos[o + 2]
            wallRx[outIdx] = wRight[o]; wallRy[outIdx] = wRight[o + 1]; wallRz[outIdx] = wRight[o + 2]
            wallUx[outIdx] = wUp[o]; wallUy[outIdx] = wUp[o + 1]; wallUz[outIdx] = wUp[o + 2]
            val r = wRow[src]
            wallRow[outIdx] = r
            wallDark[outIdx] = MatrixHash.rnd(seed xor (r * -1640531535)) < 0.12f
            val ct = wContour[src]
            wallContour[outIdx] = ct
            if (ct) colHasContour[cIdx] = true
        }
        if (cIdx >= 0) colEnd[cIdx] = tmpWallCount

        return RoomField(
            slotCount = tmpWallCount + fCount,
            colCount = cols,
            colStart = colStart, colEnd = colEnd, colSeed = colSeed,
            colSpeed = colSpeed, colTrail = colTrail, colPeriod = colPeriod,
            colPhase = colPhase, colCycleRate = colCycleRate, colCyclePhase = colCyclePhase,
            colTickRate = colTickRate, colHasContour = colHasContour,
            wallX = wallX, wallY = wallY, wallZ = wallZ,
            wallRx = wallRx, wallRy = wallRy, wallRz = wallRz,
            wallUx = wallUx, wallUy = wallUy, wallUz = wallUz,
            wallRow = wallRow, wallDark = wallDark, wallContour = wallContour,
            flatCount = fCount,
            flatX = FloatArray(fCount) { fPos[it * 3] },
            flatY = FloatArray(fCount) { fPos[it * 3 + 1] },
            flatZ = FloatArray(fCount) { fPos[it * 3 + 2] },
            flatRx = FloatArray(fCount) { fRight[it * 3] },
            flatRy = FloatArray(fCount) { fRight[it * 3 + 1] },
            flatRz = FloatArray(fCount) { fRight[it * 3 + 2] },
            flatUx = FloatArray(fCount) { fUp[it * 3] },
            flatUy = FloatArray(fCount) { fUp[it * 3 + 1] },
            flatUz = FloatArray(fCount) { fUp[it * 3 + 2] },
            flatSeed = fSeed.copyOf(fCount),
            flatBaseLum = fBase.copyOf(fCount),
            flatInterval = fInterval.copyOf(fCount),
            flatPhase = fPhase.copyOf(fCount),
            flatContour = fContour.copyOf(fCount),
            minP = P3(minX, minY, minZ),
            maxP = P3(maxX, maxY, maxZ),
        )
    }

    /** 检测相邻三角面法线转折 > 36° 的折边，采样进 7 cm 空间体素表，用于勾勒桌沿、椅背与墙角。 */
    private fun detectCreaseVoxels(mesh: RoomTriangles): LongOpenSet {
        val triCount = min(mesh.triangleCount, 40_000)
        val voxels = LongOpenSet(min(max(256, triCount), 32_768))
        val edgeNormals = HashMap<Long, P3>(min(triCount * 2, 32_768))
        fun vKey(p: P3): Long {
            val ix = (p.x * 50f).roundToInt().toLong() and 0xFFFFFL
            val iy = (p.y * 50f).roundToInt().toLong() and 0xFFFFFL
            val iz = (p.z * 50f).roundToInt().toLong() and 0xFFFFFL
            return (ix shl 40) or (iy shl 20) or iz
        }
        fun eKey(a: Long, b: Long): Long {
            val lo = min(a, b); val hi = max(a, b)
            return (lo * -7046029254386353131L) xor hi
        }
        for (f in 0 until triCount) {
            val p0 = mesh.p(mesh.indices[f * 3])
            val p1 = mesh.p(mesh.indices[f * 3 + 1])
            val p2 = mesh.p(mesh.indices[f * 3 + 2])
            val n = (p1 - p0).cross(p2 - p0).normalized()
            if (n.lengthSquared() < 0.5f) continue
            val k0 = vKey(p0); val k1 = vKey(p1); val k2 = vKey(p2)
            val pts = arrayOf(p0 to p1, p1 to p2, p2 to p0)
            val keys = longArrayOf(eKey(k0, k1), eKey(k1, k2), eKey(k2, k0))
            for (e in 0..2) {
                val prev = edgeNormals.putIfAbsent(keys[e], n)
                if (prev != null && prev.dot(n) < 0.80f) {
                    val a = pts[e].first; val b = pts[e].second
                    val steps = ((b - a).length() / 0.06f).toInt().coerceIn(1, 24)
                    for (s in 0..steps) {
                        val t = s.toFloat() / steps
                        voxels.add(voxelKey(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t))
                    }
                }
            }
        }
        return voxels
    }

    private fun voxelKey(x: Float, y: Float, z: Float): Long {
        val gx = floor(x / 0.07f).toLong() and 0xFFFFFL
        val gy = floor(y / 0.07f).toLong() and 0xFFFFFL
        val gz = floor(z / 0.07f).toLong() and 0xFFFFFL
        return (gx shl 40) or (gy shl 20) or gz
    }

    private fun isNearCrease(voxels: LongOpenSet, x: Float, y: Float, z: Float): Boolean =
        voxels.has(voxelKey(x, y, z))

    private fun cellKey(tag: Int, i: Int, j: Int, fine: Int): Long =
        (tag.toLong() and 0xFFL shl 56) or ((i + 65536).toLong() and 0x3FFFFL shl 38) or
            ((j + 65536).toLong() and 0x3FFFFL shl 20) or ((fine + 262144).toLong() and 0xFFFFFL)
}

/**
 * 稀疏活跃字符池渲染器：
 * 按列跳过空白区，只向 [positions] 与 [attrs] 顺序发射 `lum > 0.022` 的活跃发光方片，返回本帧写入的方片总数。
 */
object RoomFieldAnimator {
    private val decay72 = FloatArray(1024) { 0.72.pow(it / 32.0).toFloat() }

    fun render(field: RoomField, frame: RoomAnimFrame, positions: ByteBuffer, attrs: ByteBuffer, maxQuads: Int = MatrixTuning.ROOM_POOL_CAP): Int {
        positions.position(0); positions.limit(positions.capacity())
        attrs.position(0); attrs.limit(attrs.capacity())
        if (frame.level <= 0.004f) return 0

        val flowT = frame.flowTime
        val realT = frame.realTime
        val uv = MatrixRoomAtlas.uv
        val edgeActive = mix(0.4f, 1f, MatrixTuning.WALL_RAIN)
        val sonarOn = frame.sonarRadius < 50f
        val shockOn = frame.shockRadius >= 0f
        val frozen = frame.frozen
        var emitted = 0

        // 1. 竖直与倾斜列（墙面 + 家具侧面）
        for (c in 0 until field.colCount) {
            if (emitted >= maxQuads) break
            val period = field.colPeriod[c]
            val trail = field.colTrail[c]
            val cycle = fract(flowT * field.colCycleRate[c] + field.colCyclePhase[c])
            val active = 1f - smoothstep(edgeActive - 0.025f, edgeActive + 0.025f, cycle)
            if (active <= 0.02f && !sonarOn && !shockOn && !field.colHasContour[c]) continue

            val phase = field.colPhase[c]
            val headRow = fract(flowT * field.colSpeed[c] / period + phase) * period - trail
            val seed = field.colSeed[c]
            val tickRate = field.colTickRate[c]

            for (i in field.colStart[c] until field.colEnd[c]) {
                if (emitted >= maxQuads) break
                val px = field.wallX[i]; val py = field.wallY[i]; val pz = field.wallZ[i]
                val contour = field.wallContour[i]

                var along = headRow - field.wallRow[i]
                along -= period * floor(along / period)
                var lum = 0f
                var head = false
                if (along < trail && active > 0.01f) {
                    lum = decay72[min(1023, max(0, (along * 32f).toInt()))] * active
                    head = along < 1.05f
                    if (field.wallDark[i] && !head) lum *= 0.25f
                }
                if (contour) {
                    val pulse = 0.09f + 0.05f * sin(realT * 2.2f + px * 3f + pz * 3f)
                    if (pulse > lum) lum = pulse
                }

                // 进场球面数字声呐扫描波：波前高光勾勒真实房间几何轮廓，波前之外纯黑未显影
                var cyanShift = 0f
                if (sonarOn) {
                    val dx = px - frame.sonarOrigin.x; val dy = py - frame.sonarOrigin.y; val dz = pz - frame.sonarOrigin.z
                    val d = sqrt(dx * dx + dy * dy + dz * dz)
                    val reveal = 1f - smoothstep(frame.sonarRadius - 0.12f, frame.sonarRadius + 0.18f, d)
                    if (reveal <= 0.005f) continue
                    val band = 1f - abs(d - frame.sonarRadius) / MatrixTuning.SONAR_BAND
                    if (band > 0f) {
                        val boost = band * band * (if (contour) 1.0f else 0.58f)
                        lum = max(lum, boost)
                        cyanShift = max(cyanShift, band)
                    }
                    lum *= reveal
                }

                // 子弹时间空间冲击波光环：扫过之处爆亮为冰青白
                if (shockOn) {
                    val dx = px - frame.shockOrigin.x; val dy = py - frame.shockOrigin.y; val dz = pz - frame.shockOrigin.z
                    val d = sqrt(dx * dx + dy * dy + dz * dz)
                    val ring = 1f - abs(d - frame.shockRadius) / 0.36f
                    if (ring > 0f) {
                        val w = ring * ring
                        lum = max(lum, w * (if (contour) 0.98f else 0.72f))
                        cyanShift = max(cyanShift, w)
                    }
                }
                if (frozen > 0.05f && head) cyanShift = max(cyanShift, frozen * 0.85f)

                lum *= frame.level
                if (lum <= 0.022f) continue

                val tick = floor(flowT * tickRate + along * 0.5f + phase * 13f).toInt()
                val baseGlyph = ((MatrixHash.pcg(seed * 7919 + field.wallRow[i] * 104729 + tick * 15485863).toLong() and 0xFFFF_FFFFL) % MatrixRoomAtlas.GLYPHS).toInt()
                val cell = if (head || cyanShift > 0.45f) MatrixRoomAtlas.HEAD_OFFSET + baseGlyph else baseGlyph
                val color = GlyphColor.LEVELS[GlyphColor.level(lum, head, cyanShift)]
                if (color == 0) continue

                // 子弹时间悬停时，雨滴头在空中发生细微高频晶格震颤（电影中悬停子弹的张力感）
                var oy = py
                if (frozen > 0.1f && head) {
                    oy += sin(realT * 34f + seed * 0.13f) * 0.0018f * frozen
                }
                writeQuad(
                    positions, attrs,
                    px, oy, pz,
                    field.wallRx[i], field.wallRy[i], field.wallRz[i],
                    field.wallUx[i], field.wallUy[i], field.wallUz[i],
                    uv, cell * 8, color,
                )
                emitted++
            }
        }

        // 2. 水平面稀疏点位（地板 / 桌面 / 天花板）
        for (i in 0 until field.flatCount) {
            if (emitted >= maxQuads) break
            val px = field.flatX[i]; val py = field.flatY[i]; val pz = field.flatZ[i]
            val interval = field.flatInterval[i]
            val phase = flowT / interval + field.flatPhase[i]
            val since = fract(phase) * interval
            var lum = field.flatBaseLum[i] + 0.52f * exp(-since * 6f)
            var cyanShift = 0f
            val contour = field.flatContour[i]

            if (sonarOn) {
                val dx = px - frame.sonarOrigin.x; val dy = py - frame.sonarOrigin.y; val dz = pz - frame.sonarOrigin.z
                val d = sqrt(dx * dx + dy * dy + dz * dz)
                val reveal = 1f - smoothstep(frame.sonarRadius - 0.12f, frame.sonarRadius + 0.18f, d)
                if (reveal <= 0.005f) continue
                val band = 1f - abs(d - frame.sonarRadius) / MatrixTuning.SONAR_BAND
                if (band > 0f) {
                    lum = max(lum, band * band * (if (contour) 0.95f else 0.52f))
                    cyanShift = max(cyanShift, band)
                }
                lum *= reveal
            }
            if (shockOn) {
                val dx = px - frame.shockOrigin.x; val dy = py - frame.shockOrigin.y; val dz = pz - frame.shockOrigin.z
                val d = sqrt(dx * dx + dy * dy + dz * dz)
                val ring = 1f - abs(d - frame.shockRadius) / 0.36f
                if (ring > 0f) {
                    val w = ring * ring
                    lum = max(lum, w * 0.78f)
                    cyanShift = max(cyanShift, w)
                }
            }

            lum *= frame.level
            if (lum <= 0.022f) continue

            val seed = field.flatSeed[i]
            val baseGlyph = ((MatrixHash.pcg(seed * 31 + floor(phase).toInt() * 7).toLong() and 0xFFFF_FFFFL) % MatrixRoomAtlas.GLYPHS).toInt()
            val cell = if (cyanShift > 0.45f) MatrixRoomAtlas.HEAD_OFFSET + baseGlyph else baseGlyph
            val color = GlyphColor.LEVELS[GlyphColor.level(lum, cyanShift > 0.6f, cyanShift)]
            if (color == 0) continue

            writeQuad(
                positions, attrs,
                px, py, pz,
                field.flatRx[i], field.flatRy[i], field.flatRz[i],
                field.flatUx[i], field.flatUy[i], field.flatUz[i],
                uv, cell * 8, color,
            )
            emitted++
        }
        return emitted
    }
}

internal fun fract(x: Float) = x - floor(x)
internal fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
internal fun smoothstep(e0: Float, e1: Float, x: Float): Float {
    val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
