package com.fuan.notes.ui.matrix

import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 纯几何老式硬连线话筒（Western Electric 500 / G-type，约 0.72× 比例，全长约 15.5 cm，零 SDK 依赖，可完整单测）。
 *
 * 视觉语言：话筒是「尼奥眼中的矩阵物体」，与代码组成的房间同一套语言——
 * 纯黑无光照剪影只负责遮挡，形体完全由贴合曲面、顺世界重力流淌的代码雨定义（[codeSkin]）。
 *
 * 局部坐标：`+Y` 听筒（耳杯）、`-Y` 话筒（嘴杯）、`+Z` 杯口朝向（面朝人脸）、`-Z` 拱背。
 */
internal object MatrixPhoneGeometry {
    /** 话筒端底部螺旋线接入插口（局部坐标）。 */
    val CORD_SOCKET_LOCAL = P3(0f, -0.079f, -0.005f)
    /** 螺旋电话线总垂坠长度（米）与圈数。 */
    const val CORD_LENGTH = 0.106f
    const val CORD_TURNS = 5.5f
    /** 代码表皮的字符格距（米）：约 4.6 mm，与电影中特工身上细密的代码同一观感。 */
    const val SKIN_PITCH = 0.0046f
    /** 电话线上的字符数。 */
    const val CORD_SKIN_COUNT = 30

    private val EAR_CUP_CENTER = P3(0f, 0.064f, 0.005f)
    private val EAR_CUP_AXIS = P3(0f, -0.22f, 0.975f).normalized()
    private val MOUTH_CUP_CENTER = P3(0f, -0.064f, 0.005f)
    private val MOUTH_CUP_AXIS = P3(0f, 0.28f, 0.960f).normalized()

    data class RawGeometry(
        val positions: List<P3>,
        val normals: List<P3>,
        val indices: IntArray,
    ) {
        val triangleCount: Int get() = indices.size / 3
    }

    /**
     * 代码表皮采样（SoA，零对象分配读取）：每个采样点是贴在曲面上的一个字符格。
     * - [column]：字符所属的「列」（局部参数空间里稳定），同列字符共享一道代码雨；
     * - [rim]：杯缘高曲率处，基础亮度略高，勾勒复古双圆杯轮廓；
     * - [topness]：0 = 听筒顶端 … 1 = 话筒底端，驱动凝聚与化雨的先后顺序。
     */
    class CodeSkin(
        val count: Int,
        val lx: FloatArray, val ly: FloatArray, val lz: FloatArray,
        val nx: FloatArray, val ny: FloatArray, val nz: FloatArray,
        val column: IntArray,
        val rim: BooleanArray,
        val topness: FloatArray,
        val seed: IntArray,
    )

    val codeSkin: CodeSkin by lazy { buildCodeSkin() }

    /**
     * 经典 WE-500 双响振铃节拍包络（0..1）：
     * 周期 [MatrixTuning.PHONE_RING_CYCLE_S] 内，0.00..0.34 s 第一响、0.46..0.80 s 第二响，与音频严格同频锁相。
     */
    fun ringEnvelope(age: Float): Float {
        if (age < 0f) return 0f
        val phase = age % MatrixTuning.PHONE_RING_CYCLE_S
        fun burst(start: Float, end: Float): Float {
            if (phase < start || phase > end) return 0f
            val edge = 0.028f
            val atk = ((phase - start) / edge).coerceIn(0f, 1f)
            val rel = ((end - phase) / edge).coerceIn(0f, 1f)
            return min(atk, rel)
        }
        return max(burst(0f, 0.34f), burst(0.46f, 0.80f))
    }

    /** 当前响铃脉冲在话筒上从听筒扫向话筒的进度 0..1；不在响铃窗口内返回 -1。 */
    fun ringSweep(ringPhase: Float): Float = when {
        ringPhase in 0f..0.34f -> ringPhase / 0.34f
        ringPhase in 0.46f..0.80f -> (ringPhase - 0.46f) / 0.34f
        else -> -1f
    }

