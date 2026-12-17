package com.fuan.notes.ui.tabletop

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fuan.notes.app.Fuan
import com.fuan.notes.core.canvas.CanvasDoc
import com.fuan.notes.core.canvas.CanvasDrawTool
import com.fuan.notes.core.canvas.CanvasGeometry
import com.fuan.notes.core.canvas.CanvasNode
import com.fuan.notes.core.canvas.CanvasTabletopKind
import com.fuan.notes.core.canvas.CanvasTone
import com.fuan.notes.core.canvas.TabletopMath
import com.fuan.notes.core.canvas.TabletopModelSpec
import com.fuan.notes.core.canvas.TabletopPose
import com.fuan.notes.core.canvas.TabletopPresetModel
import com.fuan.notes.core.canvas.TabletopStroke
import com.fuan.notes.core.canvas.TabletopView
import com.fuan.notes.core.canvas.tabletopElevation
import com.fuan.notes.core.canvas.tabletopKind
import com.fuan.notes.core.canvas.tabletopModel
import com.fuan.notes.core.canvas.tabletopModelDisplayName
import com.fuan.notes.core.canvas.tabletopModelScale
import com.fuan.notes.core.canvas.tabletopNodes
import com.fuan.notes.core.canvas.tabletopPose
import com.fuan.notes.core.canvas.tabletopStrokes
import com.fuan.notes.core.canvas.tabletopVisibleEdges
import com.fuan.notes.core.canvas.tabletopYaw
import com.fuan.notes.core.settings.CanvasTheme
import com.fuan.notes.data.ai.Model3dJobProgress
import com.fuan.notes.data.stereo.StereoDisplayCache
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.HoverEffectComponent
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.SortAsUIElementComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 桌面沙盘三维场景树（SPEC §6, §8 M3；docs/pitfalls/pico.md #16, #17, #19, #20）。
 *
 * ```
 * rootEntity（SpatialView 根）
 * └── tableTiltRoot        前沿铰链 (0, y, z) 由 TabletopMath.tableTiltRootPosition(tiltDeg) 决定，rotation = +tiltDeg 绕 +X（0° 或 +25°）
 *     ├── tableBaseEntity  Y = -0.004 m，1.20 × 0.85 m 沙盘底板与碰撞体
 *     └── worldRoot        rotation = +tableView.yaw 绕 +Y, scale = 1
 *         ├── groundGroupsRoot   Y = +0.001 m（贴地正交分组合并网格 + 组名标牌）
 *         ├── groundStrokesRoot  Y = +0.002 m（贴地笔迹 + 实时草稿合并网格）
 *         ├── groundEdgesRoot    Y = +0.003 m（3D/贴地连线合并网格 + 标注标牌）
 *         └── contentRoot        （视口裁剪后的卡片、预设模型、本地 .glb/.usdz、AI 占位、垂线/投影、选中手柄）
 * ```
 *
 * 所有 ECS 树变更均在主线程执行；全共享资源走 [TabletopMeshResources]（`.toGlobal()`），
 * 缓存贴图走 [TabletopTextureCache]（`acquire` / `release` / `drainRetired`）。
 */
