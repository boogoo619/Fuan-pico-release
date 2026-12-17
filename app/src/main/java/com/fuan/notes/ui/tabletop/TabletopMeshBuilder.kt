package com.fuan.notes.ui.tabletop

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import com.fuan.notes.core.canvas.CanvasColors
import com.fuan.notes.core.canvas.CanvasContrast
import com.fuan.notes.core.canvas.CanvasDoc
import com.fuan.notes.core.canvas.CanvasGeometry
import com.fuan.notes.core.canvas.CanvasNode
import com.fuan.notes.core.canvas.CanvasPoint
import com.fuan.notes.core.canvas.CanvasTone
import com.fuan.notes.core.canvas.CanvasUse
import com.fuan.notes.core.canvas.TabletopMath
import com.fuan.notes.core.canvas.TabletopPresetModel
import com.fuan.notes.core.canvas.TabletopStroke
import com.fuan.notes.core.canvas.TabletopStrokeKind
import com.fuan.notes.core.canvas.TabletopView
import com.fuan.notes.core.canvas.tabletopElevation
import com.fuan.notes.core.canvas.tabletopVisibleEdges
import com.fuan.notes.ui.theme.FuanColors
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshIndexSizeType
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.MeshVertexAttribute
import com.pico.spatial.core.ecs.resource.MeshVertexAttributeType
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.ecs.resource.PrimitiveType
import com.pico.spatial.core.ecs.resource.RawMesh
import com.pico.spatial.core.ecs.resource.RawMeshDescriptorBuilder
import com.pico.spatial.core.ecs.resource.RawMeshStreamAttribute
import com.pico.spatial.core.ecs.resource.RawMeshStreamLayout
import com.pico.spatial.core.ecs.resource.TextureColorSpace
import com.pico.spatial.core.ecs.resource.TextureCreateOption
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 桌面沙盘全局共享三维网格与材质持有者（SPEC §6.2，pitfalls #17 / #19 / #20）：
 *
 * - 全部跨实体共享的 `MeshResource`、`TextureResource` 与 `Material` 均调用 `.toGlobal()`，
 *   防止 `Entity.destroy(true)` 误释放共享资源；
 * - 退出时调用 [dispose] 手动关闭全部自有资源。
 */
class TabletopMeshResources {

    private var disposed = false

    /** 1 m × 1 m 水平卡片面片（XZ 平面，法线 `+Y`，`v = 0` 在近端 `+Z` 底边，`v = 1` 在远端 `-Z` 顶边）。 */
    val cardQuadFlat: MeshResource = TabletopMeshBuilder.buildUnitQuadFlat().apply { toGlobal() }

    /** 1 m × 1 m 立牌卡片面片（XY 平面，法线 `+Z`，`v = 0` 在 `-Y` 底边，`v = 1` 在 `+Y` 顶边）。 */
    val cardQuadUpright: MeshResource = TabletopMeshBuilder.buildUnitQuadUpright().apply { toGlobal() }

    /** 悬空落地垂线（单位高度 1 m 圆柱，Y 轴 `[0, 1]` 底部对齐原点，按 `elevation` 缩放 Y）。 */
    val dropLineMesh: MeshResource = TabletopMeshBuilder.buildUnitDropLine().apply { toGlobal() }

    /** 悬空投影桌面圆点（XZ 平面圆盘，半径 `0.008 m`）。 */
    val floorDotMesh: MeshResource = TabletopMeshBuilder.buildDiscMesh(0.008f, 20, "tabletop.floorDot").apply { toGlobal() }

    /** 垂直升降 `↑↓` 手柄三维指示器（双锥 + 中心柱）。 */
    val elevationHandleMesh: MeshResource = TabletopMeshBuilder.buildElevationHandleMesh().apply { toGlobal() }

    /** 模型右上前角 3D 缩放手柄三维指示器（对称双锥 + 中心球）。 */
    val scaleHandleMesh: MeshResource = TabletopMeshBuilder.buildScaleHandleMesh().apply { toGlobal() }

    /** 贴地圆弧旋转手柄（XZ 平面圆弧环 + 刻度箭头）。 */
    val yawArcMesh: MeshResource = TabletopMeshBuilder.buildYawArcMesh().apply { toGlobal() }

    /** AI 3D 模型占位发光底座（半透明八角台座，底部 `Y = 0`）。 */
    val aiPlinthMesh: MeshResource = TabletopMeshBuilder.buildAiPlinthMesh().apply { toGlobal() }

    /** AI 3D 模型占位悬浮晶簇（底座上方八面体水晶）。 */
    val aiCrystalMesh: MeshResource = TabletopMeshBuilder.buildAiCrystalMesh().apply { toGlobal() }

    /** 内置 7 种预设几何/棋子模型（底部均精确落在 `Y = 0`）。 */
    val presetMeshes: Map<TabletopPresetModel, MeshResource> = TabletopPresetModel.entries.associateWith { preset ->
        TabletopMeshBuilder.buildPresetModelMesh(preset).apply { toGlobal() }
    }

    /** 2 × 2 纯白纹理，供顶点着色的 `RawMesh` 合并网格使用。 */
    val whitePixelTexture: TextureResource = run {
        val bmp = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        try {
            TextureResource.create(
                bmp,
                TextureCreateOption().apply { colorSpace = TextureColorSpace.SRGB },
            ).apply { toGlobal() }
        } finally {
            bmp.recycle()
        }
    }

    /** 32 × 32 抗锯齿纯白圆点纹理，配合顶点色实现随画布变换的动态地面点阵。 */
    val dotCircleTexture: TextureResource = run {
        val size = 32
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            }
            canvas.drawCircle(size * 0.5f, size * 0.5f, size * 0.42f, paint)
            TextureResource.create(
                bmp,
                TextureCreateOption().apply { colorSpace = TextureColorSpace.SRGB },
            ).apply { toGlobal() }
        } finally {
            bmp.recycle()
        }
    }

    /** 地面动态点阵共用的顶点色圆点材质。 */
    val dotGridMaterial: UnlitMaterial = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
        setBaseColorTexture(dotCircleTexture)
        setBaseColor(Color4(1f, 1f, 1f, 1f))
        setCullingMode(MaterialCullingMode.NONE)
        setDepthTest(true)
        setDepthWrite(false)
        setApplyToneMapping(false)
        toGlobal()
    }

    /** 地面笔迹、连线与分组框共用的顶点色无光照材质。 */
    val vertexColorMaterial: UnlitMaterial = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
        setBaseColorTexture(whitePixelTexture)
        setBaseColor(Color4(1f, 1f, 1f, 1f))
        setCullingMode(MaterialCullingMode.NONE)
        setDepthTest(true)
        setDepthWrite(false)
        setApplyToneMapping(false)
        toGlobal()
    }

    /** 悬空落地垂线与投影圆点材质。 */
    val dropLineMaterial: UnlitMaterial = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
        setBaseColor(Color4(0.65f, 0.80f, 1.0f, 0.78f))
        setCullingMode(MaterialCullingMode.NONE)
        setDepthTest(true)
        setDepthWrite(false)
        setApplyToneMapping(false)
        toGlobal()
    }

    /** 手柄默认态材质。 */
    val handleMaterial: UnlitMaterial = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
        setBaseColor(Color4(0.24f, 0.58f, 1.0f, 0.90f))
        setCullingMode(MaterialCullingMode.NONE)
        setDepthTest(true)
        setDepthWrite(false)
        setApplyToneMapping(false)
        toGlobal()
    }

    /** 手柄激活/选中态材质。 */
    val handleActiveMaterial: UnlitMaterial = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
        setBaseColor(Color4(0.45f, 0.86f, 1.0f, 1.0f))
        setCullingMode(MaterialCullingMode.NONE)
        setDepthTest(true)
        setDepthWrite(false)
        setApplyToneMapping(false)
        toGlobal()
    }

    /** 3D 缩放手柄默认态材质（青绿色，与升降/旋转蓝手柄区分）。 */
    val scaleHandleMaterial: UnlitMaterial = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
        setBaseColor(Color4(0.18f, 0.82f, 0.72f, 0.92f))
        setCullingMode(MaterialCullingMode.NONE)
        setDepthTest(true)
        setDepthWrite(false)
        setApplyToneMapping(false)
        toGlobal()
    }

    /** 3D 缩放手柄激活/拖拽态材质。 */
    val scaleHandleActiveMaterial: UnlitMaterial = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
        setBaseColor(Color4(0.42f, 0.96f, 0.86f, 1.0f))
        setCullingMode(MaterialCullingMode.NONE)
        setDepthTest(true)
        setDepthWrite(false)
        setApplyToneMapping(false)
        toGlobal()
    }

    /** AI 占位底座半透明材质。 */
    val aiPlinthMaterial: PhysicallyBasedMaterial = PhysicallyBasedMaterial.create(BlendingMode.TRANSPARENT).apply {
        setBaseColor(Color4(0.26f, 0.76f, 0.92f, 1f))
        setEmissiveColor(Color4(0.08f, 0.34f, 0.45f, 1f))
        setMetallic(0.15f)
        setRoughness(0.25f)
        setOpacity(0.55f)
        setDepthWrite(false)
        toGlobal()
    }

    /** AI 占位悬浮晶簇材质。 */
    val aiCrystalMaterial: PhysicallyBasedMaterial = PhysicallyBasedMaterial.create(BlendingMode.TRANSPARENT).apply {
        setBaseColor(Color4(0.52f, 0.86f, 1.0f, 1f))
        setEmissiveColor(Color4(0.18f, 0.46f, 0.65f, 1f))
        setMetallic(0.25f)
        setRoughness(0.18f)
        setOpacity(0.84f)
        setDepthWrite(false)
        toGlobal()
    }

    private val presetMaterialLock = Any()
    private val presetMaterials = HashMap<Int, PhysicallyBasedMaterial>()

    /** 获取预设模型着色材质（按预设色 + 基调缓存并 `.toGlobal()`）。 */
    fun presetMaterial(
        colorIntent: String?,
        preset: TabletopPresetModel,
        tone: CanvasTone,
    ): PhysicallyBasedMaterial {
        val intent = colorIntent ?: preset.defaultColor
        val argb = CanvasContrast.displayColor(intent, CanvasUse.GRAPHIC, tone)
            ?: CanvasColors.rgb(preset.defaultColor)?.argb
            ?: 0xFF6BA6FF.toInt()
        synchronized(presetMaterialLock) {
            presetMaterials[argb]?.let { return it }
            val c = TabletopMeshBuilder.argbToColor4(argb)
            val mat = PhysicallyBasedMaterial.create(BlendingMode.OPAQUE).apply {
                setBaseColor(c)
                setMetallic(0.10f)
                setRoughness(0.36f)
                toGlobal()
            }
            presetMaterials[argb] = mat
            return mat
        }
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        runCatching { cardQuadFlat.close() }
        runCatching { cardQuadUpright.close() }
        runCatching { dropLineMesh.close() }
        runCatching { floorDotMesh.close() }
        runCatching { elevationHandleMesh.close() }
        runCatching { scaleHandleMesh.close() }
        runCatching { yawArcMesh.close() }
        runCatching { aiPlinthMesh.close() }
        runCatching { aiCrystalMesh.close() }
        presetMeshes.values.forEach { runCatching { it.close() } }
        runCatching { vertexColorMaterial.close() }
        runCatching { dotGridMaterial.close() }
        runCatching { dropLineMaterial.close() }
        runCatching { handleMaterial.close() }
        runCatching { handleActiveMaterial.close() }
        runCatching { scaleHandleMaterial.close() }
        runCatching { scaleHandleActiveMaterial.close() }
        runCatching { aiPlinthMaterial.close() }
        runCatching { aiCrystalMaterial.close() }
        synchronized(presetMaterialLock) {
            presetMaterials.values.forEach { runCatching { it.close() } }
            presetMaterials.clear()
        }
        runCatching { dotCircleTexture.close() }
        runCatching { whitePixelTexture.close() }
    }
}