    /** 将右手正交基 `(ex, ey, ez)`（列向量）转为稳定轴角 `(axis, angle)`。 */
    fun basisToAxisAngle(ex: P3, ey: P3, ez: P3): Pair<P3, Float> {
        val m00 = ex.x; val m01 = ey.x; val m02 = ez.x
        val m10 = ex.y; val m11 = ey.y; val m12 = ez.y
        val m20 = ex.z; val m21 = ey.z; val m22 = ez.z
        val trace = m00 + m11 + m22
        var qx: Float; var qy: Float; var qz: Float; var qw: Float
        if (trace > 0f) {
            val s = sqrt(trace + 1f) * 2f
            qw = 0.25f * s
            qx = (m21 - m12) / s
            qy = (m02 - m20) / s
            qz = (m10 - m01) / s
        } else if (m00 > m11 && m00 > m22) {
            val s = sqrt((1f + m00 - m11 - m22).coerceAtLeast(1e-8f)) * 2f
            qw = (m21 - m12) / s
            qx = 0.25f * s
            qy = (m01 + m10) / s
            qz = (m02 + m20) / s
        } else if (m11 > m22) {
            val s = sqrt((1f + m11 - m00 - m22).coerceAtLeast(1e-8f)) * 2f
            qw = (m02 - m20) / s
            qx = (m01 + m10) / s
            qy = 0.25f * s
            qz = (m12 + m21) / s
        } else {
            val s = sqrt((1f + m22 - m00 - m11).coerceAtLeast(1e-8f)) * 2f
            qw = (m10 - m01) / s
            qx = (m02 + m20) / s
            qy = (m12 + m21) / s
            qz = 0.25f * s
        }
        val len = sqrt(qx * qx + qy * qy + qz * qz + qw * qw).coerceAtLeast(1e-8f)
        qx /= len; qy /= len; qz /= len; qw /= len
        if (qw < 0f) { qx = -qx; qy = -qy; qz = -qz; qw = -qw }
        val sinHalf = sqrt(qx * qx + qy * qy + qz * qz)
        if (sinHalf < 1e-6f) return P3.UP to 0f
        val angle = 2f * atan2(sinHalf, qw)
        return P3(qx / sinHalf, qy / sinHalf, qz / sinHalf) to angle
    }

    /** 构造老式胶木听筒遮挡体网格（拱背手柄 + 听筒杯 + 话筒杯）。 */
    fun handsetGeometry(): RawGeometry {
        val pos = ArrayList<P3>(1400)
        val nrm = ArrayList<P3>(1400)
        val idx = ArrayList<Int>(4800)
        appendHandle(pos, nrm, idx)
        appendCup(pos, nrm, idx, EAR_CUP_CENTER, EAR_CUP_AXIS, cupProfile(deepConcave = false))
        appendCup(pos, nrm, idx, MOUTH_CUP_CENTER, MOUTH_CUP_AXIS, cupProfile(deepConcave = true))
        return RawGeometry(pos, nrm, idx.toIntArray())
    }