class TabletopScene(
    private val coroutineScope: CoroutineScope,
    val meshResources: TabletopMeshResources = TabletopMeshResources(),
    val textureCache: TabletopTextureCache = TabletopTextureCache(),
) {
    /** 空间命中目标映射。 */
    sealed interface HitTarget {
        data object Deck : HitTarget
        data class Node(val nodeId: String) : HitTarget
        data class ElevationHandle(val nodeId: String) : HitTarget
        data class YawHandle(val nodeId: String) : HitTarget
        data class ScaleHandle(val nodeId: String) : HitTarget
    }

    val rootEntity = Entity().apply { setName("tabletop.root") }
    private val volumeBoundsEntity = Entity().apply { setName("tabletop.volumeBounds") }
    val tableTiltRoot = Entity().apply { setName("tabletop.tiltRoot") }
    val tableBaseEntity = Entity().apply { setName("tabletop.deckBase") }
    private val tableBaseVisual = Entity().apply { setName("tabletop.deckVisual") }
    val worldRoot = Entity().apply { setName("tabletop.worldRoot") }

    private val groundDotGridRoot = Entity().apply { setName("tabletop.groundDotGrid") }
    private val groundGroupsRoot = Entity().apply { setName("tabletop.groundGroups") }
    private val groundGroupPlaquesRoot = Entity().apply { setName("tabletop.groundGroupPlaques") }
    private val groundStrokesRoot = Entity().apply { setName("tabletop.groundStrokes") }
    private val groundEdgesRoot = Entity().apply { setName("tabletop.groundEdges") }
    private val groundEdgePlaquesRoot = Entity().apply { setName("tabletop.groundEdgePlaques") }
    val contentRoot = Entity().apply { setName("tabletop.content") }

    var content by mutableStateOf<SpatialViewContent?>(null)
        private set
    var metersPerDp: Float = 0.0005f

    /** 预分配的 `AttachmentPanel` 池（上限 `<= 2` 个，未用槽位强制 `enabled = false`）。 */
    private var attachmentPool: List<Entity> = emptyList()

    /** 供手势处理器按实体 ID 反查命中的对象/手柄/桌面。 */
    val entityToTarget = HashMap<Long, HitTarget>()

    private var isDisposed = false
    private var deckMaterial: UnlitMaterial? = null
    private var deckTextureKey: String? = null
    private var lastDeckTheme: CanvasTheme? = null

    private var dotGridMesh: MeshResource? = null
    private var groupsMesh: MeshResource? = null
    private var strokesMesh: MeshResource? = null
    private var edgesMesh: MeshResource? = null
    private var volumeBoundsMesh: MeshResource? = null
    private var lastVolumeBounds: TabletopMath.VolumeBounds? = null
    private val pendingCloseMeshes = ArrayList<MeshResource>()

    private var lastDotGridSignature: Any? = null
    private var lastGroupsSignature: Any? = null
    private var lastStrokesSignature: Any? = null
    private var lastEdgesSignature: Any? = null

    private val groupPlaques = HashMap<String, PlaqueRecord>()
    private val edgePlaques = HashMap<String, PlaqueRecord>()
    private val nodeRecords = HashMap<String, NodeRecord>()
    private val stereoStatusCache = HashMap<String, Boolean>()
    private val stereoProbeInFlight = HashSet<String>()
    private var lockedAdjustCapsuleAnchor: LockedCapsuleAnchor? = null

    var currentTiltDeg: Float = 0f
        private set
    var currentWorldYawDeg: Float = 0f
        private set

    /** 是否显示调试用 Volume 最外沿 12 棱边框线（默认隐藏，仅通过 `debug.fuan.tabletop.bounds=1` 开启）。 */
    var showVolumeBoundsWireframe: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (!isDisposed) {
                syncVolumeBoundsWireframe(lastVolumeBounds ?: TabletopMath.VolumeBounds.DEFAULT)
            }
        }

    init {
        val initialBounds = TabletopMath.VolumeBounds.DEFAULT
        val initialTiltPos = TabletopMath.tableTiltRootPosition(0f, initialBounds)
        tableTiltRoot.setTransform(
            position = Vector3(initialTiltPos.x, initialTiltPos.y, initialTiltPos.z),
            quaternion = axisAngleX(0f),
        )

        // 桌面底盘（碰撞体挂载在未缩放的 tableBaseEntity，视觉面片挂在子实体）
        tableBaseEntity.setTransform(position = Vector3(0f, -0.004f, 0f))
        tableBaseEntity.components.set(InteractableComponent())
        tableBaseVisual.components.set(SortAsUIElementComponent(-40f))
        tableBaseEntity.addChild(tableBaseVisual)
        entityToTarget[tableBaseEntity.id] = HitTarget.Deck
        entityToTarget[tableBaseVisual.id] = HitTarget.Deck

        // 地面分层
        groundDotGridRoot.setTransform(position = Vector3(0f, 0.0004f, 0f))
        groundDotGridRoot.components.set(SortAsUIElementComponent(-35f))
        groundGroupsRoot.setTransform(position = Vector3(0f, 0.001f, 0f))
        groundGroupsRoot.components.set(SortAsUIElementComponent(-30f))
        groundGroupPlaquesRoot.setTransform(position = Vector3(0f, 0.0018f, 0f))
        groundStrokesRoot.setTransform(position = Vector3(0f, 0.002f, 0f))
        groundStrokesRoot.components.set(SortAsUIElementComponent(-20f))
        groundEdgesRoot.setTransform(position = Vector3(0f, 0.003f, 0f))
        groundEdgesRoot.components.set(SortAsUIElementComponent(-10f))
        groundEdgePlaquesRoot.setTransform(position = Vector3(0f, 0.0036f, 0f))

        worldRoot.addChild(groundDotGridRoot)
        worldRoot.addChild(groundGroupsRoot)
        worldRoot.addChild(groundGroupPlaquesRoot)
        worldRoot.addChild(groundStrokesRoot)
        worldRoot.addChild(groundEdgesRoot)
        worldRoot.addChild(groundEdgePlaquesRoot)
        worldRoot.addChild(contentRoot)

        tableTiltRoot.addChild(tableBaseEntity)
        tableTiltRoot.addChild(worldRoot)
        rootEntity.addChild(tableTiltRoot)

        // 调试用 Volume 最外沿外框线：直接挂在 rootEntity，纯视觉、无碰撞体，不随倾角/世界缩放旋转，默认隐藏
        volumeBoundsEntity.enabled = false
        rootEntity.addChild(volumeBoundsEntity)
        syncVolumeBoundsGeometry(initialBounds)
    }

    /** 绑定到 [SpatialView]（在 `initial` 回调调用）。 */
    fun attach(
        viewContent: SpatialViewContent,
        attachmentSlots: List<Entity> = emptyList(),
        dpToMeters: Float = 0.0005f,
    ) {
        if (isDisposed) return
        content = viewContent
        metersPerDp = dpToMeters
        if (rootEntity.getParent() == null) {
            viewContent.addEntity(rootEntity)
        }
        attachmentPool = attachmentSlots.take(MAX_ATTACHMENT_PANELS)
        attachmentPool.forEach { slot ->
            slot.enabled = false
            if (slot.getParent() !== worldRoot) {
                worldRoot.addChild(slot)
            }
        }
    }

    /** 将 [TabletopState] 增量同步到三维 ECS 场景树（主线程调用）。 */
    fun sync(
        state: TabletopState,
        selectionAdjustExpanded: Boolean = false,
        model3dProgress: Map<String, Model3dJobProgress> = emptyMap(),
    ) {
        if (isDisposed) return

        // 1. 释放上一帧被替换的网格与已无活跃引用的缓存纹理
        closePendingMeshes()
        textureCache.drainRetired()

        val doc = state.doc
        val view = state.view
        val tone = state.tone
        val preview = state.liveDragPreview
        val selectedIds = state.selectedNodeIds
        val primarySelectedId = state.primarySelectedId
        val tilt = state.tiltDeg
        val bounds = state.volumeBounds

        currentTiltDeg = tilt
        currentWorldYawDeg = 0f

        // 2. 同步容器物理边界几何，更新桌面倾角（前沿铰链联动位置），保持画布正交对齐
        syncVolumeBoundsGeometry(bounds)
        val tiltPos = TabletopMath.tableTiltRootPosition(tilt, bounds)
        tableTiltRoot.setTransform(
            position = Vector3(tiltPos.x, tiltPos.y, tiltPos.z),
            quaternion = axisAngleX(tilt),
        )
        worldRoot.setTransform(
            position = Vector3.ZERO,
            quaternion = Quat.identity(),
            scale = Vector3.ONE,
        )

        // 3. 更新无点阵静态底板与随画布同步缩放/平移的动态点阵图层
        syncDeckAppearance(state.theme)
        syncGroundDotGrid(state.dotGrid, view, tone, bounds)

        // 4. 构造实时位置/高度/朝向/缩放覆盖
        val moveDelta = preview as? TabletopDragPreview.MoveNodes
        val elevOverride = preview as? TabletopDragPreview.ElevateNode
        val yawOverride = preview as? TabletopDragPreview.RotateNodeYaw
        val scaleOverride = preview as? TabletopDragPreview.ScaleModel

        val effectiveNodes = doc.tabletopNodes.map { node ->
            var n = node
            if (moveDelta != null && n.id in moveDelta.movingIds) {
                n = n.copy(x = n.x + moveDelta.dxCanvas, y = n.y + moveDelta.dzCanvas)
            }
            n
        }
        val effectiveDoc = if (moveDelta != null) doc.copy(nodes = effectiveNodes) else doc
        val elevOverridesMap = if (elevOverride != null) {
            mapOf(elevOverride.nodeId to elevOverride.elevationMeters)
        } else {
            emptyMap()
        }

        // 5. 同步地面分组、地面笔迹与 3D 连线合并网格
        syncGroundGroups(effectiveNodes, view, tone, selectedIds, bounds)
        syncGroundStrokes(doc.tabletopStrokes, state.draftStroke, view, tone)
        syncEdges(effectiveDoc, view, tone, elevOverridesMap, bounds)

        // 6. 同步节点实体与选中手柄
        syncNodes(
            state = state,
            nodes = effectiveNodes,
            view = view,
            tone = tone,
            bounds = bounds,
            selectedIds = selectedIds,
            primarySelectedId = primarySelectedId,
            elevOverride = elevOverride,
            yawOverride = yawOverride,
            scaleOverride = scaleOverride,
            model3dProgress = model3dProgress,
        )

        // 7. 同步池化 AttachmentPanel（未用槽位强制 enabled = false）
        syncAttachmentPool(state, effectiveNodes, view, bounds, elevOverride, yawOverride, selectionAdjustExpanded)
    }

    private fun syncVolumeBoundsGeometry(bounds: TabletopMath.VolumeBounds) {
        val boundsChanged = lastVolumeBounds?.approxEquals(bounds) != true
        if (boundsChanged) {
            lastVolumeBounds = bounds

            val deckW = bounds.deckVisualWidthM
            val deckD = bounds.deckVisualDepthM
            tableBaseVisual.setTransform(scale = Vector3(deckW, 1f, deckD))
            tableBaseEntity.components.set(
                CollisionComponent(
                    listOf(ShapeResource.createBox(Vector3(deckW, 0.012f, deckD))),
                    PhysicsMaterialResource(),
                ),
            )
            if (showVolumeBoundsWireframe) {
                syncVolumeBoundsWireframe(bounds)
            }
        } else if (showVolumeBoundsWireframe && volumeBoundsMesh == null) {
            syncVolumeBoundsWireframe(bounds)
        }
    }

    private fun syncVolumeBoundsWireframe(bounds: TabletopMath.VolumeBounds) {
        if (!showVolumeBoundsWireframe) {
            volumeBoundsEntity.enabled = false
            volumeBoundsEntity.components.remove(ModelComponent::class.java)
            volumeBoundsMesh?.let { prev ->
                pendingCloseMeshes += prev
                volumeBoundsMesh = null
            }
            return
        }
        volumeBoundsEntity.enabled = true
        val nextMesh = TabletopMeshBuilder.buildVolumeBoundsWireframeMesh(bounds)
        val prevMesh = volumeBoundsMesh
        volumeBoundsMesh = nextMesh
        val mc = volumeBoundsEntity.components.get<ModelComponent>()
        if (mc != null) {
            mc.mesh = nextMesh
        } else {
            volumeBoundsEntity.components.set(ModelComponent(nextMesh, meshResources.vertexColorMaterial))
        }
        if (prevMesh != null && prevMesh !== nextMesh) {
            pendingCloseMeshes += prevMesh
        }
    }

    /** 沿着父链查找命中的沙盘目标。 */
    fun resolveHitTarget(entity: Entity?): HitTarget? {
        var cur = entity
        while (cur != null) {
            entityToTarget[cur.id]?.let { return it }
            cur = cur.getParent()
        }
        return null
    }

    /** 计算指定节点在 `worldRoot` 空间下的中心坐标（含实时拖拽预览）。 */
    fun nodeWorldCenter(state: TabletopState, nodeId: String): Pair<Float, Float>? {
        val node = state.doc.node(nodeId) ?: return null
        val move = state.liveDragPreview as? TabletopDragPreview.MoveNodes
        val dx = if (move != null && nodeId in move.movingIds) move.dxCanvas else 0.0
        val dz = if (move != null && nodeId in move.movingIds) move.dzCanvas else 0.0
        return TabletopMath.canvasToWorld(node.frame.centerX + dx, node.frame.centerY + dz, state.view)
    }

    // —— 底板与动态点阵 ——

    private fun syncDeckAppearance(theme: CanvasTheme) {
        if (lastDeckTheme == theme && deckMaterial != null) return
        lastDeckTheme = theme
        val newKey = "deck:${theme.raw}:clean"
        val entry = textureCache.acquireOrCreate(newKey) {
            TabletopRasterizer.rasterizeDeckBase(theme = theme, showDotGrid = false)
        }
        val tex = entry.texture
        val existingMat = deckMaterial
        if (existingMat == null) {
            val mat = TabletopMeshBuilder.createCardMaterial(tex).apply { toGlobal() }
            deckMaterial = mat
            tableBaseVisual.components.set(ModelComponent(meshResources.cardQuadFlat, mat))
        } else {
            existingMat.setBaseColorTexture(tex)
        }
        deckTextureKey?.takeIf { it != newKey }?.let { textureCache.release(it) }
        deckTextureKey = newKey
    }

    private fun syncGroundDotGrid(
        enabled: Boolean,
        view: TabletopView,
        tone: CanvasTone,
        bounds: TabletopMath.VolumeBounds,
    ) {
        if (!enabled) {
            lastDotGridSignature = null
            groundDotGridRoot.components.remove(ModelComponent::class.java)
            val prevMesh = dotGridMesh
            dotGridMesh = null
            if (prevMesh != null) {
                pendingCloseMeshes += prevMesh
            }
            return
        }
        val sig = Triple(Triple(view.cx, view.cz, view.zoom), tone, bounds)
        if (sig == lastDotGridSignature) return
        lastDotGridSignature = sig

        val nextMesh = TabletopMeshBuilder.buildGroundDotGridMesh(view, tone, bounds)
        val prevMesh = dotGridMesh
        dotGridMesh = nextMesh
        if (nextMesh != null) {
            val mc = groundDotGridRoot.components.get<ModelComponent>()
            if (mc != null) {
                mc.mesh = nextMesh
            } else {
                groundDotGridRoot.components.set(ModelComponent(nextMesh, meshResources.dotGridMaterial))
            }
        } else {
            groundDotGridRoot.components.remove(ModelComponent::class.java)
        }
        if (prevMesh != null && prevMesh !== nextMesh) {
            pendingCloseMeshes += prevMesh
        }
    }

    // —— 地面分组 ——

    private fun syncGroundGroups(
        nodes: List<CanvasNode>,
        view: TabletopView,
        tone: CanvasTone,
        selectedIds: Set<String>,
        bounds: TabletopMath.VolumeBounds,
    ) {
        val groups = nodes.filter { it.tabletopKind == CanvasTabletopKind.GROUP }
        val sig = Triple(
            groups.map { listOf(it.id, it.x, it.y, it.width, it.height, it.color, it.label) },
            Triple(view.cx, view.cz, view.zoom),
            tone to selectedIds.filter { id -> groups.any { it.id == id } },
        )
        if (sig != lastGroupsSignature) {
            lastGroupsSignature = sig
            val nextMesh = TabletopMeshBuilder.buildGroundGroupsMesh(groups, view, tone, selectedIds)
            val prevMesh = groupsMesh
            groupsMesh = nextMesh
            if (nextMesh != null) {
                val mc = groundGroupsRoot.components.get<ModelComponent>()
                if (mc != null) {
                    mc.mesh = nextMesh
                } else {
                    groundGroupsRoot.components.set(ModelComponent(nextMesh, meshResources.vertexColorMaterial))
                }
            } else {
                groundGroupsRoot.components.remove(ModelComponent::class.java)
            }
            if (prevMesh != null && prevMesh !== nextMesh) {
                pendingCloseMeshes += prevMesh
            }
        }

        val activeGroupIds = HashSet<String>(groups.size)
        for (g in groups) {
            val label = g.label?.takeIf { it.isNotBlank() } ?: "分组"
            val (wx, wz) = TabletopMath.canvasToWorld(g.x + 14.0, g.y + 18.0, view)
            val inDeck = isWorldPointInsideDeck(wx, wz, bounds)
            if (!inDeck) {
                groupPlaques[g.id]?.entity?.enabled = false
                continue
            }
            activeGroupIds += g.id
            val record = groupPlaques.getOrPut(g.id) {
                PlaqueRecord("groupPlaque.${g.id}", groundGroupPlaquesRoot, bias = -28f)
            }
            val key = "group:${g.id}:$label:${g.color}:$tone"
            record.bindTexture(textureCache, key) {
                TabletopRasterizer.rasterizeGroupLabel(label, g.color, tone)
            }
            val widthM = ((record.texWidthPx / TabletopRasterizer.PIXELS_PER_DP) *
                TabletopMath.BASE_METERS_PER_UNIT * view.zoom.toFloat())
                .coerceIn(0.05f, 0.24f)
            val heightM = widthM * (record.texHeightPx.toFloat() / max(1, record.texWidthPx))
            record.entity.enabled = true
            record.entity.setTransform(
                position = Vector3(wx + widthM * 0.5f, 0f, wz + heightM * 0.3f),
                quaternion = Quat.identity(),
                scale = Vector3(widthM, 1f, heightM),
            )
        }
        val stale = groupPlaques.keys.filter { it !in activeGroupIds }
        for (id in stale) {
            groupPlaques.remove(id)?.dispose(textureCache)
        }
    }

    // —— 地面笔迹 ——

    private fun syncGroundStrokes(
        strokes: List<TabletopStroke>,
        draftStroke: TabletopStroke?,
        view: TabletopView,
        tone: CanvasTone,
    ) {
        val sig = QuadKey(strokes, draftStroke, view.cx to view.cz, view.zoom to tone)
        if (sig == lastStrokesSignature) return
        lastStrokesSignature = sig

        val nextMesh = TabletopMeshBuilder.buildGroundStrokesMesh(strokes, view, tone, draftStroke)
        val prevMesh = strokesMesh
        strokesMesh = nextMesh
        if (nextMesh != null) {
            val mc = groundStrokesRoot.components.get<ModelComponent>()
            if (mc != null) {
                mc.mesh = nextMesh
            } else {
                groundStrokesRoot.components.set(ModelComponent(nextMesh, meshResources.vertexColorMaterial))
            }
        } else {
            groundStrokesRoot.components.remove(ModelComponent::class.java)
        }
        if (prevMesh != null && prevMesh !== nextMesh) {
            pendingCloseMeshes += prevMesh
        }
    }

    // —— 连线 ——

    private fun syncEdges(
        doc: CanvasDoc,
        view: TabletopView,
        tone: CanvasTone,
        elevationOverrides: Map<String, Float>,
        bounds: TabletopMath.VolumeBounds,
    ) {
        val edges = doc.tabletopVisibleEdges
        val nodeElevations = edges.flatMap { listOf(it.fromNode, it.toNode) }.distinct()
            .associateWith { id -> elevationOverrides[id] ?: doc.node(id)?.tabletopElevation?.toFloat() ?: 0f }
        val nodeFrames = edges.flatMap { listOf(it.fromNode, it.toNode) }.distinct()
            .associateWith { id -> doc.node(id)?.frame }
        val sig = Triple(
            edges,
            Triple(nodeFrames, nodeElevations, tone),
            Triple(view.cx, view.cz, view.zoom),
        )
        if (sig != lastEdgesSignature) {
            lastEdgesSignature = sig
            val nextMesh = TabletopMeshBuilder.buildEdgesMesh(
                doc = doc,
                view = view,
                tone = tone,
                selectedEdgeId = null,
                elevationOverrides = elevationOverrides,
            )
            val prevMesh = edgesMesh
            edgesMesh = nextMesh
            if (nextMesh != null) {
                val mc = groundEdgesRoot.components.get<ModelComponent>()
                if (mc != null) {
                    mc.mesh = nextMesh
                } else {
                    groundEdgesRoot.components.set(ModelComponent(nextMesh, meshResources.vertexColorMaterial))
                }
            } else {
                groundEdgesRoot.components.remove(ModelComponent::class.java)
            }
            if (prevMesh != null && prevMesh !== nextMesh) {
                pendingCloseMeshes += prevMesh
            }
        }

        val activeEdgeIds = HashSet<String>()
        for (edge in edges) {
            val label = edge.label?.takeIf { it.isNotBlank() } ?: continue
            val curve = CanvasGeometry.curveFor(edge, doc) ?: continue
            val mid = curve.midpoint
            val (wx, wz) = TabletopMath.canvasToWorld(mid.x, mid.y, view)
            if (!isWorldPointInsideDeck(wx, wz, bounds)) {
                edgePlaques[edge.id]?.entity?.enabled = false
                continue
            }
            activeEdgeIds += edge.id
            val fromElev = (nodeElevations[edge.fromNode] ?: 0f).coerceIn(0f, TabletopMath.MAX_ELEVATION_M)
            val toElev = (nodeElevations[edge.toNode] ?: 0f).coerceIn(0f, TabletopMath.MAX_ELEVATION_M)
            val wy = (fromElev + toElev) * 0.5f + 0.002f
            val record = edgePlaques.getOrPut(edge.id) {
                PlaqueRecord("edgePlaque.${edge.id}", groundEdgePlaquesRoot, bias = -8f)
            }
            val key = "edge:${edge.id}:$label:$tone"
            record.bindTexture(textureCache, key) {
                TabletopRasterizer.rasterizeEdgeLabel(label, tone)
            }
            val widthM = ((record.texWidthPx / TabletopRasterizer.PIXELS_PER_DP) *
                TabletopMath.BASE_METERS_PER_UNIT * view.zoom.toFloat())
                .coerceIn(0.045f, 0.20f)
            val heightM = widthM * (record.texHeightPx.toFloat() / max(1, record.texWidthPx))
            record.entity.enabled = true
            record.entity.setTransform(
                position = Vector3(wx, wy, wz),
                quaternion = Quat.identity(),
                scale = Vector3(widthM, 1f, heightM),
            )
        }
        val stale = edgePlaques.keys.filter { it !in activeEdgeIds }
        for (id in stale) {
            edgePlaques.remove(id)?.dispose(textureCache)
        }
    }

    // —— 节点同步（卡片、预设模型、本地导入模型、AI 占位、垂线/投影、选中手柄） ——

    private fun syncNodes(
        state: TabletopState,
        nodes: List<CanvasNode>,
        view: TabletopView,
        tone: CanvasTone,
        bounds: TabletopMath.VolumeBounds,
        selectedIds: Set<String>,
        primarySelectedId: String?,
        elevOverride: TabletopDragPreview.ElevateNode?,
        yawOverride: TabletopDragPreview.RotateNodeYaw?,
        scaleOverride: TabletopDragPreview.ScaleModel?,
        model3dProgress: Map<String, Model3dJobProgress>,
    ) {
        val activeIds = HashSet<String>(nodes.size)
        for (node in nodes) {
            val kind = node.tabletopKind ?: continue
            activeIds += node.id
            val record = nodeRecords.getOrPut(node.id) { NodeRecord(node.id) }
            if (record.root.getParent() !== contentRoot) {
                contentRoot.addChild(record.root)
            }

            val (wx, wz) = TabletopMath.canvasToWorld(node.frame.centerX, node.frame.centerY, view)
            val visible = isWorldPointInsideDeck(wx, wz, bounds)
            if (!visible) {
                record.root.enabled = false
                continue
            }
            record.root.enabled = true

            val elev = when {
                kind == CanvasTabletopKind.GROUP -> 0f
                elevOverride != null && elevOverride.nodeId == node.id -> elevOverride.elevationMeters
                else -> node.tabletopElevation.toFloat()
            }.coerceIn(0f, TabletopMath.MAX_ELEVATION_M)

            val yawDeg = when {
                kind == CanvasTabletopKind.GROUP -> 0f
                yawOverride != null && yawOverride.nodeId == node.id -> yawOverride.yawDeg
                else -> node.tabletopYaw.toFloat()
            }

            record.root.setTransform(
                position = Vector3(wx, elev, wz),
                quaternion = axisAngleY(yawDeg),
                scale = Vector3.ONE,
            )

            val selected = node.id in selectedIds
            val isPrimary = node.id == primarySelectedId
            val widthM = (node.width * TabletopMath.BASE_METERS_PER_UNIT * view.zoom).toFloat().coerceAtLeast(0.02f)
            val heightM = (node.height * TabletopMath.BASE_METERS_PER_UNIT * view.zoom).toFloat().coerceAtLeast(0.02f)

            val metrics: NodeVisualMetrics = when (kind) {
                CanvasTabletopKind.GROUP -> {
                    syncGroupColliderNode(record, widthM, heightM)
                    NodeVisualMetrics(topY = 0.02f, horizontalRadiusM = 0f)
                }
                CanvasTabletopKind.MODEL -> {
                    syncModelNode(state, record, node, view, tone, selected, scaleOverride, model3dProgress[node.id])
                }
                CanvasTabletopKind.STICKY,
                CanvasTabletopKind.LABEL,
                CanvasTabletopKind.TEXT,
                CanvasTabletopKind.FILE,
                CanvasTabletopKind.IMAGE,
                -> {
                    NodeVisualMetrics(
                        topY = syncCardNode(state, record, node, kind, widthM, heightM, tone, selected),
                        horizontalRadiusM = 0f,
                    )
                }
            }

            // 悬空落地垂线与桌面投影点（对所有可见非分组且 elevation > 0.002m 的节点始终绘制）
            record.syncElevationAnchor(kind != CanvasTabletopKind.GROUP && elev > 0.002f, elev)

            // 主选中节点的 ↑↓ 升降手柄、贴地圆弧旋转手柄与右上前角 3D 缩放手柄
            record.lastTopLocalY = metrics.topY
            val showHandles = isPrimary && kind != CanvasTabletopKind.GROUP && state.editingNodeId != node.id
            val showScaleHandle = showHandles && kind == CanvasTabletopKind.MODEL && node.id !in state.modelLoadErrors
            val yawArcScale = if (kind == CanvasTabletopKind.MODEL && metrics.horizontalRadiusM > 0f) {
                max(1f, (metrics.horizontalRadiusM + 0.025f) / 0.090f).coerceAtMost(3.5f)
            } else {
                1f
            }
            record.syncHandles(
                show = showHandles,
                topLocalY = metrics.topY,
                elevation = elev,
                activeHandle = if (showHandles) state.activeHandle else TabletopActiveHandle.NONE,
                yawArcScale = yawArcScale,
                showScaleHandle = showScaleHandle,
                horizontalRadiusM = metrics.horizontalRadiusM,
                nodeYawDeg = yawDeg,
            )
        }

        val staleIds = nodeRecords.keys.filter { it !in activeIds }
        for (id in staleIds) {
            nodeRecords.remove(id)?.dispose()
        }
    }

    private fun syncGroupColliderNode(record: NodeRecord, widthM: Float, heightM: Float) {
        record.clearCardAndModelVisuals()
        record.updateGroupFrameCollider(widthM = widthM, heightM = heightM)
    }

    private fun syncCardNode(
        state: TabletopState,
        record: NodeRecord,
        node: CanvasNode,
        kind: CanvasTabletopKind,
        widthM: Float,
        heightM: Float,
        tone: CanvasTone,
        selected: Boolean,
    ): Float {
        record.clearLoadedModel()
        record.clearPresetOrAiVisuals()

        val pose = node.tabletopPose
        val rev = state.rasterRevision
        val path = node.file.orEmpty()
        val noteOpened = kind == CanvasTabletopKind.FILE && state.repo.notesOnScreen.containsKey(path)
        val noteMissing = kind == CanvasTabletopKind.FILE && state.repo.index.notes[path] == null
        val fileMod = if (path.isNotEmpty()) state.repo.index.files[path]?.modified ?: -1L else -1L
        val fileObj = if (kind == CanvasTabletopKind.IMAGE && path.isNotEmpty()) state.repo.files.file(path) else null
        val stereoCacheKey = "$path@$fileMod"
        val isStereo = if (fileObj != null && fileObj.isFile) {
            probeStereoAsync(stereoCacheKey, fileObj) { state.notifyStereoProbed() }
            stereoStatusCache[stereoCacheKey] == true
        } else {
            false
        }
        val noteText = if (kind == CanvasTabletopKind.FILE && !noteMissing) {
            state.repo.openedNote(path)?.text ?: state.repo.index.notes[path]?.text
        } else {
            null
        }

        val texKey = when (kind) {
            CanvasTabletopKind.STICKY ->
                "sticky:${node.id}:${node.width}:${node.height}:${node.color}:${node.fontSize.raw}:${node.text.orEmpty().hashCode()}:$tone:$selected"
            CanvasTabletopKind.LABEL, CanvasTabletopKind.TEXT ->
                "label:${node.id}:${node.width}:${node.height}:${node.color}:${node.fontSize.raw}:${node.text.orEmpty().hashCode()}:$tone:$selected"
            CanvasTabletopKind.FILE ->
                "note:${node.id}:${node.width}:${node.height}:${node.color}:$path:${noteText?.hashCode()}:$noteMissing:$noteOpened:$tone:$selected:$rev"
            CanvasTabletopKind.IMAGE ->
                "img:${node.id}:${node.width}:${node.height}:$path:$fileMod:$isStereo:$tone:$selected"
            else -> "card:${node.id}"
        }

        record.bindCardTexture(texKey) {
            when (kind) {
                CanvasTabletopKind.STICKY -> TabletopRasterizer.rasterizeSticky(node, tone, selected)
                CanvasTabletopKind.LABEL, CanvasTabletopKind.TEXT -> TabletopRasterizer.rasterizeLabel(node, tone, selected)
                CanvasTabletopKind.FILE -> TabletopRasterizer.rasterizeNoteCard(
                    node = node,
                    tone = tone,
                    noteText = noteText,
                    isMissing = noteMissing,
                    isOpened = noteOpened,
                    selected = selected,
                )
                CanvasTabletopKind.IMAGE -> TabletopRasterizer.rasterizeImageCard(
                    node = node,
                    file = fileObj,
                    tone = tone,
                    isStereo = isStereo,
                    selected = selected,
                )
                else -> TabletopRasterizer.rasterizeLabel(node, tone, selected)
            }
        }

        val visual = record.ensureCardVisualEntity()
        val topY: Float
        if (pose == TabletopPose.UPRIGHT) {
            val leanRad = Math.toRadians(abs(TabletopMath.UPRIGHT_LEAN_DEG.toDouble()))
            val centerY = (heightM * 0.5f) * cos(leanRad).toFloat() + 0.002f
            visual.setMeshAndMaterial(meshResources.cardQuadUpright, record.cardMaterial!!)
            visual.setTransform(
                position = Vector3(0f, centerY, 0f),
                quaternion = axisAngleX(TabletopMath.UPRIGHT_LEAN_DEG),
                scale = Vector3(widthM, heightM, 1f),
            )
            record.updateBoxCollider(
                size = Vector3(max(0.04f, widthM), max(0.04f, heightM), 0.024f),
                centerY = centerY,
                withHover = true,
            )
            topY = centerY + heightM * 0.5f * cos(leanRad).toFloat()
        } else {
            visual.setMeshAndMaterial(meshResources.cardQuadFlat, record.cardMaterial!!)
            visual.setTransform(
                position = Vector3(0f, 0.004f, 0f),
                quaternion = Quat.identity(),
                scale = Vector3(widthM, 1f, heightM),
            )
            record.updateBoxCollider(
                size = Vector3(max(0.04f, widthM), 0.016f, max(0.04f, heightM)),
                centerY = 0.008f,
                withHover = true,
            )
            topY = 0.016f
        }
        return topY
    }

    private fun syncModelNode(
        state: TabletopState,
        record: NodeRecord,
        node: CanvasNode,
        view: TabletopView,
        tone: CanvasTone,
        selected: Boolean,
        scaleOverride: TabletopDragPreview.ScaleModel?,
        jobProgress: Model3dJobProgress?,
    ): NodeVisualMetrics {
        record.clearCardVisual()
        val spec = node.tabletopModel
        val source = when {
            spec != null -> spec.source
            TabletopModelLoader.isSupportedModelFile(node.file.orEmpty()) -> TabletopModelSpec.SOURCE_FILE
            else -> TabletopModelSpec.SOURCE_PRESET
        }
        val userScale = if (scaleOverride != null && scaleOverride.nodeId == node.id) {
            scaleOverride.scale.toFloat()
        } else {
            node.tabletopModelScale.toFloat()
        }

        return when (source) {
            TabletopModelSpec.SOURCE_FILE -> syncFileModelNode(state, record, node, userScale, view, tone, selected)
            TabletopModelSpec.SOURCE_AI_PLACEHOLDER -> syncAiPlaceholderNode(record, node, spec, userScale, view, tone, selected, jobProgress)
            else -> syncPresetModelNode(record, node, spec, userScale, view, tone, selected)
        }
    }

    private fun syncPresetModelNode(
        record: NodeRecord,
        node: CanvasNode,
        spec: TabletopModelSpec?,
        userScale: Float,
        view: TabletopView,
        tone: CanvasTone,
        selected: Boolean,
    ): NodeVisualMetrics {
        record.clearLoadedModel()
        record.clearErrorPlaque()
        record.clearAiEntities()

        val preset = spec?.presetModel ?: TabletopPresetModel.CUBE
        val mesh = meshResources.presetMeshes[preset] ?: return NodeVisualMetrics(0.12f, 0.055f)
        val mat = meshResources.presetMaterial(node.color, preset, tone)
        val modelScale = (userScale * view.zoom.toFloat()).coerceIn(0.15f, 4.5f)

        val modelEntity = record.ensurePresetModelEntity()
        modelEntity.setMeshAndMaterial(mesh, mat)
        modelEntity.setTransform(
            position = Vector3.ZERO,
            quaternion = Quat.identity(),
            scale = Vector3(modelScale, modelScale, modelScale),
        )

        val labelText = node.tabletopModelDisplayName ?: preset.label
        record.syncModelPlaque(
            key = "modelLabel:${node.id}:$labelText:${node.color}:$tone:$selected",
            zOffset = 0.068f * modelScale,
            yOffset = 0.022f,
            scaleFactor = modelScale.coerceIn(0.6f, 2.2f),
        ) {
            TabletopRasterizer.rasterizeModelLabel(labelText, node.color, tone)
        }

        val hitW = 0.11f * modelScale
        val hitH = 0.135f * modelScale
        record.updateBoxCollider(
            size = Vector3(hitW, hitH, hitW),
            centerY = hitH * 0.5f,
            withHover = true,
        )
        return NodeVisualMetrics(topY = hitH, horizontalRadiusM = 0.055f * modelScale)
    }

    private fun syncAiPlaceholderNode(
        record: NodeRecord,
        node: CanvasNode,
        spec: TabletopModelSpec?,
        userScale: Float,
        view: TabletopView,
        tone: CanvasTone,
        selected: Boolean,
        jobProgress: Model3dJobProgress?,
    ): NodeVisualMetrics {
        record.clearLoadedModel()
        record.clearErrorPlaque()
        record.clearPresetModelEntity()

        val scale = (userScale * view.zoom.toFloat()).coerceIn(0.15f, 4.5f)
        val plinth = record.ensureAiPlinthEntity()
        plinth.setMeshAndMaterial(meshResources.aiPlinthMesh, meshResources.aiPlinthMaterial)
        plinth.setTransform(scale = Vector3(scale, scale, scale))

        val crystal = record.ensureAiCrystalEntity()
        crystal.setMeshAndMaterial(meshResources.aiCrystalMesh, meshResources.aiCrystalMaterial)
        crystal.setTransform(scale = Vector3(scale, scale, scale))

        val prompt = spec?.prompt?.takeIf { it.isNotBlank() } ?: node.text.orEmpty()
        val effStatus = jobProgress?.status ?: spec?.status
        val effProgress = jobProgress?.progress ?: 0
        val effError = jobProgress?.error ?: spec?.error
        // 进度按 5% 分桶，避免频繁生成零碎纹理
        val bucketedPct = if (effStatus == TabletopModelSpec.STATUS_GENERATING) (effProgress / 5) * 5 else 0
        record.syncModelPlaque(
            key = "aiPlaque:${node.id}:$prompt:$effStatus:$bucketedPct:$effError:$tone:$selected",
            zOffset = 0.082f * scale,
            yOffset = 0.036f * scale,
            scaleFactor = scale.coerceIn(0.6f, 2.2f),
        ) {
            TabletopRasterizer.rasterizeAiPlaceholderPlaque(
                prompt = prompt,
                tone = tone,
                status = effStatus,
                progress = bucketedPct,
                error = effError,
            )
        }

        val hitW = 0.14f * scale
        val hitH = 0.14f * scale
        record.updateBoxCollider(
            size = Vector3(hitW, hitH, hitW),
            centerY = hitH * 0.5f,
            withHover = true,
        )
        return NodeVisualMetrics(topY = hitH, horizontalRadiusM = 0.072f * scale)
    }

    private fun syncFileModelNode(
        state: TabletopState,
        record: NodeRecord,
        node: CanvasNode,
        userScale: Float,
        view: TabletopView,
        tone: CanvasTone,
        selected: Boolean,
    ): NodeVisualMetrics {
        record.clearPresetModelEntity()
        record.clearAiEntities()

        val relPath = node.file.orEmpty()
        val effectiveScale = (userScale * view.zoom.toFloat()).coerceIn(0.15f, 4.5f)
        record.desiredModelScale = effectiveScale
        val fileMod = state.repo.index.files[relPath]?.modified ?: -1L
        val loadSignature = Pair(relPath, fileMod)

        if (record.loadedSignature != loadSignature && record.loadingSignature != loadSignature) {
            record.startAsyncModelLoad(state, node.id, relPath, loadSignature)
        }

        val loadError = state.modelLoadErrors[node.id]
        if (loadError != null) {
            record.clearLoadedModel()
            record.clearPlaque()
            record.syncErrorPlaque(
                key = "modelErr:${node.id}:$relPath:$loadError:$tone:$selected",
                detail = loadError,
                tone = tone,
            )
            record.updateBoxCollider(
                size = Vector3(0.18f, 0.08f, 0.04f),
                centerY = 0.042f,
                withHover = true,
            )
            return NodeVisualMetrics(topY = 0.085f, horizontalRadiusM = 0.09f)
        }

        record.clearErrorPlaque()
        val customLabel = node.tabletopModelDisplayName
        val baseBounds = record.loadedBaseBoundsSize
        if (baseBounds != null) {
            record.loadedModelEntity?.setTransform(
                scale = Vector3(effectiveScale, effectiveScale, effectiveScale),
            )
            val scaledBounds = Vector3(
                baseBounds.x * effectiveScale,
                baseBounds.y * effectiveScale,
                baseBounds.z * effectiveScale,
            )
            // 若模型自带碰撞体较少，节点根碰撞体仍兜底保证可命中
            if (record.loadedCollisionCount <= 0) {
                record.updateBoxCollider(
                    size = Vector3(max(0.05f, scaledBounds.x), max(0.05f, scaledBounds.y), max(0.05f, scaledBounds.z)),
                    centerY = scaledBounds.y * 0.5f,
                    withHover = true,
                )
            } else {
                record.clearCollider()
            }
            if (!customLabel.isNullOrBlank()) {
                record.syncModelPlaque(
                    key = "fileModelLabel:${node.id}:$customLabel:${node.color}:$tone:$selected",
                    zOffset = scaledBounds.z * 0.5f + 0.025f,
                    yOffset = 0.022f,
                    scaleFactor = effectiveScale.coerceIn(0.6f, 2.2f),
                ) {
                    TabletopRasterizer.rasterizeModelLabel(customLabel, node.color, tone)
                }
            } else {
                record.clearPlaque()
            }
            return NodeVisualMetrics(
                topY = max(0.06f, scaledBounds.y),
                horizontalRadiusM = max(scaledBounds.x, scaledBounds.z) * 0.5f,
            )
        }

        // 加载中占位台座
        val plinth = record.ensureAiPlinthEntity()
        plinth.setMeshAndMaterial(meshResources.aiPlinthMesh, meshResources.aiPlinthMaterial)
        plinth.setTransform(scale = Vector3(1f, 1f, 1f))
        if (!customLabel.isNullOrBlank()) {
            record.syncModelPlaque(
                key = "fileModelLabel:${node.id}:$customLabel:${node.color}:$tone:$selected",
                zOffset = 0.082f,
                yOffset = 0.022f,
                scaleFactor = effectiveScale.coerceIn(0.6f, 2.2f),
            ) {
                TabletopRasterizer.rasterizeModelLabel(customLabel, node.color, tone)
            }
        } else {
            record.clearPlaque()
        }
        record.updateBoxCollider(
            size = Vector3(0.14f, 0.08f, 0.14f),
            centerY = 0.04f,
            withHover = true,
        )
        return NodeVisualMetrics(topY = 0.08f, horizontalRadiusM = 0.07f)
    }

    private fun syncAttachmentPool(
        state: TabletopState,
        nodes: List<CanvasNode>,
        view: TabletopView,
        bounds: TabletopMath.VolumeBounds,
        elevOverride: TabletopDragPreview.ElevateNode?,
        yawOverride: TabletopDragPreview.RotateNodeYaw?,
        selectionAdjustExpanded: Boolean,
    ) {
        if (attachmentPool.isEmpty()) return
        val editId = state.editingNodeId
        val editNode = editId?.let { id -> nodes.firstOrNull { it.id == id } }

        // 槽位 0：文本 / 便签行内编辑框（与槽位 1 互斥）
        if (editNode != null && editNode.tabletopKind?.isText == true) {
            lockedAdjustCapsuleAnchor = null
            val (wx, wz) = TabletopMath.canvasToWorld(editNode.frame.centerX, editNode.frame.centerY, view)
            if (!isWorldPointInsideDeck(wx, wz, bounds)) {
                attachmentPool.forEach { it.enabled = false }
                return
            }

            val elev = if (elevOverride != null && elevOverride.nodeId == editNode.id) {
                elevOverride.elevationMeters
            } else {
                editNode.tabletopElevation.toFloat()
            }.coerceIn(0f, TabletopMath.MAX_ELEVATION_M)

            val yawDeg = if (yawOverride != null && yawOverride.nodeId == editNode.id) {
                yawOverride.yawDeg
            } else {
                editNode.tabletopYaw.toFloat()
            }

            val slot = attachmentPool[0]
            slot.enabled = true
            val panelHeightY = if (editNode.tabletopPose == TabletopPose.UPRIGHT) {
                val hMeters = (editNode.height * TabletopMath.BASE_METERS_PER_UNIT * view.zoom).toFloat()
                elev + hMeters * 0.5f + 0.12f
            } else {
                elev + 0.14f
            }
            slot.setTransform(
                position = Vector3(wx, panelHeightY, wz),
                quaternion = axisAngleY(yawDeg) * axisAngleX(-18f),
                scale = Vector3(1f, 1f, 1f),
            )
            for (i in 1 until attachmentPool.size) {
                attachmentPool[i].enabled = false
            }
            return
        }

        attachmentPool[0].enabled = false
        if (attachmentPool.size < 2) return
        val slot1 = attachmentPool[1]

        // 槽位 1：选中对象上方就近操作胶囊（空闲、拖拽预览或非 SELECT 模式强制隐藏）
        if (state.selectedNodeIds.isEmpty() ||
            state.liveDragPreview != null ||
            state.toolMode != CanvasDrawTool.SELECT
        ) {
            lockedAdjustCapsuleAnchor = null
            slot1.enabled = false
            return
        }

        val visibleSelected = nodes.mapNotNull { node ->
            if (node.id !in state.selectedNodeIds) return@mapNotNull null
            if (node.tabletopKind == null) return@mapNotNull null
            val (wx, wz) = TabletopMath.canvasToWorld(node.frame.centerX, node.frame.centerY, view)
            if (!isWorldPointInsideDeck(wx, wz, bounds)) return@mapNotNull null
            Triple(node, wx, wz)
        }
        if (visibleSelected.isEmpty()) {
            lockedAdjustCapsuleAnchor = null
            slot1.enabled = false
            return
        }

        val viewSig = Triple(view.cx, view.cz, view.zoom)
        val locked = if (selectionAdjustExpanded) lockedAdjustCapsuleAnchor else null
        val placement = if (
            locked != null &&
            locked.selectedIds == state.selectedNodeIds &&
            abs(locked.tiltDeg - currentTiltDeg) < 1e-3f &&
            locked.viewSig == viewSig &&
            locked.bounds.approxEquals(bounds)
        ) {
            locked.placement
        } else {
            val primaryId = state.primarySelectedId
            val anchorX: Float
            val anchorZ: Float
            val desiredY: Float
            if (visibleSelected.size == 1) {
                val (node, wx, wz) = visibleSelected[0]
                anchorX = wx
                anchorZ = wz
                val kind = node.tabletopKind
                val elev = when {
                    kind == CanvasTabletopKind.GROUP -> 0f
                    elevOverride != null && elevOverride.nodeId == node.id -> elevOverride.elevationMeters
                    else -> node.tabletopElevation.toFloat()
                }.coerceIn(0f, TabletopMath.MAX_ELEVATION_M)
                val topLocal = nodeRecords[node.id]?.lastTopLocalY ?: 0.02f
                desiredY = if (kind != CanvasTabletopKind.GROUP) {
                    elev + topLocal + 0.115f
                } else {
                    elev + topLocal + 0.045f
                }
            } else {
                var minX = Float.POSITIVE_INFINITY
                var maxX = Float.NEGATIVE_INFINITY
                var minZ = Float.POSITIVE_INFINITY
                var maxZ = Float.NEGATIVE_INFINITY
                var maxTop = 0.06f
                for ((node, wx, wz) in visibleSelected) {
                    if (wx < minX) minX = wx
                    if (wx > maxX) maxX = wx
                    if (wz < minZ) minZ = wz
                    if (wz > maxZ) maxZ = wz
                    val kind = node.tabletopKind
                    val elev = when {
                        kind == CanvasTabletopKind.GROUP -> 0f
                        elevOverride != null && elevOverride.nodeId == node.id -> elevOverride.elevationMeters
                        else -> node.tabletopElevation.toFloat()
                    }.coerceIn(0f, TabletopMath.MAX_ELEVATION_M)
                    val topLocal = nodeRecords[node.id]?.lastTopLocalY ?: 0.02f
                    val clearance = if (node.id == primaryId && kind != CanvasTabletopKind.GROUP) 0.115f else 0.06f
                    maxTop = max(maxTop, elev + topLocal + clearance)
                }
                anchorX = (minX + maxX) * 0.5f
                anchorZ = (minZ + maxZ) * 0.5f
                desiredY = maxTop
            }

            val hasAdjustableModel = visibleSelected.any { (n, _, _) ->
                n.tabletopKind == CanvasTabletopKind.MODEL && n.id !in state.modelLoadErrors
            }
            val reserveM = when {
                !selectionAdjustExpanded -> 0.05f
                hasAdjustableModel -> 0.185f
                else -> 0.14f
            }
            val computed = TabletopMath.computeSelectionCapsulePlacement(
                anchorWorldX = anchorX,
                anchorWorldZ = anchorZ,
                desiredWorldY = desiredY,
                worldYawDeg = 0f,
                tiltDeg = currentTiltDeg,
                panelHeightReserveM = reserveM,
                bounds = bounds,
            )
            lockedAdjustCapsuleAnchor = if (selectionAdjustExpanded) {
                LockedCapsuleAnchor(
                    selectedIds = state.selectedNodeIds.toSet(),
                    tiltDeg = currentTiltDeg,
                    viewSig = viewSig,
                    bounds = bounds,
                    placement = computed,
                )
            } else {
                null
            }
            computed
        }
        slot1.enabled = true
        slot1.setTransform(
            position = Vector3(placement.worldX, placement.worldY, placement.worldZ),
            quaternion = axisAngleY(placement.localYawDeg) * axisAngleX(placement.localPitchDeg),
            scale = Vector3.ONE,
        )
    }

    private fun probeStereoAsync(
        cacheKey: String,
        file: java.io.File,
        onStereoProbed: () -> Unit,
    ) {
        if (cacheKey in stereoStatusCache || cacheKey in stereoProbeInFlight) return
        stereoProbeInFlight += cacheKey
        coroutineScope.launch {
            val isStereo = withContext(Dispatchers.IO) {
                runCatching { StereoDisplayCache.isStereoCached(file) }.getOrDefault(false)
            }
            withContext(Dispatchers.Main) {
                if (!isDisposed) {
                    stereoProbeInFlight -= cacheKey
                    val prev = stereoStatusCache.put(cacheKey, isStereo)
                    if (isStereo && prev != true) {
                        onStereoProbed()
                    }
                }
            }
        }
    }

    private fun isWorldPointInsideDeck(
        wx: Float,
        wz: Float,
        bounds: TabletopMath.VolumeBounds = TabletopMath.VolumeBounds.DEFAULT,
    ): Boolean = TabletopMath.isInsideDeck(wx, wz, bounds.halfDeckX, bounds.halfDeckZ)

    private fun closePendingMeshes() {
        if (pendingCloseMeshes.isEmpty()) return
        for (mesh in pendingCloseMeshes) {
            runCatching { mesh.close() }
        }
        pendingCloseMeshes.clear()
    }

    fun dispose() {
        if (isDisposed) return
        isDisposed = true

        attachmentPool.forEach { slot ->
            slot.enabled = false
            slot.removeFromParent()
        }
        attachmentPool = emptyList()

        nodeRecords.values.toList().forEach { it.dispose() }
        nodeRecords.clear()

        groupPlaques.values.toList().forEach { it.dispose(textureCache) }
        groupPlaques.clear()

        edgePlaques.values.toList().forEach { it.dispose(textureCache) }
        edgePlaques.clear()

        groundDotGridRoot.components.remove(ModelComponent::class.java)
        groundGroupsRoot.components.remove(ModelComponent::class.java)
        groundStrokesRoot.components.remove(ModelComponent::class.java)
        groundEdgesRoot.components.remove(ModelComponent::class.java)
        tableBaseVisual.components.remove(ModelComponent::class.java)
        volumeBoundsEntity.components.remove(ModelComponent::class.java)

        dotGridMesh?.let { runCatching { it.close() } }
        dotGridMesh = null
        groupsMesh?.let { runCatching { it.close() } }
        groupsMesh = null
        strokesMesh?.let { runCatching { it.close() } }
        strokesMesh = null
        edgesMesh?.let { runCatching { it.close() } }
        edgesMesh = null
        volumeBoundsMesh?.let { runCatching { it.close() } }
        volumeBoundsMesh = null
        closePendingMeshes()

        deckTextureKey?.let { textureCache.release(it) }
        deckTextureKey = null
        deckMaterial?.let { runCatching { it.close() } }
        deckMaterial = null

        entityToTarget.clear()
        lockedAdjustCapsuleAnchor = null

        rootEntity.removeFromParent()
        runCatching { rootEntity.destroy(true) }

        textureCache.disposeAll()
        meshResources.dispose()
    }

    // —— 内部实体记录 ——

    private inner class PlaqueRecord(
        name: String,
        parent: Entity,
        bias: Float,
    ) {
        val entity = Entity().apply {
            setName(name)
            components.set(SortAsUIElementComponent(bias))
        }
        private var material: UnlitMaterial? = null
        private var textureKey: String? = null
        var texWidthPx: Int = 128
            private set
        var texHeightPx: Int = 48
            private set

        init {
            parent.addChild(entity)
        }

        fun bindTexture(
            cache: TabletopTextureCache,
            key: String,
            createBitmap: () -> android.graphics.Bitmap,
        ) {
            if (textureKey == key && material != null) return
            val entry = cache.acquireOrCreate(key, createBitmap)
            texWidthPx = entry.widthPx
            texHeightPx = entry.heightPx
            val tex = entry.texture
            val mat = material
            if (mat == null) {
                val created = TabletopMeshBuilder.createCardMaterial(tex).apply { toGlobal() }
                material = created
                entity.components.set(ModelComponent(meshResources.cardQuadFlat, created))
            } else {
                mat.setBaseColorTexture(tex)
            }
            textureKey?.takeIf { it != key }?.let { cache.release(it) }
            textureKey = key
        }

        fun dispose(cache: TabletopTextureCache) {
            entity.components.remove(ModelComponent::class.java)
            textureKey?.let { cache.release(it) }
            textureKey = null
            material?.let { runCatching { it.close() } }
            material = null
            entity.removeFromParent()
            runCatching { entity.destroy(true) }
        }
    }

    private inner class NodeRecord(val nodeId: String) {
        val root = Entity().apply { setName("tabletop.node.$nodeId") }
        private var cardVisual: Entity? = null
        var cardMaterial: UnlitMaterial? = null
            private set
        private var cardTexKey: String? = null

        private var presetModelEntity: Entity? = null
        private var aiPlinthEntity: Entity? = null
        private var aiCrystalEntity: Entity? = null
        private var plaqueEntity: Entity? = null
        private var plaqueMaterial: UnlitMaterial? = null
        private var plaqueTexKey: String? = null
        private var plaqueW = 128
        private var plaqueH = 48

        private var errorPlaqueEntity: Entity? = null
        private var errorMaterial: UnlitMaterial? = null
        private var errorTexKey: String? = null

        var loadedModelEntity: Entity? = null
            private set
        private val loadedEntityIds = ArrayList<Long>()
        var loadedSignature: Any? = null
            private set
        var loadingSignature: Any? = null
            private set
        private var loadJob: Job? = null
        var loadedBaseBoundsSize: Vector3? = null
            private set
        var desiredModelScale: Float = 1.0f
        var loadedCollisionCount: Int = 0
            private set

        private var dropLineEntity: Entity? = null
        private var floorDotEntity: Entity? = null
        private var elevationHandleEntity: Entity? = null
        private var yawArcHandleEntity: Entity? = null
        private var scaleHandleEntity: Entity? = null
        var lastTopLocalY: Float = 0.02f

        private var lastColliderSize: Vector3? = null
        private var lastColliderY: Float? = null
        private var lastColliderHover: Boolean? = null
        private var lastGroupColliderKey: Pair<Float, Float>? = null

        init {
            entityToTarget[root.id] = HitTarget.Node(nodeId)
        }

        fun ensureCardVisualEntity(): Entity {
            cardVisual?.let { return it }
            val e = Entity().apply { setName("tabletop.card.$nodeId") }
            root.addChild(e)
            entityToTarget[e.id] = HitTarget.Node(nodeId)
            cardVisual = e
            return e
        }

        fun bindCardTexture(key: String, createBitmap: () -> android.graphics.Bitmap) {
            if (cardTexKey == key && cardMaterial != null) return
            val entry = textureCache.acquireOrCreate(key, createBitmap)
            val tex = entry.texture
            val existing = cardMaterial
            if (existing == null) {
                cardMaterial = TabletopMeshBuilder.createCardMaterial(tex).apply { toGlobal() }
            } else {
                existing.setBaseColorTexture(tex)
            }
            cardTexKey?.takeIf { it != key }?.let { textureCache.release(it) }
            cardTexKey = key
        }

        fun clearCardVisual() {
            cardVisual?.let { e ->
                e.components.remove(ModelComponent::class.java)
                entityToTarget.remove(e.id)
                e.removeFromParent()
                runCatching { e.destroy(true) }
            }
            cardVisual = null
            cardTexKey?.let { textureCache.release(it) }
            cardTexKey = null
            cardMaterial?.let { runCatching { it.close() } }
            cardMaterial = null
        }

        fun clearCardAndModelVisuals() {
            clearCardVisual()
            clearPresetOrAiVisuals()
            clearLoadedModel()
        }

        fun clearPresetOrAiVisuals() {
            clearPresetModelEntity()
            clearAiEntities()
            clearPlaque()
            clearErrorPlaque()
        }

        fun ensurePresetModelEntity(): Entity {
            presetModelEntity?.let { return it }
            val e = Entity().apply { setName("tabletop.preset.$nodeId") }
            root.addChild(e)
            entityToTarget[e.id] = HitTarget.Node(nodeId)
            presetModelEntity = e
            return e
        }

        fun clearPresetModelEntity() {
            presetModelEntity?.let { e ->
                e.components.remove(ModelComponent::class.java)
                entityToTarget.remove(e.id)
                e.removeFromParent()
                runCatching { e.destroy(true) }
            }
            presetModelEntity = null
        }

        fun ensureAiPlinthEntity(): Entity {
            aiPlinthEntity?.let { return it }
            val e = Entity().apply { setName("tabletop.aiPlinth.$nodeId") }
            root.addChild(e)
            entityToTarget[e.id] = HitTarget.Node(nodeId)
            aiPlinthEntity = e
            return e
        }

        fun ensureAiCrystalEntity(): Entity {
            aiCrystalEntity?.let { return it }
            val e = Entity().apply { setName("tabletop.aiCrystal.$nodeId") }
            root.addChild(e)
            entityToTarget[e.id] = HitTarget.Node(nodeId)
            aiCrystalEntity = e
            return e
        }

        fun clearAiEntities() {
            aiPlinthEntity?.let { e ->
                e.components.remove(ModelComponent::class.java)
                entityToTarget.remove(e.id)
                e.removeFromParent()
                runCatching { e.destroy(true) }
            }
            aiPlinthEntity = null
            aiCrystalEntity?.let { e ->
                e.components.remove(ModelComponent::class.java)
                entityToTarget.remove(e.id)
                e.removeFromParent()
                runCatching { e.destroy(true) }
            }
            aiCrystalEntity = null
        }

        fun syncModelPlaque(
            key: String,
            zOffset: Float,
            yOffset: Float,
            scaleFactor: Float,
            createBitmap: () -> android.graphics.Bitmap,
        ) {
            val e = plaqueEntity ?: Entity().apply {
                setName("tabletop.modelPlaque.$nodeId")
                root.addChild(this)
                entityToTarget[id] = HitTarget.Node(nodeId)
            }.also { plaqueEntity = it }

            if (plaqueTexKey != key || plaqueMaterial == null) {
                val entry = textureCache.acquireOrCreate(key, createBitmap)
                plaqueW = entry.widthPx
                plaqueH = entry.heightPx
                val tex = entry.texture
                val mat = plaqueMaterial
                if (mat == null) {
                    val created = TabletopMeshBuilder.createCardMaterial(tex).apply { toGlobal() }
                    plaqueMaterial = created
                    e.components.set(ModelComponent(meshResources.cardQuadUpright, created))
                } else {
                    mat.setBaseColorTexture(tex)
                }
                plaqueTexKey?.takeIf { it != key }?.let { textureCache.release(it) }
                plaqueTexKey = key
            }

            val wM = ((plaqueW / TabletopRasterizer.PIXELS_PER_DP) * 0.00045f * scaleFactor).coerceIn(0.05f, 0.18f)
            val hM = wM * (plaqueH.toFloat() / max(1, plaqueW))
            e.setTransform(
                position = Vector3(0f, yOffset, zOffset),
                quaternion = axisAngleX(-22f),
                scale = Vector3(wM, hM, 1f),
            )
        }

        fun clearPlaque() {
            plaqueEntity?.let { e ->
                e.components.remove(ModelComponent::class.java)
                entityToTarget.remove(e.id)
                e.removeFromParent()
                runCatching { e.destroy(true) }
            }
            plaqueEntity = null
            plaqueTexKey?.let { textureCache.release(it) }
            plaqueTexKey = null
            plaqueMaterial?.let { runCatching { it.close() } }
            plaqueMaterial = null
        }

        fun syncErrorPlaque(key: String, detail: String, tone: CanvasTone) {
            val e = errorPlaqueEntity ?: Entity().apply {
                setName("tabletop.modelError.$nodeId")
                root.addChild(this)
                entityToTarget[id] = HitTarget.Node(nodeId)
            }.also { errorPlaqueEntity = it }

            if (errorTexKey != key || errorMaterial == null) {
                val entry = textureCache.acquireOrCreate(key) {
                    TabletopRasterizer.rasterizeErrorPlaque(detail = detail, tone = tone)
                }
                val tex = entry.texture
                val mat = errorMaterial
                if (mat == null) {
                    val created = TabletopMeshBuilder.createCardMaterial(tex).apply { toGlobal() }
                    errorMaterial = created
                    e.components.set(ModelComponent(meshResources.cardQuadUpright, created))
                } else {
                    mat.setBaseColorTexture(tex)
                }
                errorTexKey?.takeIf { it != key }?.let { textureCache.release(it) }
                errorTexKey = key
            }
            e.setTransform(
                position = Vector3(0f, 0.042f, 0f),
                quaternion = axisAngleX(-15f),
                scale = Vector3(0.18f, 0.07f, 1f),
            )
        }

        fun clearErrorPlaque() {
            errorPlaqueEntity?.let { e ->
                e.components.remove(ModelComponent::class.java)
                entityToTarget.remove(e.id)
                e.removeFromParent()
                runCatching { e.destroy(true) }
            }
            errorPlaqueEntity = null
            errorTexKey?.let { textureCache.release(it) }
            errorTexKey = null
            errorMaterial?.let { runCatching { it.close() } }
            errorMaterial = null
        }

        fun startAsyncModelLoad(
            state: TabletopState,
            id: String,
            relPath: String,
            signature: Any,
        ) {
            loadJob?.cancel()
            loadingSignature = signature
            val file = state.repo.files.file(relPath)
            loadJob = coroutineScope.launch {
                val result = TabletopModelLoader.loadModel(
                    file = file,
                    userScale = 1.0f,
                    targetMaxExtentM = TabletopModelLoader.DEFAULT_TARGET_MAX_EXTENT_M,
                    entityName = "tabletop.fileModel.$id",
                    isDisposed = { isDisposed || !isActive || nodeRecords[id] !== this@NodeRecord },
                )
                withContext(Dispatchers.Main.immediate) {
                    if (isDisposed || nodeRecords[id] !== this@NodeRecord || loadingSignature != signature) {
                        if (result is ModelLoadResult.Success) {
                            runCatching { result.entity.destroy(true) }
                        }
                        return@withContext
                    }
                    loadingSignature = null
                    loadedSignature = signature
                    when (result) {
                        is ModelLoadResult.Success -> {
                            clearLoadedModel()
                            clearAiEntities()
                            clearErrorPlaque()
                            val scale = desiredModelScale
                            val scaledBounds = Vector3(
                                result.boundsSize.x * scale,
                                result.boundsSize.y * scale,
                                result.boundsSize.z * scale,
                            )
                            result.entity.setTransform(scale = Vector3(scale, scale, scale))
                            loadedBaseBoundsSize = result.boundsSize
                            loadedCollisionCount = result.collisionShapeCount
                            loadedModelEntity = result.entity
                            lastTopLocalY = max(0.06f, scaledBounds.y)
                            root.addChild(result.entity)
                            registerSubtreeTarget(result.entity, HitTarget.Node(id))
                            state.clearModelLoadError(id)
                            if (result.collisionShapeCount <= 0) {
                                updateBoxCollider(
                                    size = Vector3(
                                        max(0.05f, scaledBounds.x),
                                        max(0.05f, scaledBounds.y),
                                        max(0.05f, scaledBounds.z),
                                    ),
                                    centerY = scaledBounds.y * 0.5f,
                                    withHover = true,
                                )
                            } else {
                                clearCollider()
                            }
                            if (elevationHandleEntity?.selfEnabled == true) {
                                elevationHandleEntity?.setTransform(
                                    position = Vector3(0f, lastTopLocalY + 0.052f, 0f),
                                    quaternion = Quat.identity(),
                                    scale = Vector3.ONE,
                                )
                            }
                        }
                        is ModelLoadResult.Failure -> {
                            clearLoadedModel()
                            clearAiEntities()
                            loadedBaseBoundsSize = null
                            loadedCollisionCount = 0
                            state.reportModelLoadError(id, result.reason)
                            Log.w(TAG, "加载沙盘模型失败($id): ${result.reason}", result.cause)
                        }
                    }
                }
            }
        }

        private fun registerSubtreeTarget(entity: Entity, target: HitTarget) {
            entityToTarget[entity.id] = target
            loadedEntityIds += entity.id
            val children = runCatching { entity.getChildren() }.getOrNull() ?: return
            for (child in children) {
                registerSubtreeTarget(child, target)
            }
        }

        fun clearLoadedModel() {
            loadJob?.cancel()
            loadJob = null
            loadingSignature = null
            loadedEntityIds.forEach { entityToTarget.remove(it) }
            loadedEntityIds.clear()
            loadedModelEntity?.let { e ->
                e.removeFromParent()
                runCatching { e.destroy(true) }
            }
            loadedModelEntity = null
            loadedBaseBoundsSize = null
            loadedCollisionCount = 0
        }

        fun updateBoxCollider(size: Vector3, centerY: Float, withHover: Boolean) {
            if (lastColliderSize == size && lastColliderY == centerY && lastColliderHover == withHover) return
            lastColliderSize = size
            lastColliderY = centerY
            lastColliderHover = withHover
            lastGroupColliderKey = null
            val shape = ShapeResource.createBox(size).offsetByTranslation(Vector3(0f, centerY, 0f))
            root.components.set(CollisionComponent(listOf(shape), PhysicsMaterialResource()))
            if (root.components.get<InteractableComponent>() == null) {
                root.components.set(InteractableComponent())
            }
            if (withHover) {
                if (root.components.get<HoverEffectComponent>() == null) {
                    root.components.set(HoverEffectComponent())
                }
            } else {
                root.components.remove(HoverEffectComponent::class.java)
            }
        }

        /**
         * 为分组框构建空心边框 + 顶部标签带碰撞体：框内空白区域不设碰撞体，归还空白桌面单手平移。
         */
        fun updateGroupFrameCollider(widthM: Float, heightM: Float) {
            val key = widthM to heightM
            if (lastGroupColliderKey == key && lastColliderSize == null) return
            lastGroupColliderKey = key
            lastColliderSize = null
            lastColliderY = null
            lastColliderHover = null
            val shapes = if (widthM <= 0.09f || heightM <= 0.11f) {
                listOf(
                    ShapeResource.createBox(Vector3(widthM, 0.004f, heightM))
                        .offsetByTranslation(Vector3(0f, 0.001f, 0f)),
                )
            } else {
                val headerDepth = min(0.060f, heightM * 0.30f)
                val rim = 0.032f
                val halfW = widthM * 0.5f
                val halfD = heightM * 0.5f
                val cy = 0.001f
                val sideDepth = (heightM - headerDepth - rim).coerceAtLeast(0.01f)
                val sideCenterZ = -halfD + headerDepth + sideDepth * 0.5f
                listOf(
                    ShapeResource.createBox(Vector3(widthM, 0.006f, headerDepth))
                        .offsetByTranslation(Vector3(0f, cy, -halfD + headerDepth * 0.5f)),
                    ShapeResource.createBox(Vector3(widthM, 0.006f, rim))
                        .offsetByTranslation(Vector3(0f, cy, halfD - rim * 0.5f)),
                    ShapeResource.createBox(Vector3(rim, 0.006f, sideDepth))
                        .offsetByTranslation(Vector3(-halfW + rim * 0.5f, cy, sideCenterZ)),
                    ShapeResource.createBox(Vector3(rim, 0.006f, sideDepth))
                        .offsetByTranslation(Vector3(halfW - rim * 0.5f, cy, sideCenterZ)),
                )
            }
            root.components.set(CollisionComponent(shapes, PhysicsMaterialResource()))
            if (root.components.get<InteractableComponent>() == null) {
                root.components.set(InteractableComponent())
            }
            root.components.remove(HoverEffectComponent::class.java)
        }

        fun clearCollider() {
            if (lastColliderSize == null && lastGroupColliderKey == null) return
            lastColliderSize = null
            lastColliderY = null
            lastColliderHover = null
            lastGroupColliderKey = null
            root.components.remove(CollisionComponent::class.java)
            root.components.remove(HoverEffectComponent::class.java)
        }

        fun syncElevationAnchor(visible: Boolean, elevation: Float) {
            if (!visible) {
                dropLineEntity?.enabled = false
                floorDotEntity?.enabled = false
                return
            }
            val line = dropLineEntity ?: Entity().apply {
                setName("tabletop.dropLine.$nodeId")
                components.set(ModelComponent(meshResources.dropLineMesh, meshResources.dropLineMaterial))
                root.addChild(this)
            }.also { dropLineEntity = it }

            val dot = floorDotEntity ?: Entity().apply {
                setName("tabletop.floorDot.$nodeId")
                components.set(ModelComponent(meshResources.floorDotMesh, meshResources.dropLineMaterial))
                root.addChild(this)
            }.also { floorDotEntity = it }

            line.enabled = true
            line.setTransform(
                position = Vector3(0f, -elevation, 0f),
                quaternion = Quat.identity(),
                scale = Vector3(1f, elevation, 1f),
            )
            dot.enabled = true
            dot.setTransform(
                position = Vector3(0f, -elevation + 0.0038f, 0f),
                quaternion = Quat.identity(),
                scale = Vector3.ONE,
            )
        }

        fun syncHandles(
            show: Boolean,
            topLocalY: Float,
            elevation: Float,
            activeHandle: TabletopActiveHandle,
            yawArcScale: Float = 1f,
            showScaleHandle: Boolean = false,
            horizontalRadiusM: Float = 0f,
            nodeYawDeg: Float = 0f,
        ) {
            if (!show) {
                elevationHandleEntity?.enabled = false
                yawArcHandleEntity?.enabled = false
                scaleHandleEntity?.enabled = false
                return
            }
            val elevMat = if (activeHandle == TabletopActiveHandle.ELEVATION) {
                meshResources.handleActiveMaterial
            } else {
                meshResources.handleMaterial
            }
            val elevHandle = elevationHandleEntity ?: Entity().apply {
                setName("tabletop.elevHandle.$nodeId")
                components.set(ModelComponent(meshResources.elevationHandleMesh, elevMat))
                components.set(
                    CollisionComponent(
                        listOf(ShapeResource.createBox(Vector3(0.06f, 0.075f, 0.06f))),
                        PhysicsMaterialResource(),
                    ),
                )
                components.set(InteractableComponent())
                components.set(HoverEffectComponent())
                root.addChild(this)
                entityToTarget[id] = HitTarget.ElevationHandle(nodeId)
            }.also { elevationHandleEntity = it }
            elevHandle.enabled = true
            elevHandle.components.get<ModelComponent>()?.materials?.set(0, elevMat)
            elevHandle.setTransform(
                position = Vector3(0f, topLocalY + 0.052f, 0f),
                quaternion = Quat.identity(),
                scale = Vector3.ONE,
            )

            val yawMat = if (activeHandle == TabletopActiveHandle.YAW) {
                meshResources.handleActiveMaterial
            } else {
                meshResources.handleMaterial
            }
            val yawHandle = yawArcHandleEntity ?: Entity().apply {
                setName("tabletop.yawHandle.$nodeId")
                components.set(ModelComponent(meshResources.yawArcMesh, yawMat))
                components.set(
                    CollisionComponent(
                        buildList {
                            val arcRadius = 0.098f
                            for (i in 0 until 11) {
                                val rad = (-135f + i * 27f) * (PI / 180.0)
                                val sx = arcRadius * sin(rad).toFloat()
                                val sz = arcRadius * cos(rad).toFloat()
                                add(
                                    ShapeResource.createSphere(0.032f)
                                        .offsetByTranslation(Vector3(sx, 0.006f, sz)),
                                )
                            }
                            add(
                                ShapeResource.createSphere(0.024f)
                                    .offsetByTranslation(Vector3(0f, 0.006f, 0.114f)),
                            )
                        },
                        PhysicsMaterialResource(),
                    ),
                )
                components.set(InteractableComponent())
                components.set(HoverEffectComponent())
                root.addChild(this)
                entityToTarget[id] = HitTarget.YawHandle(nodeId)
            }.also { yawArcHandleEntity = it }
            yawHandle.enabled = true
            yawHandle.components.get<ModelComponent>()?.materials?.set(0, yawMat)
            yawHandle.setTransform(
                position = Vector3(0f, -elevation + 0.0046f, 0f),
                quaternion = Quat.identity(),
                scale = Vector3(yawArcScale, 1f, yawArcScale),
            )

            if (!showScaleHandle) {
                scaleHandleEntity?.enabled = false
            } else {
                val scaleMat = if (activeHandle == TabletopActiveHandle.SCALE) {
                    meshResources.scaleHandleActiveMaterial
                } else {
                    meshResources.scaleHandleMaterial
                }
                val scaleHandle = scaleHandleEntity ?: Entity().apply {
                    setName("tabletop.scaleHandle.$nodeId")
                    components.set(ModelComponent(meshResources.scaleHandleMesh, scaleMat))
                    components.set(
                        CollisionComponent(
                            listOf(ShapeResource.createSphere(0.044f)),
                            PhysicsMaterialResource(),
                        ),
                    )
                    components.set(InteractableComponent())
                    components.set(HoverEffectComponent())
                    root.addChild(this)
                    entityToTarget[id] = HitTarget.ScaleHandle(nodeId)
                }.also { scaleHandleEntity = it }
                scaleHandle.enabled = true
                scaleHandle.components.get<ModelComponent>()?.materials?.set(0, scaleMat)
                val diag = (horizontalRadiusM * 0.85f + 0.036f).coerceIn(0.068f, 0.34f)
                val handleY = (topLocalY * 0.72f).coerceIn(0.055f, 0.32f)
                val localPos = TabletopMath.rotateAroundY(
                    TabletopMath.Vec3(diag, handleY, diag * 0.75f),
                    -nodeYawDeg,
                )
                scaleHandle.setTransform(
                    position = Vector3(localPos.x, localPos.y, localPos.z),
                    quaternion = axisAngleY(-nodeYawDeg) * axisAngleX(20f) * axisAngleZ(-45f),
                    scale = Vector3.ONE,
                )
            }
        }

        fun dispose() {
            clearCardAndModelVisuals()
            dropLineEntity?.let { e ->
                e.components.remove(ModelComponent::class.java)
                e.removeFromParent()
                runCatching { e.destroy(true) }
            }
            dropLineEntity = null
            floorDotEntity?.let { e ->
                e.components.remove(ModelComponent::class.java)
                e.removeFromParent()
                runCatching { e.destroy(true) }
            }
            floorDotEntity = null
            elevationHandleEntity?.let { e ->
                entityToTarget.remove(e.id)
                e.components.remove(ModelComponent::class.java)
                e.removeFromParent()
                runCatching { e.destroy(true) }
            }
            elevationHandleEntity = null
            yawArcHandleEntity?.let { e ->
                entityToTarget.remove(e.id)
                e.components.remove(ModelComponent::class.java)
                e.removeFromParent()
                runCatching { e.destroy(true) }
            }
            yawArcHandleEntity = null
            scaleHandleEntity?.let { e ->
                entityToTarget.remove(e.id)
                e.components.remove(ModelComponent::class.java)
                e.removeFromParent()
                runCatching { e.destroy(true) }
            }
            scaleHandleEntity = null

            entityToTarget.remove(root.id)
            root.removeFromParent()
            runCatching { root.destroy(true) }
        }
    }

    private data class NodeVisualMetrics(val topY: Float, val horizontalRadiusM: Float)

    private data class LockedCapsuleAnchor(
        val selectedIds: Set<String>,
        val tiltDeg: Float,
        val viewSig: Triple<Double, Double, Double>,
        val bounds: TabletopMath.VolumeBounds,
        val placement: TabletopMath.SelectionCapsulePlacement,
    )

    private data class QuadKey<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

    companion object {
        private const val TAG = "TabletopScene"
        const val MAX_ATTACHMENT_PANELS = 2
    }
}