/**
 * 桌面沙盘几何体与合并网格构建器（SPEC §6.2, §6.3）。
 */
object TabletopMeshBuilder {

    private const val COLOR_ACCENT_BLUE = FuanColors.PRIMARY_ACTION_ARGB

    // —— 卡片材质工厂 ——

    /** 创建静息卡片 / 标牌使用的双面无光照贴图材质。 */
    fun createCardMaterial(
        texture: TextureResource,
        blendingMode: BlendingMode = BlendingMode.TRANSPARENT,
        depthWrite: Boolean = false,
        opacityThreshold: Float = 0f,
    ): UnlitMaterial = UnlitMaterial.create(blendingMode).apply {
        setBaseColorTexture(texture)
        setBaseColor(Color4(1f, 1f, 1f, 1f))
        setCullingMode(MaterialCullingMode.NONE)
        setDepthTest(true)
        setDepthWrite(depthWrite)
        if (opacityThreshold > 0f) setOpacityThreshold(opacityThreshold)
        setApplyToneMapping(false)
    }

    // —— 单位卡片面片（严格校验 UV：`v = 0` 对应位图底边，`v = 1` 对应位图顶边） ——

    fun buildUnitQuadFlat(): MeshResource {
        val positions = listOf(
            Vector3(-0.5f, 0f, +0.5f),
            Vector3(+0.5f, 0f, +0.5f),
            Vector3(+0.5f, 0f, -0.5f),
            Vector3(-0.5f, 0f, -0.5f),
        )
        val normals = List(4) { Vector3(0f, 1f, 0f) }
        val uvs = listOf(
            Vector2(0f, 0f),
            Vector2(1f, 0f),
            Vector2(1f, 1f),
            Vector2(0f, 1f),
        )
        val indices = listOf(0, 1, 2, 0, 2, 3)
        val model = MeshModel(positions = positions, triangleIndices = indices, normals = normals, uv0 = uvs)
        MeshModel.validateOrThrow(model)
        return MeshResource.createWithMeshModel(model = model, name = "tabletop.cardQuadFlat")
    }

    fun buildUnitQuadUpright(): MeshResource {
        val positions = listOf(
            Vector3(-0.5f, -0.5f, 0f),
            Vector3(+0.5f, -0.5f, 0f),
            Vector3(+0.5f, +0.5f, 0f),
            Vector3(-0.5f, +0.5f, 0f),
        )
        val normals = List(4) { Vector3(0f, 0f, 1f) }
        val uvs = listOf(
            Vector2(0f, 0f),
            Vector2(1f, 0f),
            Vector2(1f, 1f),
            Vector2(0f, 1f),
        )
        val indices = listOf(0, 1, 2, 0, 2, 3)
        val model = MeshModel(positions = positions, triangleIndices = indices, normals = normals, uv0 = uvs)
        MeshModel.validateOrThrow(model)
        return MeshResource.createWithMeshModel(model = model, name = "tabletop.cardQuadUpright")
    }

    // —— 升降手柄、垂线、投影点、旋转圆弧手柄 ——

    fun buildUnitDropLine(): MeshResource {
        val b = MeshBuilder()
        appendCylinder(b, radius = 0.0012f, yBottom = 0f, yTop = 1f, segments = 8)
        return b.toMeshResource("tabletop.dropLine")
    }

    fun buildDiscMesh(radius: Float, segments: Int, name: String): MeshResource {
        val b = MeshBuilder()
        val n = Vector3(0f, 1f, 0f)
        val c = b.addVertex(Vector3(0f, 0f, 0f), n)
        val ring = IntArray(segments) { i ->
            val a = (2.0 * PI * i / segments).toFloat()
            b.addVertex(Vector3(radius * cos(a), 0f, radius * sin(a)), n)
        }
        for (i in 0 until segments) {
            val next = (i + 1) % segments
            b.addTriangle(c, ring[next], ring[i])
        }
        return b.toMeshResource(name)
    }

    fun buildElevationHandleMesh(): MeshResource {
        val b = MeshBuilder()
        // 中心竖柱 + 上下双锥箭头（高度约 0.056 m）
        appendCylinder(b, radius = 0.0045f, yBottom = -0.012f, yTop = 0.012f, segments = 12)
        appendCone(b, radius = 0.013f, yBase = 0.012f, yTip = 0.030f, segments = 14)
        appendCone(b, radius = 0.013f, yBase = -0.012f, yTip = -0.030f, segments = 14)
        return b.toMeshResource("tabletop.elevationHandle")
    }

    fun buildScaleHandleMesh(): MeshResource {
        val b = MeshBuilder()
        // 中心球 + 细柱 + 上下双向圆锥（便于整体旋转后沿斜对角指向）
        appendSphere(b, centerY = 0f, radius = 0.0085f, rings = 10, segments = 14)
        appendCylinder(b, radius = 0.0040f, yBottom = -0.014f, yTop = 0.014f, segments = 12)
        appendCone(b, radius = 0.0115f, yBase = 0.014f, yTip = 0.029f, segments = 14)
        appendCone(b, radius = 0.0115f, yBase = -0.014f, yTip = -0.029f, segments = 14)
        return b.toMeshResource("tabletop.scaleHandle")
    }