    /** 构造顺 `-Y` 垂坠的 5.5 圈三维螺旋电话线遮挡体网格。 */
    fun cordGeometry(): RawGeometry {
        val pos = ArrayList<P3>(600)
        val nrm = ArrayList<P3>(600)
        val idx = ArrayList<Int>(3200)

        val steps = 82
        val sides = 6
        val wireR = 0.0021f
        val spine = Array(steps + 1) { i -> cordSpinePoint(i.toFloat() / steps) }
        val tangents = Array(steps + 1) { i ->
            (spine[min(steps, i + 1)] - spine[max(0, i - 1)]).normalized()
        }
        // 平行输运（Bishop）标架，确保螺旋细管无扭折奇点
        val frameN = Array(steps + 1) { P3(1f, 0f, 0f) }
        val frameB = Array(steps + 1) { P3(0f, 0f, 1f) }
        frameN[0] = (P3(1f, 0f, 0f) - tangents[0] * tangents[0].x).normalized()
        frameB[0] = tangents[0].cross(frameN[0]).normalized()
        for (i in 1..steps) {
            val t = tangents[i]
            val proj = frameN[i - 1] - t * frameN[i - 1].dot(t)
            frameN[i] = if (proj.lengthSquared() < 1e-6f) frameN[i - 1] else proj.normalized()
            frameB[i] = t.cross(frameN[i]).normalized()
        }
        val base = pos.size
        for (i in 0..steps) {
            val u = i.toFloat() / steps
            val r = wireR * (if (u > 0.88f) 1f - 0.55f * ((u - 0.88f) / 0.12f) else 1f)
            for (j in 0..sides) {
                val a = j.toFloat() / sides * 2f * PI.toFloat()
                val dir = (frameN[i] * cos(a) + frameB[i] * sin(a)).normalized()
                pos += spine[i] + dir * r
                nrm += dir
            }
        }
        val row = sides + 1
        for (i in 0 until steps) for (j in 0 until sides) {
            val a = base + i * row + j
            val b = base + (i + 1) * row + j
            val c = base + (i + 1) * row + j + 1
            val d = base + i * row + j + 1
            emitOutwardTri(pos, nrm, idx, a, b, c)
            emitOutwardTri(pos, nrm, idx, a, c, d)
        }
        return RawGeometry(pos, nrm, idx.toIntArray())
    }

    /** 螺旋电话线中心线（局部坐标，插口为原点，u = 0..1 顺重力向下）。 */
    fun cordSpinePoint(u: Float): P3 {
        val y = -u * CORD_LENGTH
        val rampIn = (u / 0.12f).coerceIn(0f, 1f)
        val rampOut = ((1f - u) / 0.08f).coerceIn(0f, 1f)
        val coilR = 0.0085f * rampIn * (0.45f + 0.55f * rampOut)
        val theta = u * CORD_TURNS * 2f * PI.toFloat()
        return P3(cos(theta) * coilR, y, sin(theta) * coilR)
    }

    // —— 手柄 ——

    private fun handleSpine(t: Float): P3 = P3(0f, 0.064f * t, -0.023f * (1f - t * t) + 0.003f)
    private fun handleTangent(t: Float): P3 = P3(0f, 0.064f, 0.046f * t).normalized()
    private fun handleRadii(t: Float): Pair<Float, Float> {
        val flare = t * t
        return (0.0112f + 0.0044f * flare) to (0.0092f + 0.0036f * flare)
    }

    private fun sp(c: Float, p: Float): Float = if (c == 0f) 0f else (if (c < 0f) -1f else 1f) * abs(c).pow(p)

    private const val HANDLE_EXP = 0.68f

    /** 手柄超椭圆截面上的点与法线。 */
    private fun handlePoint(t: Float, theta: Float, inflate: Float = 0f): Pair<P3, P3> {
        val spine = handleSpine(t)
        val binormal = P3(1f, 0f, 0f)
        val normal = binormal.cross(handleTangent(t)).normalized()
        val (rx0, rz0) = handleRadii(t)
        val rx = rx0 + inflate
        val rz = rz0 + inflate
        val ct = cos(theta); val st = sin(theta)
        val p = spine + binormal * (rx * sp(ct, HANDLE_EXP)) + normal * (rz * sp(st, HANDLE_EXP))
        val n = (binormal * (sp(ct, 2f - HANDLE_EXP) / rx) + normal * (sp(st, 2f - HANDLE_EXP) / rz)).normalized()
        return p to n
    }