private fun Entity.setMeshAndMaterial(
    mesh: MeshResource,
    material: com.pico.spatial.core.ecs.resource.Material,
) {
    val mc = components.get<ModelComponent>()
    if (mc != null) {
        mc.mesh = mesh
        if (mc.materials.size > 0) {
            mc.materials[0] = material
        } else {
            mc.materials.add(material)
        }
    } else {
        components.set(ModelComponent(mesh, material))
    }
}

private fun Entity.setTransform(
    position: Vector3 = Vector3.ZERO,
    quaternion: Quat = Quat.identity(),
    scale: Vector3 = Vector3.ONE,
) {
    val tc = components.get<TransformComponent>()
    if (tc != null) {
        tc.position = position
        tc.quaternion = quaternion
        tc.scaleVector = scale
    } else {
        components.set(TransformComponent(position, quaternion, scale))
    }
}

private fun axisAngleX(deg: Float): Quat {
    if (abs(deg) < 1e-5f) return Quat.identity()
    val rad = (deg * (PI / 180.0)).toFloat()
    return Quat(Vector3(1f, 0f, 0f), rad)
}

private fun axisAngleY(deg: Float): Quat {
    if (abs(deg) < 1e-5f) return Quat.identity()
    val rad = (deg * (PI / 180.0)).toFloat()
    return Quat(Vector3(0f, 1f, 0f), rad)
}

private fun axisAngleZ(deg: Float): Quat {
    if (abs(deg) < 1e-5f) return Quat.identity()
    val rad = (deg * (PI / 180.0)).toFloat()
    return Quat(Vector3(0f, 0f, 1f), rad)
}