    fun buildYawArcMesh(
        innerRadius: Float = 0.090f,
        outerRadius: Float = 0.105f,
        segments: Int = 40,
    ): MeshResource {
        val b = MeshBuilder()
        val n = Vector3(0f, 1f, 0f)
        // 270° 圆弧（以 +Z 为正前方 0°，覆盖 -135° .. +135°）
        val startRad = (-135.0 * PI / 180.0).toFloat()
        val sweepRad = (270.0 * PI / 180.0).toFloat()
        val inner = IntArray(segments + 1)
        val outer = IntArray(segments + 1)
        for (i in 0..segments) {
            val a = startRad + sweepRad * (i.toFloat() / segments)
            val x = sin(a)
            val z = cos(a)
            inner[i] = b.addVertex(Vector3(innerRadius * x, 0f, innerRadius * z), n)
            outer[i] = b.addVertex(Vector3(outerRadius * x, 0f, outerRadius * z), n)
        }
        for (i in 0 until segments) {
            b.addTriangle(inner[i], outer[i], outer[i + 1])
            b.addTriangle(inner[i], outer[i + 1], inner[i + 1])
        }
        // 正前方 +Z 小箭头指示当前朝向
        val tip = b.addVertex(Vector3(0f, 0f, outerRadius + 0.016f), n)
        val bl = b.addVertex(Vector3(-0.010f, 0f, outerRadius - 0.001f), n)
        val br = b.addVertex(Vector3(+0.010f, 0f, outerRadius - 0.001f), n)
        b.addTriangle(bl, tip, br)
        return b.toMeshResource("tabletop.yawArc")
    }

    // —— AI 占位台座与晶簇 ——

    fun buildAiPlinthMesh(): MeshResource {
        val b = MeshBuilder()
        appendCylinder(b, radius = 0.068f, yBottom = 0f, yTop = 0.014f, segments = 8)
        appendCylinder(b, radius = 0.054f, yBottom = 0.014f, yTop = 0.022f, segments = 8)
        return b.toMeshResource("tabletop.aiPlinth")
    }

    fun buildAiCrystalMesh(): MeshResource {
        val b = MeshBuilder()
        val midY = 0.080f
        val halfH = 0.046f
        val r = 0.036f
        val top = Vector3(0f, midY + halfH, 0f)
        val bot = Vector3(0f, midY - halfH, 0f)
        val eq = Array(4) { i ->
            val a = (PI * 0.5 * i).toFloat()
            Vector3(r * cos(a), midY, r * sin(a))
        }
        for (i in 0 until 4) {
            val next = (i + 1) % 4
            addFlatTriangle(b, eq[i], top, eq[next])
            addFlatTriangle(b, eq[next], bot, eq[i])
        }
        return b.toMeshResource("tabletop.aiCrystal")
    }

    // —— 内置预设几何与棋子模型（全部底部对齐 Y = 0，无退化三角形） ——

    fun buildPresetModelMesh(preset: TabletopPresetModel): MeshResource {
        val b = MeshBuilder()
        when (preset) {
            TabletopPresetModel.PAWN -> {
                // 经典沙盘棋子轮廓 (y, r)
                val profile = arrayOf(
                    0.000f to 0.044f,
                    0.012f to 0.044f,
                    0.018f to 0.036f,
                    0.026f to 0.034f,
                    0.055f to 0.021f,
                    0.082f to 0.015f,
                    0.088f to 0.024f,
                    0.094f to 0.017f,
                    0.104f to 0.023f,
                    0.116f to 0.024f,
                    0.126f to 0.017f,
                    0.132f to 0.006f,
                )
                appendLathe(b, profile, segments = 24)
            }
            TabletopPresetModel.ROOK -> {
                // 城堡塔楼 + 4 组城垛
                val profile = arrayOf(
                    0.000f to 0.045f,
                    0.014f to 0.045f,
                    0.022f to 0.035f,
                    0.080f to 0.028f,
                    0.090f to 0.036f,
                    0.104f to 0.036f,
                )
                appendLathe(b, profile, segments = 24)
                val turretR = 0.027f
                for (k in 0 until 4) {
                    val a = (k * PI * 0.5).toFloat()
                    val cx = turretR * cos(a)
                    val cz = turretR * sin(a)
                    appendBox(b, cx, 0.113f, cz, 0.018f, 0.018f, 0.018f)
                }
            }
            TabletopPresetModel.CUBE -> {
                appendBox(b, 0f, 0.045f, 0f, 0.090f, 0.090f, 0.090f)
            }
            TabletopPresetModel.CYLINDER -> {
                appendCylinder(b, radius = 0.044f, yBottom = 0f, yTop = 0.112f, segments = 24)
            }
            TabletopPresetModel.CONE -> {
                appendCone(b, radius = 0.050f, yBase = 0f, yTip = 0.124f, segments = 24)
            }
            TabletopPresetModel.SPHERE -> {
                appendSphere(b, centerY = 0.052f, radius = 0.052f, rings = 16, segments = 24)
            }
            TabletopPresetModel.PRISM -> {
                // 三棱柱
                appendCylinder(b, radius = 0.048f, yBottom = 0f, yTop = 0.112f, segments = 3, flatNormals = true)
            }
        }
        return b.toMeshResource("tabletop.preset.${preset.raw}")
    }

    // —— 合并静态网格：Y = 0 贴地笔迹 ——

    /**
     * 将全部 `fuan.strokes`（以及可选的实时草稿笔迹 [liveStroke]）合并为一个 `RawMesh`。
     * 无有效三角面时返回 `null`。
     */
    fun buildGroundStrokesMesh(
        strokes: List<TabletopStroke>,
        view: TabletopView,
        tone: CanvasTone,
        liveStroke: TabletopStroke? = null,
    ): MeshResource? {
        val all = if (liveStroke == null) strokes else strokes + liveStroke
        if (all.isEmpty()) return null

        val acc = RawMeshAccumulator()
        val defaultArgb = CanvasContrast.ink(tone)

        for (stroke in all) {
            if (stroke.points.isEmpty()) continue
            val argb = CanvasContrast.displayColor(stroke.color, CanvasUse.GRAPHIC, tone) ?: defaultArgb
            val rgba = packLinearRgba(argb)
            val widthCanvas = if (stroke.width.isFinite() && stroke.width > 0.0) stroke.width else 4.0
            val halfW = (widthCanvas.toFloat() * TabletopMath.BASE_METERS_PER_UNIT * view.zoom.toFloat() * 0.5f)
                .coerceIn(0.00055f, 0.024f)

            when (stroke.kind) {
                TabletopStrokeKind.FREEHAND -> {
                    val pts = stroke.points.map { (x, y) -> TabletopMath.canvasToWorld(x, y, view) }
                    if (pts.size == 1) {
                        acc.appendDiscXZ(pts[0].first, pts[0].second, max(halfW, 0.0012f), 12, 0f, rgba)
                    } else {
                        acc.appendGroundPolyline(pts, halfW, rgba, closed = false)
                    }
                }
                TabletopStrokeKind.CIRCLE -> {
                    val fitted = TabletopMath.fitCircle(stroke.points)
                    val poly = if (fitted != null) {
                        TabletopMath.circlePolygon(fitted.centerX, fitted.centerY, fitted.radius, segments = 56)
                    } else {
                        stroke.points
                    }
                    val pts = poly.map { (x, y) -> TabletopMath.canvasToWorld(x, y, view) }
                    acc.appendGroundPolyline(pts, halfW, rgba, closed = fitted != null)
                    if (stroke === liveStroke && stroke.points.size == 2 && fitted != null) {
                        val centerW = TabletopMath.canvasToWorld(fitted.centerX, fitted.centerY, view)
                        val edgeW = TabletopMath.canvasToWorld(stroke.points[1].first, stroke.points[1].second, view)
                        acc.appendDiscXZ(centerW.first, centerW.second, max(halfW * 1.4f, 0.0028f), 14, 0f, rgba)
                        val guideRgba = packLinearRgba(withAlpha(argb, 0.45f))
                        acc.appendGroundPolyline(
                            listOf(centerW, edgeW),
                            halfW = max(0.0005f, halfW * 0.42f),
                            rgba = guideRgba,
                            closed = false,
                        )
                    }
                }
                TabletopStrokeKind.ARROW -> {
                    val scale = TabletopMath.BASE_METERS_PER_UNIT * view.zoom
                    val effectiveWidth = if (scale > 0.0) max(widthCanvas, (halfW * 2.0) / scale) else widthCanvas
                    val arrow = TabletopMath.arrowGeometry(stroke.points, effectiveWidth)
                    if (arrow != null) {
                        val shaftPts = arrow.shaft.map { (x, y) -> TabletopMath.canvasToWorld(x, y, view) }
                        acc.appendGroundPolyline(shaftPts, halfW, rgba, closed = false)
                        val tip = TabletopMath.canvasToWorld(arrow.tip.first, arrow.tip.second, view)
                        val left = TabletopMath.canvasToWorld(arrow.headLeft.first, arrow.headLeft.second, view)
                        val right = TabletopMath.canvasToWorld(arrow.headRight.first, arrow.headRight.second, view)
                        acc.appendTriangle(
                            tip.first, 0f, tip.second,
                            left.first, 0f, left.second,
                            right.first, 0f, right.second,
                            rgba,
                        )
                    } else {
                        val pts = stroke.points.map { (x, y) -> TabletopMath.canvasToWorld(x, y, view) }
                        acc.appendGroundPolyline(pts, halfW, rgba, closed = false)
                    }
                }
            }
        }

        return acc.buildOrNull("tabletop.groundStrokes")
    }