    private fun appendHandle(pos: MutableList<P3>, nrm: MutableList<P3>, idx: MutableList<Int>) {
        val rings = 24
        val segs = 20
        val base = pos.size
        for (i in 0..rings) {
            val t = -1f + 2f * (i.toFloat() / rings)
            for (j in 0..segs) {
                val (p, n) = handlePoint(t, j.toFloat() / segs * 2f * PI.toFloat())
                pos += p
                nrm += n
            }
        }
        val row = segs + 1
        for (i in 0 until rings) for (j in 0 until segs) {
            val a = base + i * row + j
            val b = base + (i + 1) * row + j
            val c = base + (i + 1) * row + j + 1
            val d = base + i * row + j + 1
            emitOutwardTri(pos, nrm, idx, a, b, c)
            emitOutwardTri(pos, nrm, idx, a, c, d)
        }
    }

    private fun insideHandle(p: P3): Boolean {
        if (abs(p.y) > 0.064f) return false
        val t = (p.y / 0.064f).coerceIn(-1f, 1f)
        val spine = handleSpine(t)
        val normal = P3(1f, 0f, 0f).cross(handleTangent(t)).normalized()
        val d = p - spine
        val (rx, rz) = handleRadii(t)
        val lx = d.x / rx
        val lz = d.dot(normal) / rz
        return lx * lx + lz * lz < 0.86f
    }

    // —— 双圆杯 ——

    /** 旋转体截面轮廓：(沿杯轴位移 s, 径向半径 r)，覆盖背面圆顶 → 旋帽台阶 → 圆润杯缘 → 内凹声学网罩。 */
    private fun cupProfile(deepConcave: Boolean): Array<Pair<Float, Float>> {
        val dishDepth = if (deepConcave) 0.0065f else 0.0098f
        return arrayOf(
            -0.0215f to 0.0004f,
            -0.0205f to 0.0085f,
            -0.0172f to 0.0155f,
            -0.0115f to 0.0202f,
            -0.0045f to 0.0226f,
            -0.0010f to 0.0246f,
            0.0032f to 0.0248f,
            0.0088f to 0.0238f,
            0.0138f to 0.0218f,
            0.0152f to 0.0192f,
            0.0135f to 0.0155f,
            (dishDepth + 0.0022f) to 0.0095f,
            dishDepth to 0.0004f,
        )
    }

    private fun profileNormal(profile: Array<Pair<Float, Float>>, k: Int): Pair<Float, Float> {
        if (k == 0) return -1f to 0f
        if (k == profile.lastIndex) return 1f to 0f
        val prev = profile[k - 1]
        val next = profile[k + 1]
        val ds = next.first - prev.first
        val dr = next.second - prev.second
        val nl = sqrt(ds * ds + dr * dr).coerceAtLeast(1e-6f)
        return (-dr / nl) to (ds / nl)
    }

    private fun cupFrame(axis: P3): Pair<P3, P3> {
        val vAxis = axis.cross(P3(1f, 0f, 0f)).normalized()
        val uAxis = vAxis.cross(axis).normalized()
        return uAxis to vAxis
    }

    private fun appendCup(
        pos: MutableList<P3>,
        nrm: MutableList<P3>,
        idx: MutableList<Int>,
        center: P3,
        axis: P3,
        profile: Array<Pair<Float, Float>>,
    ) {
        val radialSegs = 24
        val (uAxis, vAxis) = cupFrame(axis)
        val base = pos.size
        for (k in profile.indices) {
            val (s, r) = profile[k]
            val (ns, nr) = profileNormal(profile, k)
            for (j in 0..radialSegs) {
                val a = j.toFloat() / radialSegs * 2f * PI.toFloat()
                val radDir = uAxis * cos(a) + vAxis * sin(a)
                pos += center + axis * s + radDir * r
                nrm += (axis * ns + radDir * nr).normalized()
            }
        }
        val row = radialSegs + 1
        for (k in 0 until profile.lastIndex) for (j in 0 until radialSegs) {
            val a = base + k * row + j
            val b = base + (k + 1) * row + j
            val c = base + (k + 1) * row + j + 1
            val d = base + k * row + j + 1
            emitOutwardTri(pos, nrm, idx, a, b, c)
            emitOutwardTri(pos, nrm, idx, a, c, d)
        }
    }

