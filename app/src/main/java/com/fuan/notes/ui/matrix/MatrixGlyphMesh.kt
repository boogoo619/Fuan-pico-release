package com.fuan.notes.ui.matrix

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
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
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * 动态「每字一个方片」合批网格（房间稀疏池、空中特效池、悬空笔记共用）。
 *
 * - 缓冲 0：位置（float3 × 4 顶点 = 48 字节/方片）
 * - 缓冲 1：纹理坐标（float2）+ 线性顶点颜色（ubyte4 归一化）= 48 字节/方片
 *
 * 支持稀疏增量清理与部分上传（[upload] 传入本帧有效方片数）：
 * 追踪最近 3 次上传的高水位以兼容底层跨进程多缓冲共享内存，未使用槽位坍缩为原点零面积退化三角形，
 * 既避免传输整块空闲尾部，又让 GPU 顶点阶段直接丢弃空闲图元。
 */
class GlyphMesh(name: String, val quads: Int, bounds: BoundingBox, staticPositions: FloatArray? = null) {
    val mesh: MeshResource
    val positions: ByteBuffer = direct(if (staticPositions == null) quads * 4 * POS_STRIDE else 0)
    val attributes: ByteBuffer = direct(quads * 4 * ATTR_STRIDE)
    private val dynamicPositions = staticPositions == null
    private val historyHigh = IntArray(3)
    private var uploadTick = 0

