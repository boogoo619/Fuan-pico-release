package com.fuan.notes.ui.starfield

import android.graphics.Bitmap
import com.fuan.notes.core.starfield.StarFieldFront
import com.fuan.notes.core.starfield.StarFieldLook
import com.fuan.notes.core.starfield.StarLinkAvoidance
import com.fuan.notes.core.starfield.V3
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshIndexSizeType
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.MeshVertexAttribute
import com.pico.spatial.core.ecs.resource.MeshVertexAttributeType
import com.pico.spatial.core.ecs.resource.PrimitiveType
import com.pico.spatial.core.ecs.resource.RawMesh
import com.pico.spatial.core.ecs.resource.RawMeshDescriptorBuilder
import com.pico.spatial.core.ecs.resource.RawMeshStreamAttribute
import com.pico.spatial.core.ecs.resource.RawMeshStreamLayout
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * 记忆星域的光学形状图集（4 × 2 格，每格 256 px）：
 * 锐利光核、细分星芒、低密度辉光、断续选中轨迹、注视光圈、菲涅尔亮边与柔光丝。
 *
 * 保持对外签名（[Cell]、[bitmap]、[material]、[uv]、[folderColors]、[pack]、[StarDynMesh]、[StarQuadBatch]）
 * 与 `WindowGuideLight.kt` 完全兼容。
 */
object StarFieldAtlas {
    const val COLUMNS = 4
    const val ROWS = 2
    const val CELL = 256

    enum class Cell(val index: Int) {
        /** 柔和天文点光源（双指数衰减，彻底淘汰硬圆盘）。 */
        DOT(0),
        /** 白热核心 + 纤细 4 芒光学衍射星芒。 */
        CORE(1),
        /** 广角双指数柔和大气辉光。 */
        HALO(2),
        /** 选中光环 / 卡片细环（极细高清锐环）。 */
        RING(3),
        /** 悬停 / 注视光圈（四象限轻弧精致环）。 */
        GAZE(4),
        /** 光球：白热中心晕。 */
        ORB_CORE(5),
        /** 光球：平滑菲涅尔外发光边环。 */
        ORB_RIM(6),
        /** 弯曲光丝的截面：抗锯齿横向高斯（u 沿线、v 横向）。 */
        LINE(7),
    }

    private fun smooth(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }

    fun shape(cell: Cell, u: Float, v: Float): Float {
        val r = sqrt(u * u + v * v)
        return when (cell) {
            Cell.DOT -> {
                val core = 1.18f * exp(-(r / 0.21f).pow(2))
                val shoulder = 0.20f * exp(-(r / 0.48f).pow(2))
                min(1f, (core + shoulder) * (1f - smooth(0.78f, 0.98f, r)))
            }
            Cell.CORE -> {
                val center = 0.46f * exp(-(r / 0.082f).pow(2))
                // 不等长的衍射芒，根部比末端宽。
                val spikeH = exp(-abs(v) / (0.014f + 0.035f * exp(-abs(u) * 10f))) * exp(-abs(u) * 2.4f)
                val spikeV = exp(-abs(u) / (0.016f + 0.04f * exp(-abs(v) * 10f))) * exp(-abs(v) * 4f)
                min(1f, (center + max(spikeH, spikeV)) * (1f - smooth(0.84f, 1f, r)))
            }
            Cell.HALO -> {
                val inner = 0.34f * exp(-(r / 0.34f).pow(2))
                val outer = 0.20f * exp(-(r / 0.62f).pow(2))
                (inner + outer) * (1f - smooth(0.80f, 1f, r))
            }
            Cell.RING -> {
                val angle = atan2(v, u)
                val arc = smooth(0.18f, 0.62f, cos(angle * 3f + 0.35f))
                exp(-((r - 0.84f) / 0.028f).pow(2)) * arc * (1f - smooth(0.92f, 1f, r))
            }
            Cell.GAZE -> {
                val ring = exp(-((r - 0.78f) / 0.032f).pow(2))
                val theta = atan2(v, u)
                val arcBoost = 0.62f + 0.38f * cos(theta * 4f).coerceIn(-1f, 1f).let { (it + 1f) * 0.5f }
                ring * arcBoost * (1f - smooth(0.90f, 1f, r))
            }
            Cell.ORB_CORE -> exp(-(r / 0.34f).pow(2)) * (1f - smooth(0.92f, 1f, r))
            Cell.ORB_RIM -> {
                // 左上月牙与对侧弱反光，让近景晶球在暗处也有薄透的轮廓。
                val side = (v - u) * 0.8f
                val edge = exp(-((r - 0.86f) / 0.036f).pow(2))
                val crescent = exp(-((r - 0.78f) / 0.12f).pow(2)) * side.coerceIn(0f, 1f).pow(4)
                (edge * (0.32f + 0.60f * side * side) + crescent * 0.58f) * (1f - smooth(0.94f, 1f, r))
            }
            Cell.LINE -> exp(-(v / 0.24f).pow(2)) * (1f - smooth(0.72f, 1f, abs(v)))
        }
    }