    // —— 合并静态网格：3D / 贴地连线 ——

    /**
     * 合并绘制 `doc.tabletopVisibleEdges`，当端点存在悬空高度时，沿曲线平滑插值 `Y`（0 → `elevation`）。
     * 无有效连线时返回 `null`。
     */
    fun buildEdgesMesh(
        doc: CanvasDoc,
        view: TabletopView,
        tone: CanvasTone,
        selectedEdgeId: String? = null,
        elevationOverrides: Map<String, Float> = emptyMap(),
    ): MeshResource? {
        val edges = doc.tabletopVisibleEdges
        if (edges.isEmpty()) return null

        val acc = RawMeshAccumulator()
        val neutralArgb = withAlpha(
            CanvasContrast.ink(tone),
            if (tone == CanvasTone.LIGHT) 0.60f else 0.75f,
        )
        val baseHalfW = (3.5f * TabletopMath.BASE_METERS_PER_UNIT * view.zoom.toFloat() * 0.5f)
            .coerceIn(0.0014f, 0.006f)

        for (edge in edges) {
            val curve = CanvasGeometry.curveFor(edge, doc) ?: continue
            val fromElev = (elevationOverrides[edge.fromNode]
                ?: doc.node(edge.fromNode)?.tabletopElevation?.toFloat()
                ?: 0f).coerceIn(0f, TabletopMath.MAX_ELEVATION_M)
            val toElev = (elevationOverrides[edge.toNode]
                ?: doc.node(edge.toNode)?.tabletopElevation?.toFloat()
                ?: 0f).coerceIn(0f, TabletopMath.MAX_ELEVATION_M)
            val selected = edge.id == selectedEdgeId
            val argb = if (selected) {
                COLOR_ACCENT_BLUE
            } else {
                CanvasContrast.displayColor(edge.color, CanvasUse.GRAPHIC, tone) ?: neutralArgb
            }
            val rgba = packLinearRgba(argb)
            val hw = if (selected) baseHalfW * 1.45f else baseHalfW

            val samples = 24
            val pts3d = ArrayList<Vector3>(samples + 1)
            for (i in 0..samples) {
                val t = i.toDouble() / samples
                val p2 = curve.point(t)
                val (wx, wz) = TabletopMath.canvasToWorld(p2.x, p2.y, view)
                val smoothT = (t * t * (3.0 - 2.0 * t)).toFloat()
                val wy = fromElev + (toElev - fromElev) * smoothT
                pts3d += Vector3(wx, wy, wz)
            }
            acc.appendCrossRibbon3D(pts3d, hw, rgba)

            val headSize = (16f * TabletopMath.BASE_METERS_PER_UNIT * view.zoom.toFloat())
                .coerceIn(0.007f, 0.022f)
            if (edge.endsWithArrow && pts3d.size >= 2) {
                val tip = pts3d.last()
                val prev = findDistinctPrev(pts3d, pts3d.lastIndex)
                if (prev != null) {
                    acc.appendArrowHead3D(tip, prev, headSize, rgba)
                }
            }
            if (edge.startsWithArrow && pts3d.size >= 2) {
                val tip = pts3d.first()
                val next = findDistinctNext(pts3d, 0)
                if (next != null) {
                    acc.appendArrowHead3D(tip, next, headSize, rgba)
                }
            }
        }

        return acc.buildOrNull("tabletop.edges")
    }

    // —— Volume 容器调试外框线（12 条棱线，按实时容器三维物理尺寸贴合最外沿） ——

    fun buildVolumeBoundsWireframeMesh(
        bounds: TabletopMath.VolumeBounds = TabletopMath.VolumeBounds.DEFAULT,
    ): MeshResource {
        val acc = RawMeshAccumulator()
        val inset = 0.0028f
        val hx = (bounds.halfWidthM - inset).coerceAtLeast(0.05f)
        val hy = (bounds.halfHeightM - inset).coerceAtLeast(0.05f)
        val hz = (bounds.halfDepthM - inset).coerceAtLeast(0.05f)

        val frontBottomHalfW = 0.0028f
        val bottomHalfW = 0.0022f
        val frameHalfW = 0.0020f

        val frontBottomColor = packLinearRgba(0xFFFFB020.toInt())
        val bottomColor = packLinearRgba(0xE038D9FF.toInt())
        val frameColor = packLinearRgba(0xA85CE1FF.toInt())

        // 底面 4 条边（y = -hy）：正前沿用醒目橙金色，其余 3 边亮青色
        acc.appendCrossRibbon3D(listOf(Vector3(-hx, -hy, +hz), Vector3(+hx, -hy, +hz)), frontBottomHalfW, frontBottomColor)
        acc.appendCrossRibbon3D(listOf(Vector3(-hx, -hy, -hz), Vector3(+hx, -hy, -hz)), bottomHalfW, bottomColor)
        acc.appendCrossRibbon3D(listOf(Vector3(-hx, -hy, -hz), Vector3(-hx, -hy, +hz)), bottomHalfW, bottomColor)
        acc.appendCrossRibbon3D(listOf(Vector3(+hx, -hy, -hz), Vector3(+hx, -hy, +hz)), bottomHalfW, bottomColor)

        // 顶面 4 条边（y = +hy）
        acc.appendCrossRibbon3D(listOf(Vector3(-hx, +hy, +hz), Vector3(+hx, +hy, +hz)), frameHalfW, frameColor)
        acc.appendCrossRibbon3D(listOf(Vector3(-hx, +hy, -hz), Vector3(+hx, +hy, -hz)), frameHalfW, frameColor)
        acc.appendCrossRibbon3D(listOf(Vector3(-hx, +hy, -hz), Vector3(-hx, +hy, +hz)), frameHalfW, frameColor)
        acc.appendCrossRibbon3D(listOf(Vector3(+hx, +hy, -hz), Vector3(+hx, +hy, +hz)), frameHalfW, frameColor)

        // 4 条竖直立柱
        acc.appendCrossRibbon3D(listOf(Vector3(-hx, -hy, +hz), Vector3(-hx, +hy, +hz)), frameHalfW, frameColor)
        acc.appendCrossRibbon3D(listOf(Vector3(+hx, -hy, +hz), Vector3(+hx, +hy, +hz)), frameHalfW, frameColor)
        acc.appendCrossRibbon3D(listOf(Vector3(-hx, -hy, -hz), Vector3(-hx, +hy, -hz)), frameHalfW, frameColor)
        acc.appendCrossRibbon3D(listOf(Vector3(+hx, -hy, -hz), Vector3(+hx, +hy, -hz)), frameHalfW, frameColor)

        return acc.buildOrNull("tabletop.volumeBoundsWireframe")
            ?: error("Failed to build volume wireframe")
    }

    // —— 合并静态网格：动态地面点阵 ——

    /**
     * 按当前视口 `view`、明暗色调 `tone` 与容器尺寸 `bounds` 合批构建随画布同步缩放/平移的点阵网格。
     * 点阵为空时返回 `null`。
     */
    fun buildGroundDotGridMesh(
        view: TabletopView,
        tone: CanvasTone,
        bounds: TabletopMath.VolumeBounds = TabletopMath.VolumeBounds.DEFAULT,
    ): MeshResource? {
        val layout = TabletopMath.computeDotGrid(view, bounds)
        if (layout.worldPositions.isEmpty()) return null
        val dotArgb = if (tone == CanvasTone.LIGHT) 0x291C1C1C else 0x38FFFFFF
        val rgba = packLinearRgba(dotArgb)
        val half = 0.0024f
        val acc = RawMeshAccumulator()
        for ((wx, wz) in layout.worldPositions) {
            acc.appendQuadXZ(wx - half, wx + half, wz - half, wz + half, y = 0f, rgba = rgba)
        }
        return acc.buildOrNull("tabletop.groundDotGrid")
    }

    // —— 合并静态网格：贴地正交分组框 ——