    init {
        require(quads > 0)
        val pos = if (staticPositions != null) direct(quads * 4 * POS_STRIDE).also { b ->
            for (f in staticPositions) b.putFloat(f)
            b.rewind()
        } else positions
        val idx = direct(quads * 6 * 4).also { b ->
            for (q in 0 until quads) {
                val v = q * 4
                b.putInt(v); b.putInt(v + 1); b.putInt(v + 2)
                b.putInt(v); b.putInt(v + 2); b.putInt(v + 3)
            }
            b.rewind()
        }
        val builder = RawMeshDescriptorBuilder()
            .streamLayout(RawMeshStreamLayout(0, 0, POS_STRIDE))
            .streamLayout(RawMeshStreamLayout(1, 0, ATTR_STRIDE))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3, false, 0, 0))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.UV0, MeshVertexAttributeType.FLOAT2, false, 0, 1))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR, MeshVertexAttributeType.UBYTE4, true, 8, 1))
            .vertexCount(quads * 4)
            .indexCount(quads * 6)
            .indexType(MeshIndexSizeType.UNSIGNED_INT)
            .isDynamic(true)
            .boundingBox(bounds)
            .addSubMesh(0, quads * 6, 0, "glyphs", PrimitiveType.TRIANGLES)
        val descriptor = builder.build()
        val raw = RawMesh.create(descriptor)
        raw.populateVertexBuffer(0) { dst -> pos.rewind(); dst.put(pos); true }
        raw.populateVertexBuffer(1) { dst -> attributes.rewind(); dst.put(attributes); true }
        raw.populateIndicesBuffer { dst -> idx.rewind(); dst.put(idx); true }
        mesh = MeshResource.createWithRawMesh(raw, name)
        builder.close()
        descriptor.close()
    }

    /** 将 [activeQuads] 之后直到历史高水位的残留槽位清零，确保多缓冲共享内存中无陈旧图元。后台线程可调。 */
    fun clearTail(activeQuads: Int): Int {
        val clamped = activeQuads.coerceIn(0, quads)
        val high = max(clamped, max(historyHigh[0], max(historyHigh[1], historyHigh[2])))
        if (dynamicPositions) {
            positions.limit(positions.capacity())
            for (q in clamped until high) {
                val base = q * 48
                for (b in 0 until 48 step 4) positions.putFloat(base + b, 0f)
            }
        }
        attributes.limit(attributes.capacity())
        for (q in clamped until high) {
            val base = q * 48
            for (v in 0 until 4) {
                val o = base + v * 12
                attributes.putFloat(o, 0f)
                attributes.putFloat(o + 4, 0f)
                attributes.putInt(o + 8, 0)
            }
        }
        return high
    }

    /** 把算好的缓冲拷给引擎（主线程调用）。仅拷贝至有效高水位 [uploadQuads]。 */
    fun upload(activeQuads: Int = quads, clearedTo: Int = quads) {
        val count = max(activeQuads, clearedTo).coerceIn(0, quads)
        historyHigh[uploadTick % 3] = activeQuads.coerceIn(0, quads)
        uploadTick++
        if (count == 0) return
        val bytes = count * 48
        if (dynamicPositions) {
            mesh.updateRawMeshVertexBuffer(0) { dst ->
                positions.position(0); positions.limit(bytes)
                dst.position(0); dst.put(positions)
                positions.limit(positions.capacity())
                true
            }
        }
        mesh.updateRawMeshVertexBuffer(1) { dst ->
            attributes.position(0); attributes.limit(bytes)
            dst.position(0); dst.put(attributes)
            attributes.limit(attributes.capacity())
            true
        }
    }

    companion object {
        const val POS_STRIDE = 12
        const val ATTR_STRIDE = 12

        fun direct(bytes: Int): ByteBuffer = ByteBuffer.allocateDirect(max(bytes, 4)).order(ByteOrder.nativeOrder())

        fun bounds(min: P3, max: P3): BoundingBox {
            val c = (min + max) * 0.5f
            val h = (max - min) * 0.5f
            return BoundingBox(Vector3(c.x, c.y, c.z), Vector3(h.x + 0.05f, h.y + 0.05f, h.z + 0.05f))
        }

        /** 房间表面荧光字符材质：加法混合 + 背面剔除 + 深度测试（不写深度，靠黑色房间本体遮挡）。 */
        fun roomPhosphorMaterial(texture: TextureResource): UnlitMaterial = UnlitMaterial.create(BlendingMode.ADD).apply {
            setBaseColorTexture(texture)
            setBaseColor(Color4(1f, 1f, 1f, 1f))
            setCullingMode(MaterialCullingMode.BACK)
            setDepthTest(true)
            setDepthWrite(false)
            setApplyToneMapping(false)
        }

        /** 空中雨丝、代码之手与冲击波材质：加法混合 + 双面可见 + 深度测试（被前景真实家具遮挡）。 */
        fun fxAdditiveMaterial(texture: TextureResource): UnlitMaterial = UnlitMaterial.create(BlendingMode.ADD).apply {
            setBaseColorTexture(texture)
            setBaseColor(Color4(1f, 1f, 1f, 1f))
            setCullingMode(MaterialCullingMode.NONE)
            setDepthTest(true)
            setDepthWrite(false)
            setApplyToneMapping(false)
        }

        /** 悬空记忆残响锐利纯绿材质：透明混合 + 深度测试（被前景真实家具遮挡）+ 不写深度，笔画实心锐利、不被后方墙面雨光穿透糊化。 */
        fun crispEchoMaterial(texture: TextureResource): UnlitMaterial = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setBaseColorTexture(texture)
            setBaseColor(Color4(1f, 1f, 1f, 1f))
            setCullingMode(MaterialCullingMode.NONE)
            setDepthTest(true)
            setDepthWrite(false)
            setApplyToneMapping(false)
        }

        /** 纯黑的房间遮挡本体：不透明写深度，保证纯黑背景与近处家具遮挡远处墙面代码。 */
        fun blackMaterial(): UnlitMaterial = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(0f, 0f, 0f, 1f))
            setCullingMode(MaterialCullingMode.NONE)
            setApplyToneMapping(false)
        }
    }
}

/** 写一个顶点的纹理坐标与颜色。 */
internal fun ByteBuffer.putAttr(u: Float, v: Float, rgba: Int) {
    putFloat(u); putFloat(v); putInt(rgba)
}

/** 写一个方片四个角的顶点位置与属性（CCW 绕序：左下、右下、右上、左上，法线 = right × up）。 */
internal fun writeQuad(
    positions: ByteBuffer,
    attrs: ByteBuffer,
    cx: Float, cy: Float, cz: Float,
    rx: Float, ry: Float, rz: Float,
    ux: Float, uy: Float, uz: Float,
    uv: FloatArray, uvOffset: Int,
    rgba: Int,
) {
    positions.putFloat(cx - rx - ux); positions.putFloat(cy - ry - uy); positions.putFloat(cz - rz - uz)
    positions.putFloat(cx + rx - ux); positions.putFloat(cy + ry - uy); positions.putFloat(cz + rz - uz)
    positions.putFloat(cx + rx + ux); positions.putFloat(cy + ry + uy); positions.putFloat(cz + rz + uz)
    positions.putFloat(cx - rx + ux); positions.putFloat(cy - ry + uy); positions.putFloat(cz - rz + uz)
    attrs.putAttr(uv[uvOffset], uv[uvOffset + 1], rgba)
    attrs.putAttr(uv[uvOffset + 2], uv[uvOffset + 3], rgba)
    attrs.putAttr(uv[uvOffset + 4], uv[uvOffset + 5], rgba)
    attrs.putAttr(uv[uvOffset + 6], uv[uvOffset + 7], rgba)
}