    private fun insideCup(p: P3, center: P3, axis: P3): Boolean {
        val d = p - center
        val s = d.dot(axis)
        if (s < -0.0205f || s > 0.0140f) return false
        val radial = (d - axis * s).length()
        return radial < 0.0232f
    }

    private fun emitOutwardTri(pos: List<P3>, nrm: List<P3>, idx: MutableList<Int>, a: Int, b: Int, c: Int) {
        val p0 = pos[a]; val p1 = pos[b]; val p2 = pos[c]
        val face = (p1 - p0).cross(p2 - p0)
        if (face.lengthSquared() < 1e-12f) return
        if (face.dot(nrm[a] + nrm[b] + nrm[c]) < 0f) {
            idx += a; idx += c; idx += b
        } else {
            idx += a; idx += b; idx += c
        }
    }

    // —— 代码表皮采样 ——

    private fun buildCodeSkin(): CodeSkin {
        val pts = ArrayList<P3>(1000)
        val nrms = ArrayList<P3>(1000)
        val cols = ArrayList<Int>(1000)
        val rims = ArrayList<Boolean>(1000)

        // 1. 拱背手柄：沿长度 22 行 × 绕截面 13 列，列沿手柄长轴 = 握持时近乎竖直的代码雨列
        val hRows = 22
        val hCols = 13
        for (i in 0 until hRows) {
            val t = -0.80f + 1.60f * (i + 0.5f) / hRows
            for (j in 0 until hCols) {
                val (p, n) = handlePoint(t, (j + 0.5f) / hCols * 2f * PI.toFloat())
                if (insideCup(p, EAR_CUP_CENTER, EAR_CUP_AXIS) || insideCup(p, MOUTH_CUP_CENTER, MOUTH_CUP_AXIS)) continue
                pts += p; nrms += n; cols += 100 + j; rims += false
            }
        }

        // 2. 双圆杯：沿截面轮廓按弧长等距取环，每环按周长自适应字符数；列 = 26 条经线分箱
        fun sampleCup(center: P3, axis: P3, profile: Array<Pair<Float, Float>>, colBase: Int) {
            val (uAxis, vAxis) = cupFrame(axis)
            val cum = FloatArray(profile.size)
            for (k in 1 until profile.size) {
                val ds = profile[k].first - profile[k - 1].first
                val dr = profile[k].second - profile[k - 1].second
                cum[k] = cum[k - 1] + sqrt(ds * ds + dr * dr)
            }
            val total = cum.last()
            var arc = SKIN_PITCH * 0.5f
            while (arc < total) {
                var k = 1
                while (k < profile.lastIndex && cum[k] < arc) k++
                val segLen = (cum[k] - cum[k - 1]).coerceAtLeast(1e-6f)
                val f = ((arc - cum[k - 1]) / segLen).coerceIn(0f, 1f)
                val s = profile[k - 1].first + (profile[k].first - profile[k - 1].first) * f
                val r = profile[k - 1].second + (profile[k].second - profile[k - 1].second) * f
                val n0 = profileNormal(profile, k - 1)
                val n1 = profileNormal(profile, k)
                val ns = n0.first + (n1.first - n0.first) * f
                val nr = n0.second + (n1.second - n0.second) * f
                val around = max(1, (2f * PI.toFloat() * r / (SKIN_PITCH * 1.12f)).roundToInt())
                val isRim = r > 0.0212f && s > 0.0040f
                for (q in 0 until around) {
                    val a = (q + 0.5f) / around * 2f * PI.toFloat()
                    val radDir = uAxis * cos(a) + vAxis * sin(a)
                    val p = center + axis * s + radDir * r
                    if (insideHandle(p)) continue
                    val other = if (colBase == 200) insideCup(p, MOUTH_CUP_CENTER, MOUTH_CUP_AXIS)
                    else insideCup(p, EAR_CUP_CENTER, EAR_CUP_AXIS)
                    if (other) continue
                    pts += p
                    nrms += (axis * ns + radDir * nr).normalized()
                    cols += colBase + floor(a / (2f * PI.toFloat()) * 26f).toInt().coerceIn(0, 25)
                    rims += isRim
                }
                arc += SKIN_PITCH
            }
        }
        sampleCup(EAR_CUP_CENTER, EAR_CUP_AXIS, cupProfile(deepConcave = false), 200)
        sampleCup(MOUTH_CUP_CENTER, MOUTH_CUP_AXIS, cupProfile(deepConcave = true), 300)

        val n = pts.size
        return CodeSkin(
            count = n,
            lx = FloatArray(n) { pts[it].x }, ly = FloatArray(n) { pts[it].y }, lz = FloatArray(n) { pts[it].z },
            nx = FloatArray(n) { nrms[it].x }, ny = FloatArray(n) { nrms[it].y }, nz = FloatArray(n) { nrms[it].z },
            column = cols.toIntArray(),
            rim = rims.toBooleanArray(),
            topness = FloatArray(n) { ((0.088f - pts[it].y) / 0.176f).coerceIn(0f, 1f) },
            seed = IntArray(n) { MatrixHash.hash(4517, it, cols[it], 29) },
        )
    }
}