    /** 白色形状，按 sRGB 编码写进位图（格子四周留 3 px 黑边防 mipmap 串格）。 */
    fun bitmap(): Bitmap {
        val w = COLUMNS * CELL
        val h = ROWS * CELL
        val pixels = IntArray(w * h)
        for (cell in Cell.entries) {
            val cx = (cell.index % COLUMNS) * CELL
            val cy = (cell.index / COLUMNS) * CELL
            for (y in 0 until CELL) for (x in 0 until CELL) {
                if (x < 3 || y < 3 || x >= CELL - 3 || y >= CELL - 3) continue
                val u = ((x + 0.5f) / CELL) * 2 - 1
                val v = ((y + 0.5f) / CELL) * 2 - 1
                val s = shape(cell, u * 1.04f, v * 1.04f).coerceIn(0f, 1f)
                val e = (s.toDouble().pow(1 / 2.2) * 255 + 0.5).toInt().coerceIn(0, 255)
                pixels[(cy + y) * w + cx + x] = (0xFF shl 24) or (e shl 16) or (e shl 8) or e
            }
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    /** 格子在图集里的纹理坐标范围（u0, v0, u1, v1）。PICO 的 v = 0 是图片底边。 */
    fun uv(cell: Cell): FloatArray {
        val col = cell.index % COLUMNS
        val row = cell.index / COLUMNS
        val pad = 2f / (COLUMNS * CELL)
        val padV = 2f / (ROWS * CELL)
        val u0 = col.toFloat() / COLUMNS + pad
        val u1 = (col + 1).toFloat() / COLUMNS - pad
        val vTop = 1f - row.toFloat() / ROWS - padV
        val vBottom = 1f - (row + 1).toFloat() / ROWS + padV
        return floatArrayOf(u0, vBottom, u1, vTop)
    }

    fun material(texture: TextureResource): UnlitMaterial = UnlitMaterial.create(BlendingMode.ADD).apply {
        setBaseColorTexture(texture)
        setBaseColor(Color4(1f, 1f, 1f, 1f))
        setCullingMode(MaterialCullingMode.NONE)
        setApplyToneMapping(false)
        setDepthWrite(false)
    }

    /** 文件夹色（线性）：9 色，下标同 [StarFieldLook.colorIndices]。 */
    val folderColors: List<V3> = StarFieldLook.palette.map { StarFieldLook.linear(it) }

    /** 线性 RGBA（0…1）打包成 ubyte4（内存顺序 R、G、B、A）。 */
    fun pack(r: Float, g: Float, b: Float, a: Float = 1f): Int {
        fun c(x: Float) = (x.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        return if (ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN) c(r) or (c(g) shl 8) or (c(b) shl 16) or (c(a) shl 24)
        else (c(r) shl 24) or (c(g) shl 16) or (c(b) shl 8) or c(a)
    }
}

/**
 * 动态网格（SDK 6.2+ `RawMesh`）：缓冲 0 是位置（float3），缓冲 1 是纹理坐标（float2）+ 顶点颜色（ubyte4）。
 */
class StarDynMesh(name: String, val vertexCount: Int, indices: IntArray, extent: Float) {
    val mesh: MeshResource
    private val pos: ByteBuffer = ByteBuffer.allocateDirect(max(vertexCount * 12, 4)).order(ByteOrder.nativeOrder())
    private val attr: ByteBuffer = ByteBuffer.allocateDirect(max(vertexCount * 12, 4)).order(ByteOrder.nativeOrder())

    init {
        require(vertexCount > 0 && indices.isNotEmpty())
        val idx = ByteBuffer.allocateDirect(indices.size * 4).order(ByteOrder.nativeOrder()).also { b -> indices.forEach { b.putInt(it) }; b.rewind() }
        val builder = RawMeshDescriptorBuilder()
            .streamLayout(RawMeshStreamLayout(0, 0, 12))
            .streamLayout(RawMeshStreamLayout(1, 0, 12))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3, false, 0, 0))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.UV0, MeshVertexAttributeType.FLOAT2, false, 0, 1))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR, MeshVertexAttributeType.UBYTE4, true, 8, 1))
            .vertexCount(vertexCount)
            .indexCount(indices.size)
            .indexType(MeshIndexSizeType.UNSIGNED_INT)
            .isDynamic(true)
            .boundingBox(BoundingBox(Vector3(0f, 0f, 0f), Vector3(extent, extent, extent)))
            .addSubMesh(0, indices.size, 0, name, PrimitiveType.TRIANGLES)
        val descriptor = builder.build()
        val raw = RawMesh.create(descriptor)
        raw.populateVertexBuffer(0) { dst -> pos.rewind(); dst.put(pos); true }
        raw.populateVertexBuffer(1) { dst -> attr.rewind(); dst.put(attr); true }
        raw.populateIndicesBuffer { dst -> idx.rewind(); dst.put(idx); true }
        mesh = MeshResource.createWithRawMesh(raw, name)
        builder.close()
        descriptor.close()
    }

    fun vertex(i: Int, x: Float, y: Float, z: Float, u: Float, v: Float, rgba: Int) {
        val o = i * 12
        pos.putFloat(o, x); pos.putFloat(o + 4, y); pos.putFloat(o + 8, z)
        attr.putFloat(o, u); attr.putFloat(o + 4, v); attr.putInt(o + 8, rgba)
    }

    fun color(i: Int, rgba: Int) { attr.putInt(i * 12 + 8, rgba) }

    fun upload() {
        mesh.updateRawMeshVertexBuffer(0) { dst -> pos.rewind(); dst.put(pos); true }
        uploadAttributes()
    }

    fun uploadAttributes() {
        mesh.updateRawMeshVertexBuffer(1) { dst -> attr.rewind(); dst.put(attr); true }
    }

    companion object {
        fun quadIndices(quads: Int) = IntArray(quads * 6).also { a ->
            for (q in 0 until quads) {
                val v = q * 4
                val o = q * 6
                a[o] = v; a[o + 1] = v + 1; a[o + 2] = v + 2; a[o + 3] = v; a[o + 4] = v + 2; a[o + 5] = v + 3
            }
        }
    }
}