    /**
     * 合并绘制所有贴地分组框（半透明底板 + 清晰外框线）。无分组时返回 `null`。
     */
    fun buildGroundGroupsMesh(
        groups: List<CanvasNode>,
        view: TabletopView,
        tone: CanvasTone,
        selectedIds: Set<String> = emptySet(),
    ): MeshResource? {
        if (groups.isEmpty()) return null

        val acc = RawMeshAccumulator()
        val defaultLine = withAlpha(CanvasContrast.ink(tone), 0.70f)
        val borderW = (2.5f * TabletopMath.BASE_METERS_PER_UNIT * view.zoom.toFloat())
            .coerceIn(0.0015f, 0.006f)

        for (g in groups) {
            val (x0, z0) = TabletopMath.canvasToWorld(g.x, g.y, view)
            val (x1, z1) = TabletopMath.canvasToWorld(g.x + g.width, g.y + g.height, view)
            val minX = min(x0, x1)
            val maxX = max(x0, x1)
            val minZ = min(z0, z1)
            val maxZ = max(z0, z1)
            if (maxX - minX < 1e-4f || maxZ - minZ < 1e-4f) continue

            val cornerR = (TabletopMath.GROUP_CORNER_RADIUS_CANVAS *
                TabletopMath.BASE_METERS_PER_UNIT *
                view.zoom.toFloat())
                .coerceAtMost(min(maxX - minX, maxZ - minZ) * 0.5f)

            val rawRgb = CanvasColors.rgb(g.color)?.argb ?: CanvasContrast.ink(tone)
            val fillRgba = packLinearRgba(withAlpha(rawRgb, 0.07f))
            val fillLoop = TabletopMath.roundedRectLoop(minX, maxX, minZ, maxZ, cornerR)
            acc.appendPolygonFanXZ(
                loop = fillLoop,
                centerX = (minX + maxX) * 0.5f,
                centerZ = (minZ + maxZ) * 0.5f,
                y = 0f,
                rgba = fillRgba,
            )

            val selected = g.id in selectedIds
            val lineArgb = if (selected) {
                COLOR_ACCENT_BLUE
            } else {
                CanvasContrast.displayColor(g.color, CanvasUse.GRAPHIC, tone) ?: defaultLine
            }
            val lineRgba = packLinearRgba(lineArgb)
            val bw = if (selected) borderW * 1.5f else borderW
            val (outer, inner) = TabletopMath.roundedRectBorderRings(
                minX = minX,
                maxX = maxX,
                minZ = minZ,
                maxZ = maxZ,
                radius = cornerR,
                halfStroke = bw * 0.5f,
            )
            acc.appendClosedRingXZ(outer, inner, y = 0.0003f, rgba = lineRgba)
        }

        return acc.buildOrNull("tabletop.groundGroups")
    }

    // —— 颜色工具 ——