/**
 * 计算严格正交面向用户双眼的球面广告牌（Spherical Eye-Facing Billboard）局部右轴 r 与上轴 u：
 * - 法线 f = normalize(eye - p) 始终直指用户眼睛；
 * - 右轴 r = normalize(UP × f) 保持字符水平不歪头（正上方/正下方 90° 极点平滑退化为 +X）；
 * - 上轴 u = f × r = (+fy*rz, fz*rx - fx*rz, -fy*rx)，严格满足 r·f = 0、u·f = 0、r×u = +f，
 *   彻底解决仰视或俯视雨滴/手部字符时法线翻反导致字符压扁成纸片的问题。
 * @param out 长度 >= 6 的数组，依次写入 [rx, ry(0), rz, ux, uy, uz]；距离过近返回 false。
 */
internal fun computeEyeBillboardAxes(
    px: Float, py: Float, pz: Float,
    eyeX: Float, eyeY: Float, eyeZ: Float,
    out: FloatArray,
): Boolean {
    var fx = eyeX - px
    var fy = eyeY - py
    var fz = eyeZ - pz
    val fl = sqrt(fx * fx + fy * fy + fz * fz)
    if (fl < 1e-4f) return false
    fx /= fl; fy /= fl; fz /= fl

    var rx = fz
    var rz = -fx
    val rl = sqrt(rx * rx + rz * rz)
    if (rl < 1e-4f) {
        rx = 1f; rz = 0f
    } else {
        rx /= rl; rz /= rl
    }
    // u = f × r (注意 r.y == 0)
    val ux = fy * rz
    val uy = fz * rx - fx * rz
    val uz = -fy * rx
    out[0] = rx; out[1] = 0f; out[2] = rz
    out[3] = ux; out[4] = uy; out[5] = uz
    return true
}

/** 直接向顶点缓冲写入一个严格正对双眼的球面广告牌方片。 */
internal fun writeEyeBillboardQuad(
    positions: ByteBuffer,
    attrs: ByteBuffer,
    cx: Float, cy: Float, cz: Float,
    halfW: Float, halfH: Float,
    eyeX: Float, eyeY: Float, eyeZ: Float,
    uv: FloatArray, uvOffset: Int,
    rgba: Int,
): Boolean {
    var fx = eyeX - cx
    var fy = eyeY - cy
    var fz = eyeZ - cz
    val fl = sqrt(fx * fx + fy * fy + fz * fz)
    if (fl < 1e-4f) return false
    fx /= fl; fy /= fl; fz /= fl

    var rx = fz
    var rz = -fx
    val rl = sqrt(rx * rx + rz * rz)
    if (rl < 1e-4f) {
        rx = 1f; rz = 0f
    } else {
        rx /= rl; rz /= rl
    }
    val ux = fy * rz
    val uy = fz * rx - fx * rz
    val uz = -fy * rx

    writeQuad(
        positions, attrs,
        cx, cy, cz,
        rx * halfW, 0f, rz * halfW,
        ux * halfH, uy * halfH, uz * halfH,
        uv, uvOffset, rgba,
    )
    return true
}

/**
 * 顶点颜色（线性空间）打包成 ubyte4（小端机器低字节为 R）。
 */
internal object GlyphColor {
    private val LITTLE = ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN

    fun pack(r: Float, g: Float, b: Float, a: Float = 1f): Int {
        val cr = (r.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        val cg = (g.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        val cb = (b.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        val ca = (a.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        return if (LITTLE) cr or (cg shl 8) or (cb shl 16) or (ca shl 24)
        else (cr shl 24) or (cg shl 16) or (cb shl 8) or ca
    }

    private fun lin(srgb: Float) = srgb.coerceIn(0f, 1f).toDouble().pow(2.2).toFloat()

    /**
     * 32 档荧光颜色查表（配合双层荧光图集使用，图集自身已预烘焙绿晕与白芯）：
     * - 0：纯黑
     * - 1..27：翡翠绿尾迹亮度阶梯（搭配尾迹字 0..61）
     * - 28..29：过曝白热雨滴头（搭配白芯字 64..125）
     * - 30..31：声呐波前 / 子弹时间冰青白高能态（青白偏移，极具视觉冲击力）
     */
    val LEVELS: IntArray = IntArray(32) { level ->
        when (level) {
            0 -> 0
            31 -> pack(lin(0.82f), lin(1.0f), lin(0.98f))
            30 -> pack(lin(0.56f), lin(0.98f), lin(0.92f))
            29 -> pack(lin(0.94f), lin(1.0f), lin(0.95f))
            28 -> pack(lin(0.68f), lin(1.0f), lin(0.76f))
            else -> {
                val b = (level / 27f).toDouble().pow(1.25).toFloat()
                pack(lin(0.16f * b), lin(b), lin(0.36f * b))
            }
        }
    }

    val BLACK = 0

    fun level(lum: Float, head: Boolean, cyanShift: Float = 0f): Int {
        if (lum <= 0.015f) return 0
        if (cyanShift > 0.55f && lum > 0.45f) return if (lum > 0.78f) 31 else 30
        if (head && lum > 0.72f) return 29
        if (head && lum > 0.42f) return 28
        return min(27, max(1, (lum * 27f + 0.5f).toInt()))
    }

    /** 特效连续线性色（代码之手、冲击波光环）：[cyan] 0..1 从矩阵翠绿平滑推向电光青白。 */
    fun fx(lum: Float, cyan: Float = 0f): Int {
        val l = lum.coerceIn(0f, 1f)
        if (l <= 0.005f) return 0
        val c = cyan.coerceIn(0f, 1f)
        val r = (0.14f + 0.78f * c) * l
        val g = l
        val b = (0.34f + 0.64f * c) * l
        return pack(lin(r), lin(g), lin(b))
    }

    /** 空中笔记的颜色：亮度 0…1 的绿，[white] 0…1 往白热高光混。 */
    fun text(lum: Float, white: Float = 0f): Int {
        val l = lum.coerceIn(0f, 1f)
        val w = white.coerceIn(0f, 1f)
        val r = 0.12f * l; val g = l; val b = 0.34f * l
        return pack(lin(r + (l - r) * w * 0.92f), lin(g), lin(b + (l - b) * w * 0.92f), l.coerceAtLeast(0.02f))
    }

    /** 锐利纯正矩阵绿（配合 TRANSPARENT 字模）：常态 0 白雾泛青，笔画实心翠绿；仅在解码扫过或触碰爆炸瞬间混入高光 [flash]。 */
    fun pureMatrixGreen(lum: Float, flash: Float = 0f): Int {
        val l = lum.coerceIn(0f, 1f)
        if (l <= 0.005f) return 0
        val w = flash.coerceIn(0f, 1f)
        val r = 0.07f + 0.85f * w
        val g = 1.0f
        val b = 0.22f + 0.70f * w
        return pack(lin(r), lin(g), lin(b), l)
    }
}

/**
 * 预烘焙双层 CRT 荧光字形图集（512 × 1024，严格的 2 次幂尺寸以获得干净的多级渐远 Mipmap）：
 * - 8 列 × 16 行（共 128 格，每格 64 × 64 px）
 * - 格 0..61（上半区）：翡翠绿柔和荧光尾迹字（宽柔光外晕 + 翠绿亮芯）
 * - 格 62：[CELL_SOFT_HALO] 高斯柔光晕点（冲击波与掌心光雾）
 * - 格 63：[CELL_HOT_CORE] 白热星芒光核（指尖光点与火花）
 * - 格 64..125（下半区）：过曝白热雨滴头 / 代码之手专用字（宽青绿外晕 + 纯白高对比笔锋）
 * - 格 126：[CELL_SHOCK_RING] 冲击波环弧亮斑
 * - 格 127：[CELL_AURA] 超柔大光晕
 */
object MatrixRoomAtlas {
    const val COLUMNS = 8
    const val ROWS = 16
    const val GLYPHS = 62
    /** 最多混入多少个来自当前笔记的真实字符（其余槽位保留经典半角片假名与数字，约 6 : 4 混编）。 */
    const val MAX_NOTE_GLYPHS = 38
    const val TOTAL_CELLS = COLUMNS * ROWS
    const val HEAD_OFFSET = 64
    const val CELL_SOFT_HALO = 62
    const val CELL_HOT_CORE = 63
    const val CELL_SHOCK_RING = 126
    const val CELL_AURA = 127
    /** 128 px 单格（1024 × 2048 严格二次幂图集），近看手部与近景雨滴中的笔记汉字笔画锐利清晰。 */
    private const val CELL = 128

    private val KATAKANA_POOL: List<String> = run {
        val items = ArrayList<String>()
        "ｱｲｳｴｵｶｷｸｹｺｻｼｽｾｿﾀﾁﾂﾃﾄﾅﾆﾇﾈﾉﾊﾋﾌﾍﾎﾏﾐﾑﾒﾓﾔﾕﾖﾗﾘﾙﾚﾛﾜﾝ".forEach { items += it.toString() }
        "0123456789".forEach { items += it.toString() }
        "Z*M<>+=?".forEach { items += it.toString() }
        items
    }

    val glyphs: List<String> = composeGlyphList(emptyList())

    fun composeGlyphList(noteChars: List<String>): List<String> {
        val out = ArrayList<String>(GLYPHS)
        out.addAll(noteChars.take(MAX_NOTE_GLYPHS))
        var k = 0
        while (out.size < GLYPHS) {
            out += KATAKANA_POOL[k % KATAKANA_POOL.size]
            k++
        }
        return out
    }

    /** 首帧超轻量占位黑图（< 0.1 ms），避免主线程实例化 [MatrixScene] 时阻塞 UI，随即由后台编织好的笔记图集热替换。 */
    fun placeholderBitmap(): Bitmap = Bitmap.createBitmap(32, 64, Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.BLACK)
    }

    fun bitmap(noteChars: List<String> = emptyList()): Bitmap {
        val activeGlyphs = composeGlyphList(noteChars)
        val noteCount = min(noteChars.size, MAX_NOTE_GLYPHS)
        val w = COLUMNS * CELL
        val h = ROWS * CELL

        // 先在 1/4 分辨率画布上用原生 Skia C++ 圆角双层宽笔触绘制柔光底，再双线性放大 4×（零 Kotlin 像素循环、零 setShadowLayer，Debug 真机 < 30ms）
        val glowBmp = Bitmap.createBitmap(w / 4, h / 4, Bitmap.Config.ARGB_8888)
        val glowCanvas = Canvas(glowBmp)
        glowCanvas.drawColor(Color.BLACK)
        glowCanvas.scale(0.25f, 0.25f)

        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.BLACK)

        val boldMono = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        val cjkBold = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        val outerHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(76, 28, 232, 92)
            textAlign = Paint.Align.CENTER
            strokeWidth = CELL * 0.20f
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            style = Paint.Style.FILL_AND_STROKE
        }
        val innerHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(165, 56, 252, 128)
            textAlign = Paint.Align.CENTER
            strokeWidth = CELL * 0.10f
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            style = Paint.Style.FILL_AND_STROKE
        }
        val tailCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(198, 255, 215)
            textAlign = Paint.Align.CENTER
            strokeWidth = CELL * 0.012f
            style = Paint.Style.FILL_AND_STROKE
        }
        val headCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            strokeWidth = CELL * 0.018f
            style = Paint.Style.FILL_AND_STROKE
        }

        fun drawGlyphPass(target: Canvas, cellIndex: Int, text: String, isNoteChar: Boolean, mirror: Boolean, paint: Paint, margin: Float) {
            val cx = (cellIndex % COLUMNS) * CELL + CELL / 2f
            val cy = (cellIndex / COLUMNS) * CELL + CELL / 2f
            val cp = text.codePointAt(0)
            val isCjk = cp >= 0x2E80
            paint.typeface = if (isCjk) cjkBold else boldMono
            paint.textSize = CELL * (if (isCjk) 0.58f else 0.66f)
            target.save()
            target.clipRect(cx - CELL / 2f + margin, cy - CELL / 2f + margin, cx + CELL / 2f - margin, cy + CELL / 2f - margin)
            target.translate(cx, cy)
            if (!isNoteChar && mirror) target.scale(-1f, 1f)
            val baselineY = CELL * (if (isCjk) 0.22f else 0.24f)
            target.drawText(text, 0f, baselineY, paint)
            target.restore()
        }

        activeGlyphs.forEachIndexed { i, g ->
            val isNote = i < noteCount
            val mirror = i % 2 == 1
            outerHaloPaint.color = Color.argb(72, 24, 225, 86)
            innerHaloPaint.color = Color.argb(150, 42, 245, 108)
            drawGlyphPass(glowCanvas, i, g, isNote, mirror, outerHaloPaint, margin = 10f)
            drawGlyphPass(glowCanvas, i, g, isNote, mirror, innerHaloPaint, margin = 10f)

            outerHaloPaint.color = Color.argb(96, 48, 255, 132)
            innerHaloPaint.color = Color.argb(195, 92, 255, 164)
            drawGlyphPass(glowCanvas, HEAD_OFFSET + i, g, isNote, mirror, outerHaloPaint, margin = 10f)
            drawGlyphPass(glowCanvas, HEAD_OFFSET + i, g, isNote, mirror, innerHaloPaint, margin = 10f)
        }
        canvas.drawBitmap(glowBmp, null, android.graphics.Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        glowBmp.recycle()

        activeGlyphs.forEachIndexed { i, g ->
            val isNote = i < noteCount
            val mirror = i % 2 == 1
            drawGlyphPass(canvas, i, g, isNote, mirror, tailCorePaint, margin = 7f)
            drawGlyphPass(canvas, HEAD_OFFSET + i, g, isNote, mirror, headCorePaint, margin = 7f)
        }

        // 程序化粒子光斑（62, 63, 126, 127）：直接用原生 Skia RadialGradient C++ 渲染，耗时 < 0.2ms
        drawRadialCell(
            canvas, CELL_SOFT_HALO,
            intArrayOf(Color.rgb(210, 255, 224), Color.rgb(42, 220, 102), Color.BLACK),
            floatArrayOf(0f, 0.48f, 1f),
        )
        drawRadialCell(
            canvas, CELL_HOT_CORE,
            intArrayOf(Color.WHITE, Color.rgb(160, 255, 210), Color.rgb(28, 170, 88), Color.BLACK),
            floatArrayOf(0f, 0.24f, 0.58f, 1f),
        )
        drawRadialCell(
            canvas, CELL_SHOCK_RING,
            intArrayOf(Color.rgb(30, 120, 75), Color.rgb(215, 255, 240), Color.rgb(40, 210, 120), Color.BLACK),
            floatArrayOf(0f, 0.58f, 0.78f, 1f),
        )
        drawRadialCell(
            canvas, CELL_AURA,
            intArrayOf(Color.rgb(120, 245, 165), Color.rgb(26, 145, 68), Color.BLACK),
            floatArrayOf(0f, 0.52f, 1f),
        )
        return bmp
    }

    private fun drawRadialCell(canvas: Canvas, cellIndex: Int, colors: IntArray, stops: FloatArray) {
        val cx = (cellIndex % COLUMNS) * CELL + CELL / 2f
        val cy = (cellIndex / COLUMNS) * CELL + CELL / 2f
        val r = CELL * 0.45f
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(cx, cy, r, colors, stops, Shader.TileMode.CLAMP)
        }
        canvas.drawCircle(cx, cy, r, p)
    }

    /** 每个格子的 4 角纹理坐标（左下、右下、右上、左上），[TOTAL_CELLS] × 8 个 float。PICO v = 0 为图片底边。 */
    val uv: FloatArray = FloatArray(TOTAL_CELLS * 8).also { out ->
        val invU = 1f / COLUMNS
        val invV = 1f / ROWS
        for (g in 0 until TOTAL_CELLS) {
            val u0 = (g % COLUMNS) * invU
            val u1 = u0 + invU
            val vTop = 1f - (g / COLUMNS) * invV
            val vBottom = vTop - invV
            val o = g * 8
            out[o] = u0; out[o + 1] = vBottom
            out[o + 2] = u1; out[o + 3] = vBottom
            out[o + 4] = u1; out[o + 5] = vTop
            out[o + 6] = u0; out[o + 7] = vTop
        }
    }
}