/**
 * 一批朝向眼睛的发光面片：每个面片中心、半边长、格子、颜色。
 */
class StarQuadBatch(name: String, val capacity: Int, extent: Float) {
    val mesh = StarDynMesh(name, capacity * 4, StarDynMesh.quadIndices(capacity), extent)
    private val uvs = StarFieldAtlas.Cell.entries.associateWith { StarFieldAtlas.uv(it) }

    fun quad(q: Int, c: V3, half: Float, cell: StarFieldAtlas.Cell, rgba: Int, eye: V3) {
        val f = (eye - c).let { if (it.lengthSquared() < 1e-10f) V3(0f, 0f, 1f) else it.normalized() }
        var right = V3.UP.cross(f)
        if (right.lengthSquared() < 1e-8f) right = V3(1f, 0f, 0f)
        right = right.normalized()
        val up = f.cross(right)
        val r = right * half
        val u = up * half
        val t = uvs.getValue(cell)
        val v = q * 4
        val p0 = c - r - u; val p1 = c + r - u; val p2 = c + r + u; val p3 = c - r + u
        mesh.vertex(v, p0.x, p0.y, p0.z, t[0], t[1], rgba)
        mesh.vertex(v + 1, p1.x, p1.y, p1.z, t[2], t[1], rgba)
        mesh.vertex(v + 2, p2.x, p2.y, p2.z, t[2], t[3], rgba)
        mesh.vertex(v + 3, p3.x, p3.y, p3.z, t[0], t[3], rgba)
    }