    fun argbToColor4(argb: Int): Color4 {
        val a = ((argb ushr 24) and 0xFF) / 255f
        val r = ((argb ushr 16) and 0xFF) / 255f
        val g = ((argb ushr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        return Color4(srgbToLinear(r), srgbToLinear(g), srgbToLinear(b), a)
    }

    fun packLinearRgba(argb: Int): Int {
        val a = ((argb ushr 24) and 0xFF) / 255f
        val r = srgbToLinear(((argb ushr 16) and 0xFF) / 255f)
        val g = srgbToLinear(((argb ushr 8) and 0xFF) / 255f)
        val b = srgbToLinear((argb and 0xFF) / 255f)
        val cr = (r.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        val cg = (g.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        val cb = (b.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        val ca = (a.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        return if (ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN) {
            cr or (cg shl 8) or (cb shl 16) or (ca shl 24)
        } else {
            (cr shl 24) or (cg shl 16) or (cb shl 8) or ca
        }
    }

    private fun srgbToLinear(c: Float): Float =
        if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()

    private fun withAlpha(argb: Int, alpha: Float): Int {
        val a = (alpha.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        return (a shl 24) or (argb and 0x00FFFFFF)
    }

    private fun findDistinctPrev(pts: List<Vector3>, idx: Int): Vector3? {
        val target = pts[idx]
        for (i in idx - 1 downTo 0) {
            val p = pts[i]
            val dx = target.x - p.x
            val dy = target.y - p.y
            val dz = target.z - p.z
            if (dx * dx + dy * dy + dz * dz > 1e-8f) return p
        }
        return null
    }

    private fun findDistinctNext(pts: List<Vector3>, idx: Int): Vector3? {
        val target = pts[idx]
        for (i in idx + 1 until pts.size) {
            val p = pts[i]
            val dx = p.x - target.x
            val dy = p.y - target.y
            val dz = p.z - target.z
            if (dx * dx + dy * dy + dz * dz > 1e-8f) return p
        }
        return null
    }

    // —— 静态 MeshModel 累加器（严格校验无退化三角形） ——

    private class MeshBuilder {
        private val positions = ArrayList<Vector3>()
        private val normals = ArrayList<Vector3>()
        private val indices = ArrayList<Int>()

        fun addVertex(pos: Vector3, normal: Vector3): Int {
            positions += pos
            normals += normal
            return positions.lastIndex
        }

        fun addTriangle(i0: Int, i1: Int, i2: Int) {
            if (i0 == i1 || i1 == i2 || i0 == i2) return
            val p0 = positions[i0]
            val p1 = positions[i1]
            val p2 = positions[i2]
            if (!isFinite(p0) || !isFinite(p1) || !isFinite(p2)) return
            val ax = p1.x - p0.x; val ay = p1.y - p0.y; val az = p1.z - p0.z
            val bx = p2.x - p0.x; val by = p2.y - p0.y; val bz = p2.z - p0.z
            val cx = ay * bz - az * by
            val cy = az * bx - ax * bz
            val cz = ax * by - ay * bx
            if (cx * cx + cy * cy + cz * cz < 1e-12f) return
            indices += i0
            indices += i1
            indices += i2
        }

        fun toMeshResource(name: String): MeshResource {
            val model = MeshModel(positions = positions, triangleIndices = indices, normals = normals)
            MeshModel.validateOrThrow(model)
            return MeshResource.createWithMeshModel(model = model, name = name)
        }

        private fun isFinite(v: Vector3): Boolean = v.x.isFinite() && v.y.isFinite() && v.z.isFinite()
    }

    private fun addFlatTriangle(b: MeshBuilder, p0: Vector3, p1: Vector3, p2: Vector3) {
        val ax = p1.x - p0.x; val ay = p1.y - p0.y; val az = p1.z - p0.z
        val bx = p2.x - p0.x; val by = p2.y - p0.y; val bz = p2.z - p0.z
        val nx = ay * bz - az * by
        val ny = az * bx - ax * bz
        val nz = ax * by - ay * bx
        val len2 = nx * nx + ny * ny + nz * nz
        if (len2 < 1e-12f) return
        val inv = 1f / sqrt(len2)
        val n = Vector3(nx * inv, ny * inv, nz * inv)
        val i0 = b.addVertex(p0, n)
        val i1 = b.addVertex(p1, n)
        val i2 = b.addVertex(p2, n)
        b.addTriangle(i0, i1, i2)
    }

    private fun appendBox(b: MeshBuilder, cx: Float, cy: Float, cz: Float, sx: Float, sy: Float, sz: Float) {
        val hx = sx * 0.5f; val hy = sy * 0.5f; val hz = sz * 0.5f
        val x0 = cx - hx; val x1 = cx + hx
        val y0 = cy - hy; val y1 = cy + hy
        val z0 = cz - hz; val z1 = cz + hz
        fun face(p0: Vector3, p1: Vector3, p2: Vector3, p3: Vector3, n: Vector3) {
            val i0 = b.addVertex(p0, n)
            val i1 = b.addVertex(p1, n)
            val i2 = b.addVertex(p2, n)
            val i3 = b.addVertex(p3, n)
            b.addTriangle(i0, i1, i2)
            b.addTriangle(i0, i2, i3)
        }
        face(Vector3(x0, y0, z1), Vector3(x1, y0, z1), Vector3(x1, y1, z1), Vector3(x0, y1, z1), Vector3(0f, 0f, 1f))
        face(Vector3(x1, y0, z0), Vector3(x0, y0, z0), Vector3(x0, y1, z0), Vector3(x1, y1, z0), Vector3(0f, 0f, -1f))
        face(Vector3(x1, y0, z1), Vector3(x1, y0, z0), Vector3(x1, y1, z0), Vector3(x1, y1, z1), Vector3(1f, 0f, 0f))
        face(Vector3(x0, y0, z0), Vector3(x0, y0, z1), Vector3(x0, y1, z1), Vector3(x0, y1, z0), Vector3(-1f, 0f, 0f))
        face(Vector3(x0, y1, z1), Vector3(x1, y1, z1), Vector3(x1, y1, z0), Vector3(x0, y1, z0), Vector3(0f, 1f, 0f))
        face(Vector3(x0, y0, z0), Vector3(x1, y0, z0), Vector3(x1, y0, z1), Vector3(x0, y0, z1), Vector3(0f, -1f, 0f))
    }

    private fun appendCylinder(
        b: MeshBuilder,
        radius: Float,
        yBottom: Float,
        yTop: Float,
        segments: Int,
        flatNormals: Boolean = false,
    ) {
        if (flatNormals) {
            for (i in 0 until segments) {
                val a0 = (2.0 * PI * i / segments).toFloat()
                val a1 = (2.0 * PI * (i + 1) / segments).toFloat()
                val p00 = Vector3(radius * cos(a0), yBottom, radius * sin(a0))
                val p10 = Vector3(radius * cos(a1), yBottom, radius * sin(a1))
                val p11 = Vector3(radius * cos(a1), yTop, radius * sin(a1))
                val p01 = Vector3(radius * cos(a0), yTop, radius * sin(a0))
                addFlatTriangle(b, p00, p01, p11)
                addFlatTriangle(b, p00, p11, p10)
            }
        } else {
            val botVerts = IntArray(segments + 1)
            val topVerts = IntArray(segments + 1)
            for (i in 0..segments) {
                val a = (2.0 * PI * i / segments).toFloat()
                val nx = cos(a)
                val nz = sin(a)
                val n = Vector3(nx, 0f, nz)
                botVerts[i] = b.addVertex(Vector3(radius * nx, yBottom, radius * nz), n)
                topVerts[i] = b.addVertex(Vector3(radius * nx, yTop, radius * nz), n)
            }
            for (i in 0 until segments) {
                b.addTriangle(botVerts[i], topVerts[i], topVerts[i + 1])
                b.addTriangle(botVerts[i], topVerts[i + 1], botVerts[i + 1])
            }
        }
        // 底盖与顶盖
        val nBot = Vector3(0f, -1f, 0f)
        val nTop = Vector3(0f, 1f, 0f)
        val cBot = b.addVertex(Vector3(0f, yBottom, 0f), nBot)
        val cTop = b.addVertex(Vector3(0f, yTop, 0f), nTop)
        val capBot = IntArray(segments) { i ->
            val a = (2.0 * PI * i / segments).toFloat()
            b.addVertex(Vector3(radius * cos(a), yBottom, radius * sin(a)), nBot)
        }
        val capTop = IntArray(segments) { i ->
            val a = (2.0 * PI * i / segments).toFloat()
            b.addVertex(Vector3(radius * cos(a), yTop, radius * sin(a)), nTop)
        }
        for (i in 0 until segments) {
            val next = (i + 1) % segments
            b.addTriangle(cBot, capBot[i], capBot[next])
            b.addTriangle(cTop, capTop[next], capTop[i])
        }
    }

    private fun appendCone(
        b: MeshBuilder,
        radius: Float,
        yBase: Float,
        yTip: Float,
        segments: Int,
    ) {
        val dirUp = yTip >= yBase
        val dy = yTip - yBase
        val slope = hypot(radius.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(1e-5f)
        val ny = if (dirUp) radius / slope else -radius / slope
        val nr = abs(dy) / slope

        val baseRing = IntArray(segments + 1)
        for (i in 0..segments) {
            val a = (2.0 * PI * i / segments).toFloat()
            val cx = cos(a); val cz = sin(a)
            baseRing[i] = b.addVertex(
                Vector3(radius * cx, yBase, radius * cz),
                Vector3(cx * nr, ny, cz * nr),
            )
        }
        val apexN = Vector3(0f, if (dirUp) 1f else -1f, 0f)
        val apex = b.addVertex(Vector3(0f, yTip, 0f), apexN)
        for (i in 0 until segments) {
            if (dirUp) {
                b.addTriangle(baseRing[i], apex, baseRing[i + 1])
            } else {
                b.addTriangle(baseRing[i], baseRing[i + 1], apex)
            }
        }
        val capN = Vector3(0f, if (dirUp) -1f else 1f, 0f)
        val cBase = b.addVertex(Vector3(0f, yBase, 0f), capN)
        val capRing = IntArray(segments) { i ->
            val a = (2.0 * PI * i / segments).toFloat()
            b.addVertex(Vector3(radius * cos(a), yBase, radius * sin(a)), capN)
        }
        for (i in 0 until segments) {
            val next = (i + 1) % segments
            if (dirUp) {
                b.addTriangle(cBase, capRing[i], capRing[next])
            } else {
                b.addTriangle(cBase, capRing[next], capRing[i])
            }
        }
    }

    private fun appendSphere(
        b: MeshBuilder,
        centerY: Float,
        radius: Float,
        rings: Int,
        segments: Int,
    ) {
        val southPole = b.addVertex(Vector3(0f, centerY - radius, 0f), Vector3(0f, -1f, 0f))
        val northPole = b.addVertex(Vector3(0f, centerY + radius, 0f), Vector3(0f, 1f, 0f))

        val ringVerts = Array(rings - 1) { r ->
            val phi = (-PI * 0.5 + PI * (r + 1) / rings).toFloat()
            val y = radius * sin(phi)
            val cosP = cos(phi)
            IntArray(segments + 1) { s ->
                val theta = (2.0 * PI * s / segments).toFloat()
                val nx = cosP * cos(theta)
                val ny = sin(phi)
                val nz = cosP * sin(theta)
                b.addVertex(Vector3(radius * nx, centerY + y, radius * nz), Vector3(nx, ny, nz))
            }
        }

        // 南极扇面
        val firstRing = ringVerts.first()
        for (s in 0 until segments) {
            b.addTriangle(southPole, firstRing[s], firstRing[s + 1])
        }
        // 中间带
        for (r in 0 until ringVerts.lastIndex) {
            val row0 = ringVerts[r]
            val row1 = ringVerts[r + 1]
            for (s in 0 until segments) {
                b.addTriangle(row0[s], row1[s], row1[s + 1])
                b.addTriangle(row0[s], row1[s + 1], row0[s + 1])
            }
        }
        // 北极扇面
        val lastRing = ringVerts.last()
        for (s in 0 until segments) {
            b.addTriangle(lastRing[s], northPole, lastRing[s + 1])
        }
    }

    private fun appendLathe(
        b: MeshBuilder,
        profile: Array<Pair<Float, Float>>,
        segments: Int,
    ) {
        val rings = Array(profile.size) { k ->
            val (y, r) = profile[k]
            val prev = profile[max(0, k - 1)]
            val next = profile[min(profile.lastIndex, k + 1)]
            val dy = next.first - prev.first
            val dr = next.second - prev.second
            val nl = hypot(dy.toDouble(), dr.toDouble()).toFloat().coerceAtLeast(1e-5f)
            val nr = dy / nl
            val ny = -dr / nl
            IntArray(segments + 1) { i ->
                val a = (2.0 * PI * i / segments).toFloat()
                val cx = cos(a); val cz = sin(a)
                val n = Vector3(cx * nr, ny, cz * nr)
                b.addVertex(Vector3(r * cx, y, r * cz), n)
            }
        }
        for (k in 0 until profile.lastIndex) {
            val r0 = rings[k]
            val r1 = rings[k + 1]
            for (i in 0 until segments) {
                b.addTriangle(r0[i], r1[i], r1[i + 1])
                b.addTriangle(r0[i], r1[i + 1], r0[i + 1])
            }
        }
        // 底面与顶面封口
        val botY = profile.first().first
        val botR = profile.first().second
        val topY = profile.last().first
        val topR = profile.last().second
        val cBot = b.addVertex(Vector3(0f, botY, 0f), Vector3(0f, -1f, 0f))
        val cTop = b.addVertex(Vector3(0f, topY, 0f), Vector3(0f, 1f, 0f))
        val capBot = IntArray(segments) { i ->
            val a = (2.0 * PI * i / segments).toFloat()
            b.addVertex(Vector3(botR * cos(a), botY, botR * sin(a)), Vector3(0f, -1f, 0f))
        }
        val capTop = IntArray(segments) { i ->
            val a = (2.0 * PI * i / segments).toFloat()
            b.addVertex(Vector3(topR * cos(a), topY, topR * sin(a)), Vector3(0f, 1f, 0f))
        }
        for (i in 0 until segments) {
            val next = (i + 1) % segments
            b.addTriangle(cBot, capBot[i], capBot[next])
            b.addTriangle(cTop, capTop[next], capTop[i])
        }
    }

    // —— 动态/合并 RawMesh 累加器（严格校验无退化三角形与 nativeOrder） ——

    private class RawMeshAccumulator {
        private data class Vertex(
            val x: Float, val y: Float, val z: Float,
            val u: Float, val v: Float, val rgba: Int,
        )

        private val vertices = ArrayList<Vertex>(256)
        private val indices = ArrayList<Int>(512)
        private var minX = Float.POSITIVE_INFINITY
        private var minY = Float.POSITIVE_INFINITY
        private var minZ = Float.POSITIVE_INFINITY
        private var maxX = Float.NEGATIVE_INFINITY
        private var maxY = Float.NEGATIVE_INFINITY
        private var maxZ = Float.NEGATIVE_INFINITY

        fun addVertex(x: Float, y: Float, z: Float, u: Float, v: Float, rgba: Int): Int {
            vertices += Vertex(x, y, z, u, v, rgba)
            if (x.isFinite() && y.isFinite() && z.isFinite()) {
                if (x < minX) minX = x; if (x > maxX) maxX = x
                if (y < minY) minY = y; if (y > maxY) maxY = y
                if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
            }
            return vertices.lastIndex
        }

        fun appendTriangle(
            x0: Float, y0: Float, z0: Float,
            x1: Float, y1: Float, z1: Float,
            x2: Float, y2: Float, z2: Float,
            rgba: Int,
        ) {
            val i0 = addVertex(x0, y0, z0, 0.5f, 0.5f, rgba)
            val i1 = addVertex(x1, y1, z1, 0.5f, 0.5f, rgba)
            val i2 = addVertex(x2, y2, z2, 0.5f, 0.5f, rgba)
            emitTri(i0, i1, i2)
        }

        fun emitTri(i0: Int, i1: Int, i2: Int) {
            if (i0 == i1 || i1 == i2 || i0 == i2) return
            val p0 = vertices[i0]
            val p1 = vertices[i1]
            val p2 = vertices[i2]
            if (!isFinite(p0) || !isFinite(p1) || !isFinite(p2)) return
            val ax = (p1.x - p0.x).toDouble(); val ay = (p1.y - p0.y).toDouble(); val az = (p1.z - p0.z).toDouble()
            val bx = (p2.x - p0.x).toDouble(); val by = (p2.y - p0.y).toDouble(); val bz = (p2.z - p0.z).toDouble()
            val cx = ay * bz - az * by
            val cy = az * bx - ax * bz
            val cz = ax * by - ay * bx
            if (cx * cx + cy * cy + cz * cz < 1e-18) return
            indices += i0
            indices += i1
            indices += i2
        }

        fun appendQuadXZ(minX: Float, maxX: Float, minZ: Float, maxZ: Float, y: Float, rgba: Int) {
            val i0 = addVertex(minX, y, maxZ, 0f, 0f, rgba)
            val i1 = addVertex(maxX, y, maxZ, 1f, 0f, rgba)
            val i2 = addVertex(maxX, y, minZ, 1f, 1f, rgba)
            val i3 = addVertex(minX, y, minZ, 0f, 1f, rgba)
            emitTri(i0, i1, i2)
            emitTri(i0, i2, i3)
        }

        fun appendPolygonFanXZ(
            loop: List<Pair<Float, Float>>,
            centerX: Float,
            centerZ: Float,
            y: Float,
            rgba: Int,
        ) {
            if (loop.size < 3) return
            val c = addVertex(centerX, y, centerZ, 0.5f, 0.5f, rgba)
            val ring = IntArray(loop.size) { i ->
                val (px, pz) = loop[i]
                addVertex(px, y, pz, 0.5f, 0.5f, rgba)
            }
            for (i in ring.indices) {
                val next = (i + 1) % ring.size
                emitTri(c, ring[i], ring[next])
            }
        }

        fun appendClosedRingXZ(
            outer: List<Pair<Float, Float>>,
            inner: List<Pair<Float, Float>>,
            y: Float,
            rgba: Int,
        ) {
            if (outer.size < 3 || outer.size != inner.size) return
            val outIdx = IntArray(outer.size) { i ->
                val (px, pz) = outer[i]
                addVertex(px, y, pz, 0f, 0f, rgba)
            }
            val inIdx = IntArray(inner.size) { i ->
                val (px, pz) = inner[i]
                addVertex(px, y, pz, 1f, 1f, rgba)
            }
            for (i in outer.indices) {
                val next = (i + 1) % outer.size
                emitTri(outIdx[i], inIdx[i], inIdx[next])
                emitTri(outIdx[i], inIdx[next], outIdx[next])
            }
        }

        fun appendDiscXZ(
            cx: Float,
            cz: Float,
            radius: Float,
            segments: Int,
            y: Float,
            rgba: Int,
        ) {
            if (!cx.isFinite() || !cz.isFinite() || !radius.isFinite() || radius <= 1e-6f || segments < 3) return
            val c = addVertex(cx, y, cz, 0.5f, 0.5f, rgba)
            val ring = IntArray(segments) { i ->
                val a = (2.0 * PI * i / segments).toFloat()
                addVertex(cx + radius * cos(a), y, cz + radius * sin(a), 0.5f, 0.5f, rgba)
            }
            for (i in 0 until segments) {
                emitTri(c, ring[i], ring[(i + 1) % segments])
            }
        }

        private fun appendHalfCapXZ(
            cx: Float,
            cz: Float,
            startAngle: Double,
            sweep: Double,
            radius: Float,
            segments: Int,
            y: Float,
            rgba: Int,
        ) {
            if (segments < 1 || radius <= 1e-6f) return
            val c = addVertex(cx, y, cz, 0.5f, 0.5f, rgba)
            var prev = addVertex(
                cx + radius * cos(startAngle).toFloat(),
                y,
                cz + radius * sin(startAngle).toFloat(),
                0.5f,
                0.5f,
                rgba,
            )
            for (s in 1..segments) {
                val a = startAngle + sweep * (s.toDouble() / segments)
                val cur = addVertex(
                    cx + radius * cos(a).toFloat(),
                    y,
                    cz + radius * sin(a).toFloat(),
                    0.5f,
                    0.5f,
                    rgba,
                )
                emitTri(c, prev, cur)
                prev = cur
            }
        }

        private fun appendRoundJoinXZ(
            px: Float,
            pz: Float,
            prevTx: Float,
            prevTz: Float,
            curTx: Float,
            curTz: Float,
            prevL: Int,
            prevR: Int,
            curL: Int,
            curR: Int,
            halfW: Float,
            y: Float,
            rgba: Int,
        ) {
            val dot = (prevTx * curTx + prevTz * curTz).coerceIn(-1f, 1f)
            if (dot > 0.9985f) {
                emitTri(prevL, prevR, curL)
                emitTri(prevR, curR, curL)
                return
            }
            val cross = prevTx * curTz - prevTz * curTx
            val center = addVertex(px, y, pz, 0.5f, 0.5f, rgba)
            // 确定外侧转向角：cross >= 0 时 -n 为外侧，cross < 0 时 +n 为外侧
            val prevNx = -prevTz
            val prevNz = prevTx
            val curNx = -curTz
            val curNz = curTx
            val a0: Double
            val a1: Double
            if (cross >= 0f) {
                emitTri(center, prevL, curL)
                a0 = atan2(-prevNz.toDouble(), -prevNx.toDouble())
                a1 = atan2(-curNz.toDouble(), -curNx.toDouble())
            } else {
                emitTri(center, prevR, curR)
                a0 = atan2(prevNz.toDouble(), prevNx.toDouble())
                a1 = atan2(curNz.toDouble(), curNx.toDouble())
            }
            var delta = a1 - a0
            while (delta > PI) delta -= 2.0 * PI
            while (delta < -PI) delta += 2.0 * PI
            val steps = when {
                abs(delta) > 1.2 -> 4
                abs(delta) > 0.45 -> 3
                else -> 2
            }
            var last = addVertex(
                px + halfW * cos(a0).toFloat(),
                y,
                pz + halfW * sin(a0).toFloat(),
                0.5f,
                0.5f,
                rgba,
            )
            for (s in 1..steps) {
                val a = a0 + delta * (s.toDouble() / steps)
                val cur = addVertex(
                    px + halfW * cos(a).toFloat(),
                    y,
                    pz + halfW * sin(a).toFloat(),
                    0.5f,
                    0.5f,
                    rgba,
                )
                emitTri(center, last, cur)
                last = cur
            }
        }

        fun appendGroundPolyline(
            pts: List<Pair<Float, Float>>,
            halfW: Float,
            rgba: Int,
            closed: Boolean,
            y: Float = 0f,
        ) {
            if (pts.size < 2) return
            val clean = ArrayList<Pair<Float, Float>>(pts.size)
            for (p in pts) {
                if (!p.first.isFinite() || !p.second.isFinite()) continue
                val last = clean.lastOrNull()
                if (last == null || hypot((p.first - last.first).toDouble(), (p.second - last.second).toDouble()) > 1e-5) {
                    clean += p
                }
            }
            if (closed && clean.size >= 2) {
                val f = clean.first()
                val l = clean.last()
                if (hypot((f.first - l.first).toDouble(), (f.second - l.second).toDouble()) <= 1e-5) {
                    clean.removeAt(clean.lastIndex)
                }
            }
            if (clean.isEmpty()) return
            if (clean.size == 1) {
                appendDiscXZ(clean[0].first, clean[0].second, halfW, 12, y, rgba)
                return
            }

            val segCount = if (closed) clean.size else clean.size - 1
            var prevL = -1
            var prevR = -1
            var prevTx = 0f
            var prevTz = 0f
            var firstL = -1
            var firstR = -1
            var firstTx = 0f
            var firstTz = 0f

            for (i in 0 until segCount) {
                val a = clean[i]
                val b = clean[(i + 1) % clean.size]
                val dx = b.first - a.first
                val dz = b.second - a.second
                val len = hypot(dx.toDouble(), dz.toDouble()).toFloat()
                if (len < 1e-5f) continue
                val tx = dx / len
                val tz = dz / len
                val nx = -tz * halfW
                val nz = tx * halfW

                val aL = addVertex(a.first + nx, y, a.second + nz, 0f, 0f, rgba)
                val aR = addVertex(a.first - nx, y, a.second - nz, 1f, 0f, rgba)
                val bL = addVertex(b.first + nx, y, b.second + nz, 0f, 1f, rgba)
                val bR = addVertex(b.first - nx, y, b.second - nz, 1f, 1f, rgba)
                emitTri(aL, aR, bR)
                emitTri(aL, bR, bL)

                if (prevL >= 0 && prevR >= 0) {
                    appendRoundJoinXZ(a.first, a.second, prevTx, prevTz, tx, tz, prevL, prevR, aL, aR, halfW, y, rgba)
                } else {
                    firstL = aL
                    firstR = aR
                    firstTx = tx
                    firstTz = tz
                }
                prevL = bL
                prevR = bR
                prevTx = tx
                prevTz = tz
            }

            if (prevL >= 0 && prevR >= 0) {
                if (closed && firstL >= 0 && firstR >= 0) {
                    val joinPt = clean.first()
                    appendRoundJoinXZ(
                        joinPt.first, joinPt.second,
                        prevTx, prevTz, firstTx, firstTz,
                        prevL, prevR, firstL, firstR,
                        halfW, y, rgba,
                    )
                } else if (!closed) {
                    val startPt = clean.first()
                    val endPt = clean.last()
                    appendHalfCapXZ(
                        startPt.first, startPt.second,
                        atan2(firstTx.toDouble(), -firstTz.toDouble()),
                        PI, halfW, 6, y, rgba,
                    )
                    appendHalfCapXZ(
                        endPt.first, endPt.second,
                        atan2(-prevTx.toDouble(), prevTz.toDouble()),
                        PI, halfW, 6, y, rgba,
                    )
                }
            }
        }

        fun appendCrossRibbon3D(pts: List<Vector3>, halfW: Float, rgba: Int) {
            if (pts.size < 2) return
            var prevHL = -1; var prevHR = -1
            var prevVL = -1; var prevVR = -1
            for (i in 0 until pts.lastIndex) {
                val a = pts[i]
                val b = pts[i + 1]
                val dx = b.x - a.x; val dy = b.y - a.y; val dz = b.z - a.z
                val len = sqrt(dx * dx + dy * dy + dz * dz)
                if (len < 1e-5f) continue
                val tx = dx / len; val ty = dy / len; val tz = dz / len

                // 水平翼（与 +Y 叉乘）
                var hx = tz
                var hy = 0f
                var hz = -tx
                val hLen = hypot(hx.toDouble(), hz.toDouble()).toFloat()
                if (hLen < 1e-4f) {
                    hx = 1f; hz = 0f
                } else {
                    hx /= hLen; hz /= hLen
                }
                // 垂直翼（tangent × horizontal）
                val vx = ty * hz - tz * hy
                val vy = tz * hx - tx * hz
                val vz = tx * hy - ty * hx

                val aHL = addVertex(a.x + hx * halfW, a.y, a.z + hz * halfW, 0f, 0f, rgba)
                val aHR = addVertex(a.x - hx * halfW, a.y, a.z - hz * halfW, 1f, 0f, rgba)
                val bHL = addVertex(b.x + hx * halfW, b.y, b.z + hz * halfW, 0f, 1f, rgba)
                val bHR = addVertex(b.x - hx * halfW, b.y, b.z - hz * halfW, 1f, 1f, rgba)
                emitTri(aHL, aHR, bHR)
                emitTri(aHL, bHR, bHL)
                if (prevHL >= 0) {
                    emitTri(prevHL, prevHR, aHL)
                    emitTri(prevHR, aHR, aHL)
                }
                prevHL = bHL; prevHR = bHR

                val aVL = addVertex(a.x + vx * halfW, a.y + vy * halfW, a.z + vz * halfW, 0f, 0f, rgba)
                val aVR = addVertex(a.x - vx * halfW, a.y - vy * halfW, a.z - vz * halfW, 1f, 0f, rgba)
                val bVL = addVertex(b.x + vx * halfW, b.y + vy * halfW, b.z + vz * halfW, 0f, 1f, rgba)
                val bVR = addVertex(b.x - vx * halfW, b.y - vy * halfW, b.z - vz * halfW, 1f, 1f, rgba)
                emitTri(aVL, aVR, bVR)
                emitTri(aVL, bVR, bVL)
                if (prevVL >= 0) {
                    emitTri(prevVL, prevVR, aVL)
                    emitTri(prevVR, aVR, aVL)
                }
                prevVL = bVL; prevVR = bVR
            }
        }

        fun appendArrowHead3D(tip: Vector3, prev: Vector3, headLen: Float, rgba: Int) {
            val dx = tip.x - prev.x; val dy = tip.y - prev.y; val dz = tip.z - prev.z
            val len = sqrt(dx * dx + dy * dy + dz * dz)
            if (len < 1e-5f) return
            val tx = dx / len; val ty = dy / len; val tz = dz / len

            var hx = tz; var hz = -tx
            val hLen = hypot(hx.toDouble(), hz.toDouble()).toFloat()
            if (hLen < 1e-4f) { hx = 1f; hz = 0f } else { hx /= hLen; hz /= hLen }
            val vx = ty * hz
            val vy = tz * hx - tx * hz
            val vz = -ty * hx

            val base = Vector3(tip.x - tx * headLen, tip.y - ty * headLen, tip.z - tz * headLen)
            val wing = headLen * 0.45f
            appendTriangle(
                tip.x, tip.y, tip.z,
                base.x + hx * wing, base.y, base.z + hz * wing,
                base.x - hx * wing, base.y, base.z - hz * wing,
                rgba,
            )
            appendTriangle(
                tip.x, tip.y, tip.z,
                base.x + vx * wing, base.y + vy * wing, base.z + vz * wing,
                base.x - vx * wing, base.y - vy * wing, base.z - vz * wing,
                rgba,
            )
        }

        fun buildOrNull(name: String): MeshResource? {
            if (vertices.isEmpty() || indices.isEmpty()) return null
            val vCount = vertices.size
            val iCount = indices.size
            val pos = ByteBuffer.allocateDirect(vCount * 12).order(ByteOrder.nativeOrder())
            val attr = ByteBuffer.allocateDirect(vCount * 12).order(ByteOrder.nativeOrder())
            val idx = ByteBuffer.allocateDirect(iCount * 4).order(ByteOrder.nativeOrder())

            for (v in vertices) {
                pos.putFloat(v.x); pos.putFloat(v.y); pos.putFloat(v.z)
                attr.putFloat(v.u); attr.putFloat(v.v); attr.putInt(v.rgba)
            }
            for (i in indices) idx.putInt(i)
            pos.rewind(); attr.rewind(); idx.rewind()

            val cx = (minX + maxX) * 0.5f
            val cy = (minY + maxY) * 0.5f
            val cz = (minZ + maxZ) * 0.5f
            val hx = max(0.01f, (maxX - minX) * 0.5f + 0.01f)
            val hy = max(0.01f, (maxY - minY) * 0.5f + 0.01f)
            val hz = max(0.01f, (maxZ - minZ) * 0.5f + 0.01f)

            val builder = RawMeshDescriptorBuilder()
                .streamLayout(RawMeshStreamLayout(0, 0, 12))
                .streamLayout(RawMeshStreamLayout(1, 0, 12))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3, false, 0, 0))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.UV0, MeshVertexAttributeType.FLOAT2, false, 0, 1))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR, MeshVertexAttributeType.UBYTE4, true, 8, 1))
                .vertexCount(vCount)
                .indexCount(iCount)
                .indexType(MeshIndexSizeType.UNSIGNED_INT)
                .isDynamic(false)
                .boundingBox(BoundingBox(Vector3(cx, cy, cz), Vector3(hx, hy, hz)))
                .addSubMesh(0, iCount, 0, name, PrimitiveType.TRIANGLES)

            val descriptor = builder.build()
            val raw = RawMesh.create(descriptor)
            raw.populateVertexBuffer(0) { dst ->
                dst.order(ByteOrder.nativeOrder())
                pos.rewind()
                dst.put(pos)
                true
            }
            raw.populateVertexBuffer(1) { dst ->
                dst.order(ByteOrder.nativeOrder())
                attr.rewind()
                dst.put(attr)
                true
            }
            raw.populateIndicesBuffer { dst ->
                dst.order(ByteOrder.nativeOrder())
                idx.rewind()
                dst.put(idx)
                true
            }
            val mesh = MeshResource.createWithRawMesh(raw, name)
            builder.close()
            descriptor.close()
            return mesh
        }

        private fun isFinite(v: Vertex): Boolean = v.x.isFinite() && v.y.isFinite() && v.z.isFinite()
    }
}