/** PICO Spatial SDK 封装：老式话筒与螺旋线的纯黑遮挡体网格（无光照、无高光，形体全靠表面代码）。 */
internal object MatrixPhoneModel {
    fun handsetMesh(): MeshResource = toMeshResource(MatrixPhoneGeometry.handsetGeometry(), "matrix.phone.handset")

    fun cordMesh(): MeshResource = toMeshResource(MatrixPhoneGeometry.cordGeometry(), "matrix.phone.cord")

    /** 与房间遮挡体相同的不透明纯黑无光照材质：写深度、挡住身后的代码与背面字符，本身不可见。 */
    fun occluderMaterial(): UnlitMaterial = GlyphMesh.blackMaterial()

    fun basisToQuat(ex: P3, ey: P3, ez: P3): Quat {
        val (axis, angle) = MatrixPhoneGeometry.basisToAxisAngle(ex, ey, ez)
        return Quat(Vector3(axis.x, axis.y, axis.z), angle)
    }

    private fun toMeshResource(raw: MatrixPhoneGeometry.RawGeometry, name: String): MeshResource {
        val positions = ArrayList<Vector3>(raw.positions.size)
        for (p in raw.positions) positions += Vector3(p.x, p.y, p.z)
        val normals = ArrayList<Vector3>(raw.normals.size)
        for (n in raw.normals) normals += Vector3(n.x, n.y, n.z)
        val model = MeshModel(positions = positions, triangleIndices = raw.indices.toList(), normals = normals)
        MeshModel.validateOrThrow(model)
        return MeshResource.createWithMeshModel(model = model, name = name)
    }
}

internal enum class PhoneFxPhase { LIVE, DISMISSING, ANSWERED }

/** 每帧交给 [MatrixPhoneFx] 的话筒快照（全部为 Stage 坐标）。 */
internal class PhoneFxVisual(
    val phase: PhoneFxPhase,
    val center: P3,
    val ex: P3,
    val ey: P3,
    val ez: P3,
    /** 自浮现起的秒数（凝聚动画）。 */
    val liveAge: Float,
    /** 自开始离场（取消或接通）起的秒数。 */
    val outAge: Float,
    /** 0..1：话筒在空间里的存在感（供周围落雨避让）。 */
    val presence: Float,
    val ringEnvelope: Float,
    val ringPhase: Float,
    val earApproach: Float,
    val cordSocket: P3,
    val cordSwayX: Float,
    val cordSwayZ: Float,
    val floorY: Float,
) {
    /** 旋涡汇点：听筒杯内侧（用户「被带走」的入口）。 */
    val sink: P3 get() = center + ey * 0.052f + ez * 0.012f
}