    fun hide(q: Int) {
        val v = q * 4
        for (k in 0 until 4) mesh.vertex(v + k, 0f, 0f, 0f, 0f, 0f, 0)
    }

    fun upload() = mesh.upload()
}

/**
 * 3D 二次贝塞尔弧形流光连线批次：每条连线 20 段相机视向自适应 Ribbon，两端平滑淡出，支持头显避让、近眼柔隐、颜色渐变与生长截断。
 */
class StarCurvedLinkBatch(name: String, val maxLinks: Int, extent: Float, val segments: Int = SEGMENTS) {
    val capacity = max(1, maxLinks * segments)
    val mesh = StarDynMesh(name, capacity * 4, StarDynMesh.quadIndices(capacity), extent)
    private val lineUv = StarFieldAtlas.uv(StarFieldAtlas.Cell.LINE)
    private var usedQuads = 0

    fun clear() {
        if (usedQuads == 0) return
        for (q in 0 until usedQuads) hideQuad(q)
        usedQuads = 0
        mesh.upload()
    }

    /** 写入一条弧线并推进内部游标，最后调用 [commit] 上传。 */
    fun beginWrite() {
        nextQuad = 0
    }

    private var nextQuad = 0

    fun addArc(
        from: V3,
        to: V3,
        cFrom: V3,
        cTo: V3,
        brightness: Float,
        halfWidth: Float,
        eye: V3,
        grow: Float = 1f,
        fadeAt: Float = 1f,
        avoidRadius: Float = 0f,
        fadeInner: Float = 0f,
        fadeOuter: Float = 0f,
    ) {
        if (grow <= 0.002f || brightness <= 0.001f) return
        val chord = to - from
        val len = chord.length()
        if (len < 1e-4f) return
        val ctrl = if (avoidRadius > 0f) StarLinkAvoidance.controlPoint(from, to, eye, avoidRadius) else controlPoint(from, to)
        val applyEyeFade = fadeOuter > fadeInner
        val cu = (lineUv[0] + lineUv[2]) * 0.5f
        val v0 = lineUv[1]
        val v1 = lineUv[3]

        for (s in 0 until segments) {
            if (nextQuad >= capacity) break
            val t0 = s.toFloat() / segments
            val t1 = (s + 1).toFloat() / segments
            val e0 = min(t0, grow)
            val e1 = min(t1, grow)
            if (e1 <= e0 + 1e-4f) continue

            val p0 = bezier(from, ctrl, to, e0)
            val p1 = bezier(from, ctrl, to, e1)
            var k0 = brightness * endFade(e0, fadeAt)
            var k1 = brightness * endFade(e1, fadeAt)
            if (applyEyeFade) {
                k0 *= StarLinkAvoidance.eyeFade(p0, eye, fadeInner, fadeOuter)
                k1 *= StarLinkAvoidance.eyeFade(p1, eye, fadeInner, fadeOuter)
            }
            if (k0 < 0.002f && k1 < 0.002f) continue

            val tanDir = (p1 - p0).let { if (it.lengthSquared() > 1e-10f) it.normalized() else chord / len }
            val mid = (p0 + p1) * 0.5f
            val toEye = (eye - mid).let { if (it.lengthSquared() > 1e-8f) it.normalized() else V3(0f, 0f, 1f) }
            var side = tanDir.cross(toEye)
            if (side.lengthSquared() < 1e-8f) side = tanDir.cross(V3.UP)
            if (side.lengthSquared() < 1e-8f) side = V3(1f, 0f, 0f)
            side = side.normalized()

            val w0 = side * (halfWidth * endTaper(e0, fadeAt))
            val w1 = side * (halfWidth * endTaper(e1, fadeAt))
            val col0 = cFrom + (cTo - cFrom) * e0
            val col1 = cFrom + (cTo - cFrom) * e1
            val rgba0 = StarFieldAtlas.pack(col0.x * k0, col0.y * k0, col0.z * k0)
            val rgba1 = StarFieldAtlas.pack(col1.x * k1, col1.y * k1, col1.z * k1)

            val q = nextQuad++
            val base = q * 4
            val a = p0 - w0
            val b = p1 - w1
            val c = p1 + w1
            val d = p0 + w0
            mesh.vertex(base, a.x, a.y, a.z, cu, v0, rgba0)
            mesh.vertex(base + 1, b.x, b.y, b.z, cu, v0, rgba1)
            mesh.vertex(base + 2, c.x, c.y, c.z, cu, v1, rgba1)
            mesh.vertex(base + 3, d.x, d.y, d.z, cu, v1, rgba0)
        }
    }

    fun commit() {
        for (q in nextQuad until usedQuads) hideQuad(q)
        usedQuads = nextQuad
        mesh.upload()
    }

    private fun hideQuad(q: Int) {
        val base = q * 4
        for (k in 0 until 4) mesh.vertex(base + k, 0f, 0f, 0f, 0f, 0f, 0)
    }

    companion object {
        const val SEGMENTS = 20

        fun controlPoint(from: V3, to: V3): V3 = StarLinkAvoidance.baseControlPoint(from, to)

        fun bezier(p0: V3, p1: V3, p2: V3, t: Float): V3 = StarLinkAvoidance.bezier(p0, p1, p2, t)

        private fun endFade(t: Float, fadeAt: Float = 1f): Float {
            val lo = (t / 0.08f).coerceIn(0f, 1f)
            val span = if (fadeAt < 0.999f) max(0.25f, fadeAt * 0.45f) else 0.08f
            val hi = ((fadeAt - t) / span).coerceIn(0f, 1f)
            return lo * hi
        }

        private fun endTaper(t: Float, fadeAt: Float = 1f): Float {
            val lo = (0.35f + 0.65f * (t / 0.1f).coerceIn(0f, 1f))
            val hi = if (fadeAt < 0.999f) {
                0.20f + 0.80f * ((fadeAt - t) / max(0.25f, fadeAt * 0.5f)).coerceIn(0f, 1f)
            } else {
                0.35f + 0.65f * ((1f - t) / 0.1f).coerceIn(0f, 1f)
            }
            return min(lo, hi)
        }
    }
}

/**
 * 视向对齐的曲面流星尾迹批次：沿着 [StarFieldFront.meteorArc] 回溯最近 0.26 s 采样，
 * 白色头部顺滑锥化渐隐至半透明银蓝尾迹。
 */
class StarMeteorBatch(name: String, val maxMeteors: Int, extent: Float, val segments: Int = 14) {
    val capacity = max(1, maxMeteors * segments)
    val mesh = StarDynMesh(name, capacity * 4, StarDynMesh.quadIndices(capacity), extent)
    private val lineUv = StarFieldAtlas.uv(StarFieldAtlas.Cell.LINE)
    private var usedQuads = 0
    private var nextQuad = 0

    fun beginWrite() {
        nextQuad = 0
    }

    fun clear() {
        if (usedQuads == 0) return
        for (q in 0 until usedQuads) hideQuad(q)
        usedQuads = 0
        mesh.upload()
    }

    fun addTrail(
        from: V3,
        to: V3,
        head: V3,
        tTail: Float,
        tHead: Float,
        returning: Boolean,
        tailStrength: Float,
        tint: V3,
        headHalfWidth: Float,
        eye: V3,
    ) {
        if (tailStrength <= 0.002f || tHead <= tTail + 1e-4f) return
        val pts = Array(segments + 1) { s ->
            val u = s.toFloat() / segments
            val t = tTail + (tHead - tTail) * u
            StarFieldFront.meteorArc(from, to, head, t, returning)
        }
        val tailColor = V3(
            0.56f * 0.72f + tint.x * 0.28f,
            0.76f * 0.72f + tint.y * 0.28f,
            1.00f * 0.72f + tint.z * 0.28f,
        )
        val headColor = V3(0.94f, 0.98f, 1f)
        val cu = (lineUv[0] + lineUv[2]) * 0.5f
        val v0 = lineUv[1]
        val v1 = lineUv[3]

        fun taper(u: Float): Float = 0.08f + 0.92f * u.pow(1.25f)
        fun fade(u: Float): Float {
            val tipFade = if (u > 0.94f) 1f - ((u - 0.94f) / 0.06f) * 0.35f else 1f
            return tailStrength * u.pow(1.65f) * tipFade
        }
        fun colorAt(u: Float): V3 {
            val k = u.pow(1.5f)
            return tailColor + (headColor - tailColor) * k
        }

        for (s in 0 until segments) {
            if (nextQuad >= capacity) break
            val p0 = pts[s]
            val p1 = pts[s + 1]
            val seg = p1 - p0
            if (seg.lengthSquared() < 1e-9f) continue
            val tanDir = seg.normalized()
            val mid = (p0 + p1) * 0.5f
            val toEye = (eye - mid).let { if (it.lengthSquared() > 1e-8f) it.normalized() else V3(0f, 0f, 1f) }
            var side = tanDir.cross(toEye)
            if (side.lengthSquared() < 1e-8f) side = tanDir.cross(V3.UP)
            if (side.lengthSquared() < 1e-8f) side = V3(1f, 0f, 0f)
            side = side.normalized()

            val u0 = s.toFloat() / segments
            val u1 = (s + 1).toFloat() / segments
            val w0 = side * (headHalfWidth * taper(u0))
            val w1 = side * (headHalfWidth * taper(u1))
            val k0 = fade(u0)
            val k1 = fade(u1)
            val c0 = colorAt(u0)
            val c1 = colorAt(u1)
            val rgba0 = StarFieldAtlas.pack(c0.x * k0, c0.y * k0, c0.z * k0)
            val rgba1 = StarFieldAtlas.pack(c1.x * k1, c1.y * k1, c1.z * k1)

            val q = nextQuad++
            val base = q * 4
            val a = p0 - w0
            val b = p1 - w1
            val c = p1 + w1
            val d = p0 + w0
            mesh.vertex(base, a.x, a.y, a.z, cu, v0, rgba0)
            mesh.vertex(base + 1, b.x, b.y, b.z, cu, v0, rgba1)
            mesh.vertex(base + 2, c.x, c.y, c.z, cu, v1, rgba1)
            mesh.vertex(base + 3, d.x, d.y, d.z, cu, v1, rgba0)
        }
    }

    fun commit() {
        for (q in nextQuad until usedQuads) hideQuad(q)
        usedQuads = nextQuad
        mesh.upload()
    }

    private fun hideQuad(q: Int) {
        val base = q * 4
        for (k in 0 until 4) mesh.vertex(base + k, 0f, 0f, 0f, 0f, 0f, 0)
    }

    companion object {
        const val TRAIL_WINDOW_SEC = 0.26f
    }
}
