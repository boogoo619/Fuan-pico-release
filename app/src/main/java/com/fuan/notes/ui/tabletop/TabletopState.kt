package com.fuan.notes.ui.tabletop

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.fuan.notes.app.Fuan
import com.fuan.notes.core.canvas.CanvasColors
import com.fuan.notes.core.canvas.CanvasContrast
import com.fuan.notes.core.canvas.CanvasDoc
import com.fuan.notes.core.canvas.CanvasDrawTool
import com.fuan.notes.core.canvas.CanvasEdits
import com.fuan.notes.core.canvas.CanvasItemKind
import com.fuan.notes.core.canvas.CanvasNode
import com.fuan.notes.core.canvas.CanvasPoint
import com.fuan.notes.core.canvas.CanvasRect
import com.fuan.notes.core.canvas.CanvasSize
import com.fuan.notes.core.canvas.CanvasSizes
import com.fuan.notes.core.canvas.CanvasTabletopKind
import com.fuan.notes.core.canvas.CanvasTone
import com.fuan.notes.core.canvas.StrokeDrawing
import com.fuan.notes.core.canvas.StrokeSmoothing
import com.fuan.notes.core.canvas.TabletopEdits
import com.fuan.notes.core.canvas.TabletopMath
import com.fuan.notes.core.canvas.TabletopModelSpec
import com.fuan.notes.core.canvas.TabletopPose
import com.fuan.notes.core.canvas.TabletopPresetModel
import com.fuan.notes.core.canvas.TabletopStroke
import com.fuan.notes.core.canvas.TabletopView
import com.fuan.notes.core.canvas.tabletopElevation
import com.fuan.notes.core.canvas.tabletopFitAllBounds
import com.fuan.notes.core.canvas.tabletopKind
import com.fuan.notes.core.canvas.tabletopModelScale
import com.fuan.notes.core.canvas.tabletopNodes
import com.fuan.notes.core.canvas.tabletopPose
import com.fuan.notes.core.canvas.tabletopStrokes
import com.fuan.notes.core.canvas.tabletopYaw
import com.fuan.notes.core.canvas.withTabletopProps
import com.fuan.notes.core.settings.CanvasTheme
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.data.CanvasDocument
import com.fuan.notes.data.CanvasDrawPrefs
import com.fuan.notes.data.VaultEvent
import com.fuan.notes.data.VaultRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** 当前交互手柄高亮种类。 */
enum class TabletopActiveHandle {
    NONE,
    ELEVATION,
    YAW,
    SCALE,
}

/** 60–90 FPS 交互中尚未提交撤销栈的实时预览态。 */
sealed interface TabletopDragPreview {
    data class MoveNodes(
        val movingIds: Set<String>,
        val dxCanvas: Double,
        val dzCanvas: Double,
    ) : TabletopDragPreview

    data class ElevateNode(
        val nodeId: String,
        val elevationMeters: Float,
    ) : TabletopDragPreview

    data class RotateNodeYaw(
        val nodeId: String,
        val yawDeg: Float,
    ) : TabletopDragPreview

    data class ScaleModel(
        val nodeId: String,
        val scale: Double,
    ) : TabletopDragPreview
}

/**
 * 桌面沙盘窗口的状态持有者（SPEC §4, §5, §6, §8 M3）。
 *
 * - 与 2D 垂直白板共享同一 [CanvasDocument] 单例与撤销栈；
 * - 遵守**相机非脏契约**：若文件初始不含 `fuan.tableView`，仅在内存中按内容包围盒居中初始化
 *   [view]，绝不调用 `document.updateTableView(...)`，直到用户实际平移/缩放/旋转/切倾角；
 * - 所有写入内容的动作均校验 `!document.aiLocked`，确保与画布 AI 互斥锁定一致。
 */
class TabletopState(
    val document: CanvasDocument,
    val repo: VaultRepository,
    val coroutineScope: CoroutineScope,
    initialTheme: CanvasTheme = repo.settings.canvasTheme,
) {
    val doc: CanvasDoc get() = document.doc
    val aiLocked: Boolean get() = document.aiLocked

    var path by mutableStateOf(document.path)
        private set
    var title by mutableStateOf(VaultPaths.title(document.path))
        private set
    var deletedFromDisk by mutableStateOf(document.deleted)
        private set

    var toolMode by mutableStateOf(CanvasDrawTool.SELECT)
    var drawPanMode by mutableStateOf(false)
    var strokeColor: String?
        get() = CanvasDrawPrefs.color
        set(value) { CanvasDrawPrefs.setColor(null, value) }
    var strokeWidth: Double
        get() = CanvasDrawPrefs.width
        set(value) { CanvasDrawPrefs.setWidth(null, value) }
    var strokeSmoothing: StrokeSmoothing
        get() = CanvasDrawPrefs.smoothing
        set(value) { CanvasDrawPrefs.setSmoothing(null, value) }

    private var rawSelectedNodeIds by mutableStateOf<Set<String>>(emptySet())
    private val validSelectedNodeIds by derivedStateOf {
        val valid = doc.tabletopNodes.mapTo(HashSet()) { it.id }
        rawSelectedNodeIds.filterTo(LinkedHashSet()) { it in valid }
    }
    var selectedNodeIds: Set<String>
        get() = validSelectedNodeIds
        set(value) {
            val valid = doc.tabletopNodes.mapTo(HashSet()) { it.id }
            rawSelectedNodeIds = value.filterTo(LinkedHashSet()) { it in valid }
        }

    val primarySelectedId: String? get() = selectedNodeIds.lastOrNull()
    val selectedNode: CanvasNode? get() = primarySelectedId?.let { doc.node(it) }

    var editingNodeId by mutableStateOf<String?>(null)
        private set
    var editingDraftText by mutableStateOf("")
        private set

    var theme by mutableStateOf(initialTheme)
        private set
    val tone: CanvasTone get() = CanvasContrast.tone(theme)
    var dotGrid by mutableStateOf(true)
        private set

    /** 调试倾角覆盖（例如 `debug.fuan.tabletop.tilt`），不写回文档以免弄脏未编辑文件。 */
    var localTiltOverride by mutableStateOf<Float?>(null)

    var view by mutableStateOf(computeInitialView(document, localTiltOverride))
        private set

    /** 实际生效倾角（`0f` 或 `25f`）。 */
    val tiltDeg: Float
        get() = TabletopView.normalizeTilt((localTiltOverride ?: view.tilt.toFloat()).toDouble()).toFloat()

    /** 当前 Volumetric 容器物理尺寸（米），随系统边角缩放实时同步。 */
    var volumeBounds by mutableStateOf(TabletopMath.VolumeBounds.DEFAULT)
        private set

    fun updateVolumeBounds(next: TabletopMath.VolumeBounds) {
        if (!next.widthM.isFinite() || !next.heightM.isFinite() || !next.depthM.isFinite()) return
        if (next.widthM <= 0.15f || next.heightM <= 0.15f || next.depthM <= 0.15f) return
        if (!volumeBounds.approxEquals(next)) {
            volumeBounds = next
        }
    }

    var modelLoadErrors by mutableStateOf<Map<String, String>>(emptyMap())
        private set

    var draftStroke by mutableStateOf<TabletopStroke?>(null)
    var liveDragPreview by mutableStateOf<TabletopDragPreview?>(null)
        private set
    var activeHandle by mutableStateOf(TabletopActiveHandle.NONE)
        private set

    /** 外部笔记内容、打开状态或索引变动时递增，驱动关联卡片重绘。 */
    var rasterRevision by mutableIntStateOf(0)
        private set

    val canUndo: Boolean get() = document.canUndo && editingNodeId == null && !aiLocked
    val canRedo: Boolean get() = document.canRedo && editingNodeId == null && !aiLocked

    private var dragSessionAnchor: DragSession? = null
    private val observerJobs = ArrayList<Job>(3)

    private sealed interface DragSession {
        data class Move(val movingIds: Set<String>) : DragSession
        data class Elevate(val nodeId: String, val startElevation: Float) : DragSession
        data class Yaw(val nodeId: String, val startYaw: Float) : DragSession
        data class Scale(val nodeId: String, val startScale: Double) : DragSession
    }

    init {
        observerJobs += coroutineScope.launch {
            repo.events.collect { event ->
                when (event) {
                    is VaultEvent.Renamed -> {
                        val matchesSelf = document.path == event.newPath ||
                            path == event.oldPath ||
                            path.startsWith("${event.oldPath}/")
                        if (matchesSelf) {
                            path = document.path
                            title = VaultPaths.title(document.path)
                        }
                        modelLoadErrors = emptyMap()
                        rasterRevision++
                    }
                    is VaultEvent.Deleted -> {
                        val selfDeleted = document.deleted ||
                            path == event.path ||
                            path.startsWith("${event.path}/")
                        if (selfDeleted) {
                            deletedFromDisk = true
                            cancelLiveGestures()
                            cancelEditNode()
                        } else {
                            val refAffected = doc.tabletopNodes.any { n ->
                                val f = n.file ?: return@any false
                                f == event.path || f.startsWith("${event.path}/")
                            }
                            if (refAffected) {
                                rasterRevision++
                            }
                        }
                    }
                }
            }
        }

        observerJobs += coroutineScope.launch {
            snapshotFlow {
                val notePaths = doc.tabletopNodes
                    .filter { it.tabletopKind == CanvasTabletopKind.FILE }
                    .mapNotNull { it.file }
                    .distinct()
                    .sorted()
                val noteVersions = notePaths.map { p ->
                    Triple(
                        p,
                        repo.openedNote(p)?.revision ?: -1L,
                        repo.notesOnScreen.containsKey(p),
                    )
                }
                val fileMods = doc.tabletopNodes
                    .mapNotNull { it.file }
                    .distinct()
                    .sorted()
                    .map { p -> p to (repo.index.files[p]?.modified ?: -1L) }
                noteVersions to fileMods
            }
                .distinctUntilChanged()
                .collect {
                    rasterRevision++
                }
        }

        observerJobs += coroutineScope.launch {
            snapshotFlow { document.doc }
                .distinctUntilChanged()
                .collect {
                    sanitizeSelection()
                    syncExternalViewIfPresent()
                }
        }

        observerJobs += coroutineScope.launch {
            snapshotFlow { document.aiLocked }
                .distinctUntilChanged()
                .collect { locked ->
                    if (locked) {
                        cancelLiveGestures()
                        cancelEditNode()
                        toolMode = CanvasDrawTool.SELECT
                        drawPanMode = false
                        draftStroke = null
                    }
                }
        }
    }

    fun dispose() {
        observerJobs.forEach { it.cancel() }
        observerJobs.clear()
    }

    fun syncTheme(nextTheme: CanvasTheme) {
        if (theme != nextTheme) {
            theme = nextTheme
            rasterRevision++
        }
    }

    fun syncDotGrid(enabled: Boolean) {
        if (dotGrid != enabled) {
            dotGrid = enabled
        }
    }

    fun notifyStereoProbed() {
        rasterRevision += 1
    }

    /** 供 M4 / 外部在 `document.tableView` 被 AI 撤销等操作外部改写后刷新内存视角（PICO 运行时锁定 `yaw = 0°`）。 */
    fun syncExternalViewIfPresent() {
        val ext = document.tableView?.copy(yaw = 0.0) ?: return
        if (ext != view) {
            view = ext
        }
    }

    // —— 错误管理 ——

    fun reportModelLoadError(nodeId: String, reason: String) {
        if (modelLoadErrors[nodeId] == reason) return
        modelLoadErrors = modelLoadErrors + (nodeId to reason)
    }

    fun clearModelLoadError(nodeId: String) {
        if (nodeId !in modelLoadErrors) return
        modelLoadErrors = modelLoadErrors - nodeId
    }

    // —— 视角 / 倾角操作（不记撤销，显式更新 document.tableView） ——

    private fun commitCameraView(next: TabletopView) {
        // 保留连续浮点 cx/cz，避免慢速单手拖动/微幅捏合时在高频帧内被取整吞没；落盘由 withTableView 负责规范化。
        val clamped = next.copy(
            cx = if (next.cx.isFinite()) next.cx else 0.0,
            cz = if (next.cz.isFinite()) next.cz else 0.0,
            zoom = TabletopView.clampZoom(next.zoom),
            yaw = 0.0,
            tilt = TabletopView.normalizeTilt(next.tilt),
        )
        view = clamped
        document.updateTableView(clamped)
    }

    fun setTilt(deg: Float) {
        localTiltOverride = null
        val target = TabletopView.normalizeTilt(deg.toDouble())
        commitCameraView(view.copy(tilt = target))
    }

    fun toggleTilt() {
        val next = if (abs(tiltDeg - TabletopView.TILT_ANGLE.toFloat()) < 1f) {
            TabletopView.TILT_FLAT.toFloat()
        } else {
            TabletopView.TILT_ANGLE.toFloat()
        }
        setTilt(next)
    }

    /**
     * 按沙盘水平面偏移平移视角（单位：米，正方向为把画布内容向右/前拖动）。
     */
    fun panBy(dxMeters: Float, dzMeters: Float) {
        if (!dxMeters.isFinite() || !dzMeters.isFinite()) return
        val scale = TabletopMath.BASE_METERS_PER_UNIT * view.zoom
        if (scale <= 0.0) return
        val dcx = dxMeters / scale
        val dcz = dzMeters / scale
        commitCameraView(view.copy(cx = view.cx - dcx, cz = view.cz - dcz))
    }

    fun zoomBy(factor: Float) {
        if (!factor.isFinite() || factor <= 0f) return
        val nextZoom = TabletopView.clampZoom(view.zoom * factor.toDouble())
        commitCameraView(view.copy(zoom = nextZoom))
    }

    fun zoomAt(factor: Float, anchorWorldX: Float, anchorWorldZ: Float) {
        if (!factor.isFinite() || factor <= 0f) return
        commitCameraView(
            TabletopMath.zoomViewAt(
                view = view,
                factor = factor.toDouble(),
                anchorWorldX = anchorWorldX,
                anchorWorldZ = anchorWorldZ,
            ),
        )
    }

    /**
     * 以世界水平锚点 `(anchorWorldX, anchorWorldZ)` 执行双手同步捏合缩放 + 双指中心平移。
     */
    fun panAndZoomAt(
        panDxMeters: Float,
        panDzMeters: Float,
        zoomFactor: Float,
        anchorWorldX: Float,
        anchorWorldZ: Float,
    ) {
        if (!zoomFactor.isFinite() || zoomFactor <= 0f) return
        if (!panDxMeters.isFinite() || !panDzMeters.isFinite()) return
        commitCameraView(
            TabletopMath.zoomViewAt(
                view = view,
                factor = zoomFactor.toDouble(),
                anchorWorldX = anchorWorldX,
                anchorWorldZ = anchorWorldZ,
                panDxMeters = panDxMeters,
                panDzMeters = panDzMeters,
            ),
        )
    }

    fun fitAll() {
        val bounds = doc.tabletopFitAllBounds()
        val fitted = computeFitView(
            bounds = bounds,
            currentTilt = tiltDeg.toDouble(),
            volumeBounds = volumeBounds,
        )
        localTiltOverride = null
        commitCameraView(fitted)
    }

    // —— 选中 ——

    fun selectNode(id: String, multi: Boolean = false) {
        val node = doc.node(id) ?: return
        if (node.tabletopKind == null) return
        if (editingNodeId != null && editingNodeId != id) {
            cancelEditNode()
        }
        if (multi && node.tabletopKind?.isContent == true) {
            val next = selectedNodeIds.filterTo(LinkedHashSet()) {
                doc.node(it)?.tabletopKind?.isContent == true
            }
            if (!next.remove(id)) next.add(id)
            rawSelectedNodeIds = next
        } else {
            rawSelectedNodeIds = setOf(id)
        }
    }

    fun clearSelection() {
        rawSelectedNodeIds = emptySet()
    }

    /** 双指全局手势抢占误触节点后恢复抢占前选区。 */
    fun restoreSelection(ids: Set<String>) {
        rawSelectedNodeIds = ids.filterTo(LinkedHashSet()) { id ->
            doc.node(id)?.tabletopKind != null
        }
    }

    fun sanitizeSelection() {
        selectedNodeIds = rawSelectedNodeIds
    }

    // —— 姿态 / 高度 / 旋转 / 分组 / 删除 ——

    fun setSelectedPose(pose: TabletopPose): Boolean {
        if (aiLocked) return false
        val targets = selectedNodeIds.filter { id ->
            val kind = doc.node(id)?.tabletopKind
            kind != null && kind != CanvasTabletopKind.GROUP && kind != CanvasTabletopKind.MODEL
        }
        if (targets.isEmpty()) return false
        return document.edit { d ->
            targets.fold(d) { acc, id -> TabletopEdits.setPose(acc, id, pose) }
        }
    }

    fun toggleSelectedPose(): Boolean {
        val current = selectedNode ?: return false
        val kind = current.tabletopKind ?: return false
        if (kind == CanvasTabletopKind.GROUP || kind == CanvasTabletopKind.MODEL) return false
        val next = if (current.tabletopPose == TabletopPose.UPRIGHT) TabletopPose.FLAT else TabletopPose.UPRIGHT
        return setSelectedPose(next)
    }

    fun stepElevation(deltaMeters: Float): Boolean {
        if (aiLocked || !deltaMeters.isFinite()) return false
        val targets = selectedNodeIds.filter { id ->
            val kind = doc.node(id)?.tabletopKind
            kind != null && kind != CanvasTabletopKind.GROUP
        }
        if (targets.isEmpty()) return false
        return document.edit { d ->
            targets.fold(d) { acc, id ->
                val cur = acc.node(id)?.tabletopElevation ?: 0.0
                val next = (cur + deltaMeters).coerceIn(0.0, TabletopMath.MAX_ELEVATION_M.toDouble())
                TabletopEdits.setElevation(acc, id, next)
            }
        }
    }

    fun landSelected(): Boolean {
        if (aiLocked) return false
        val targets = selectedNodeIds.filter { id ->
            val kind = doc.node(id)?.tabletopKind
            kind != null && kind != CanvasTabletopKind.GROUP
        }
        if (targets.isEmpty()) return false
        return document.edit { d ->
            targets.fold(d) { acc, id -> TabletopEdits.setElevation(acc, id, 0.0) }
        }
    }

    fun stepYaw(deltaDeg: Float): Boolean {
        if (aiLocked || !deltaDeg.isFinite()) return false
        val targets = selectedNodeIds.filter { id ->
            val kind = doc.node(id)?.tabletopKind
            kind != null && kind != CanvasTabletopKind.GROUP
        }
        if (targets.isEmpty()) return false
        return document.edit { d ->
            targets.fold(d) { acc, id ->
                val cur = acc.node(id)?.tabletopYaw ?: 0.0
                TabletopEdits.setYaw(acc, id, cur + deltaDeg.toDouble())
            }
        }
    }

    fun moveSelectedBy(dxCanvas: Double, dzCanvas: Double): Boolean {
        if (aiLocked || !dxCanvas.isFinite() || !dzCanvas.isFinite()) return false
        if (dxCanvas == 0.0 && dzCanvas == 0.0) return false
        val ids = CanvasEdits.dragSet(doc, selectedNodeIds)
        if (ids.isEmpty()) return false
        return document.edit { d -> CanvasEdits.move(d, ids, dxCanvas, dzCanvas) }
    }

    fun resetSelectedYaw(): Boolean {
        if (aiLocked) return false
        val targets = selectedNodeIds.filter { id ->
            val kind = doc.node(id)?.tabletopKind
            kind != null && kind != CanvasTabletopKind.GROUP
        }
        if (targets.isEmpty()) return false
        return document.edit { d ->
            targets.fold(d) { acc, id -> TabletopEdits.setYaw(acc, id, 0.0) }
        }
    }

    fun stepModelScale(delta: Double): Boolean {
        if (aiLocked || !delta.isFinite()) return false
        val targets = selectedNodeIds.filter { id ->
            doc.node(id)?.tabletopKind == CanvasTabletopKind.MODEL && id !in modelLoadErrors
        }
        if (targets.isEmpty()) return false
        return document.edit { d ->
            targets.fold(d) { acc, id ->
                val cur = acc.node(id)?.tabletopModelScale ?: 1.0
                TabletopEdits.setModelScale(acc, id, cur + delta)
            }
        }
    }

    fun setModelScale(id: String, scale: Double): Boolean {
        if (aiLocked || !scale.isFinite()) return false
        if (doc.node(id)?.tabletopKind != CanvasTabletopKind.MODEL || id in modelLoadErrors) return false
        return document.edit { TabletopEdits.setModelScale(it, id, scale) }
    }

    fun setSelectedModelsScale(scale: Double): Boolean {
        if (aiLocked || !scale.isFinite()) return false
        val targets = selectedNodeIds.filter { id ->
            doc.node(id)?.tabletopKind == CanvasTabletopKind.MODEL && id !in modelLoadErrors
        }
        if (targets.isEmpty()) return false
        return document.edit { d ->
            targets.fold(d) { acc, id -> TabletopEdits.setModelScale(acc, id, scale) }
        }
    }

    fun resetSelectedModelScale(): Boolean {
        if (aiLocked) return false
        val targets = selectedNodeIds.filter { id ->
            doc.node(id)?.tabletopKind == CanvasTabletopKind.MODEL && id !in modelLoadErrors
        }
        if (targets.isEmpty()) return false
        return document.edit { d ->
            targets.fold(d) { acc, id -> TabletopEdits.setModelScale(acc, id, 1.0) }
        }
    }

    fun renameModel(id: String, newName: String): Boolean {
        if (aiLocked) return false
        if (doc.node(id)?.tabletopKind != CanvasTabletopKind.MODEL || id in modelLoadErrors) return false
        val changed = document.edit { TabletopEdits.renameModel(it, id, newName) }
        if (changed) rasterRevision++
        return changed
    }

    fun duplicateSelected(): Boolean {
        if (aiLocked) return false
        val validIds = selectedNodeIds.filter { id ->
            doc.node(id)?.tabletopKind != null && id !in modelLoadErrors
        }
        if (validIds.isEmpty()) return false
        if (editingNodeId != null) cancelEditNode()
        val copiedIds = document.editWith { d ->
            TabletopEdits.duplicate(d, validIds, visibleDeckCanvasRect())
        } ?: return false
        if (copiedIds.isEmpty()) return false
        rawSelectedNodeIds = copiedIds
        rasterRevision++
        return true
    }

    fun groupSelected(label: String = "分组"): String? {
        if (aiLocked) return null
        val ids = selectedNodeIds
        if (ids.isEmpty()) return null
        val gid = document.editWith { TabletopEdits.group(it, ids, label) } ?: return null
        rawSelectedNodeIds = setOf(gid)
        return gid
    }

    fun ungroupSelected(): Boolean {
        if (aiLocked) return false
        val groupIds = selectedNodeIds.filter { doc.node(it)?.tabletopKind == CanvasTabletopKind.GROUP }
        if (groupIds.isEmpty()) return false
        val changed = document.edit { d ->
            groupIds.fold(d) { acc, gid -> CanvasEdits.deleteGroupOnly(acc, gid) }
        }
        if (changed) sanitizeSelection()
        return changed
    }

    fun deleteSelected(): Boolean {
        if (aiLocked) return false
        val ids = selectedNodeIds
        if (ids.isEmpty()) return false
        if (editingNodeId in ids) cancelEditNode()
        val changed = document.edit { d ->
            var next = d
            val groupIds = ids.filter { next.node(it)?.tabletopKind == CanvasTabletopKind.GROUP }
            for (gid in groupIds) {
                next = TabletopEdits.deleteGroupAndContents(next, gid)
            }
            val remaining = ids.filter { it !in groupIds && next.node(it) != null }
            if (remaining.isNotEmpty()) {
                next = CanvasEdits.delete(next, remaining)
            }
            next
        }
        if (changed) {
            ids.forEach(::clearModelLoadError)
            sanitizeSelection()
        }
        return changed
    }

    fun deleteNode(id: String): Boolean {
        if (aiLocked) return false
        val node = doc.node(id) ?: return false
        if (editingNodeId == id) cancelEditNode()
        val changed = document.edit { d ->
            if (node.tabletopKind == CanvasTabletopKind.GROUP) {
                TabletopEdits.deleteGroupAndContents(d, id)
            } else {
                CanvasEdits.delete(d, listOf(id))
            }
        }
        if (changed) {
            clearModelLoadError(id)
            sanitizeSelection()
        }
        return changed
    }

    // —— 新建节点 ——

    private fun visibleDeckCanvasRect(): CanvasRect {
        val halfW = (volumeBounds.halfDeckX / (TabletopMath.BASE_METERS_PER_UNIT * view.zoom)).coerceAtLeast(200.0)
        val halfH = (volumeBounds.halfDeckZ / (TabletopMath.BASE_METERS_PER_UNIT * view.zoom)).coerceAtLeast(200.0)
        return CanvasRect(view.cx - halfW, view.cz - halfH, halfW * 2.0, halfH * 2.0)
    }

    fun addSticky(
        text: String = "",
        color: String = CanvasColors.defaultSticky,
        pose: TabletopPose = TabletopPose.FLAT,
    ): String? {
        if (aiLocked) return null
        val visible = visibleDeckCanvasRect()
        val id = document.editWith { d ->
            val rect = TabletopEdits.spot(d, CanvasSizes.sticky, view.center, visible)
            val (added, nid) = CanvasEdits.addText(d, CanvasItemKind.STICKY, rect, text = text, color = color)
            if (pose == TabletopPose.UPRIGHT) {
                TabletopEdits.setPose(added, nid, pose) to nid
            } else {
                added to nid
            }
        } ?: return null
        rawSelectedNodeIds = setOf(id)
        return id
    }

    fun addText(
        text: String = "",
        color: String? = null,
        pose: TabletopPose = TabletopPose.FLAT,
    ): String? {
        if (aiLocked) return null
        val visible = visibleDeckCanvasRect()
        val id = document.editWith { d ->
            val size = if (text.isEmpty()) CanvasSizes.label else CanvasSizes.pastedText(text)
            val rect = TabletopEdits.spot(d, size, view.center, visible)
            val (added, nid) = CanvasEdits.addText(d, CanvasItemKind.LABEL, rect, text = text, color = color)
            if (pose == TabletopPose.UPRIGHT) {
                TabletopEdits.setPose(added, nid, pose) to nid
            } else {
                added to nid
            }
        } ?: return null
        rawSelectedNodeIds = setOf(id)
        return id
    }

    fun addPresetModel(
        preset: TabletopPresetModel,
        color: String? = preset.defaultColor,
        label: String? = preset.label,
    ): String? {
        if (aiLocked) return null
        val visible = visibleDeckCanvasRect()
        val id = document.editWith { d ->
            TabletopEdits.addPresetModel(d, preset, view.center, color = color, label = label, visible = visible)
        } ?: return null
        rawSelectedNodeIds = setOf(id)
        return id
    }

    fun addLocalModel(
        vaultRelativePath: String,
        scale: Double = 1.0,
    ): String? {
        if (aiLocked || vaultRelativePath.isBlank()) return null
        val visible = visibleDeckCanvasRect()
        val id = document.editWith { d ->
            TabletopEdits.addFileModel(d, vaultRelativePath, view.center, scale = scale, visible = visible)
        } ?: return null
        clearModelLoadError(id)
        rawSelectedNodeIds = setOf(id)
        return id
    }

    fun addAiPlaceholder(
        prompt: String,
        color: String? = "5",
        status: String = TabletopModelSpec.STATUS_PLACEHOLDER,
        channel: String? = null,
        preset: String? = null,
    ): String? {
        if (aiLocked) return null
        val visible = visibleDeckCanvasRect()
        val id = document.editWith { d ->
            TabletopEdits.addAiPlaceholderModel(
                doc = d,
                prompt = prompt,
                center = view.center,
                color = color,
                visible = visible,
                status = status,
                channel = channel,
                preset = preset,
            )
        } ?: return null
        rawSelectedNodeIds = setOf(id)
        return id
    }

    fun addNote(vaultRelativePath: String): String? {
        if (aiLocked || vaultRelativePath.isBlank()) return null
        val visible = visibleDeckCanvasRect()
        val id = document.editWith { d ->
            val rect = TabletopEdits.spot(d, CanvasSizes.note, view.center, visible)
            CanvasEdits.addFile(d, vaultRelativePath, rect)
        } ?: return null
        rawSelectedNodeIds = setOf(id)
        return id
    }

    fun addImage(vaultRelativePath: String, pixelSize: CanvasSize? = null): String? {
        if (aiLocked || vaultRelativePath.isBlank()) return null
        val visible = visibleDeckCanvasRect()
        val id = document.editWith { d ->
            val size = CanvasSizes.fit(
                pixelSize ?: CanvasSize(CanvasSizes.imageBox, CanvasSizes.imageBox),
                CanvasSizes.imageBox,
            )
            val rect = TabletopEdits.spot(d, size, view.center, visible)
            CanvasEdits.addFile(d, vaultRelativePath, rect)
        } ?: return null
        rawSelectedNodeIds = setOf(id)
        return id
    }

    // —— 文字编辑 ——

    fun beginEditNode(id: String): Boolean {
        if (aiLocked) return false
        val node = doc.node(id) ?: return false
        if (node.tabletopKind?.isText != true) return false
        rawSelectedNodeIds = setOf(id)
        editingDraftText = node.text.orEmpty()
        editingNodeId = id
        return true
    }

    fun updateEditDraft(text: String) {
        if (editingNodeId != null) {
            editingDraftText = text
        }
    }

    fun commitEditNode(id: String, newText: String): Boolean {
        if (aiLocked) {
            cancelEditNode()
            return false
        }
        val node = doc.node(id)
        editingNodeId = null
        editingDraftText = ""
        if (node == null) return false
        val changed = if (newText.isBlank() && node.tabletopKind == CanvasTabletopKind.LABEL) {
            document.edit { CanvasEdits.delete(it, listOf(id)) }.also {
                if (it) sanitizeSelection()
            }
        } else {
            document.edit { CanvasEdits.setText(it, id, newText) }
        }
        if (changed) rasterRevision++
        return changed
    }

    fun cancelEditNode() {
        editingNodeId = null
        editingDraftText = ""
    }

    // —— 地面笔迹 ——

    fun commitStroke(stroke: TabletopStroke): Boolean {
        draftStroke = null
        if (aiLocked || stroke.points.isEmpty()) return false
        return document.edit { TabletopEdits.addStroke(it, stroke) }
    }

    fun eraseStrokeAt(
        canvasX: Double,
        canvasY: Double,
        tolerance: Double = 24.0 / view.zoom,
    ): Boolean {
        if (aiLocked) return false
        val hitId = TabletopMath.hitTestStroke(doc.tabletopStrokes, canvasX, canvasY, tolerance) ?: return false
        return document.edit { TabletopEdits.removeStroke(it, hitId) }
    }

    fun eraseAlongSegment(
        fromX: Double,
        fromY: Double,
        toX: Double,
        toY: Double,
        tolerance: Double = 24.0 / view.zoom,
    ): Boolean {
        if (aiLocked) return false
        val step = max(4.0, 10.0 / view.zoom)
        var erased = false
        for ((x, y) in StrokeDrawing.sampleEraseSegment(fromX to fromY, toX to toY, step)) {
            if (eraseStrokeAt(x, y, tolerance)) erased = true
        }
        return erased
    }

    fun clearStrokes(): Boolean {
        if (aiLocked) return false
        if (doc.tabletopStrokes.isEmpty()) return false
        return document.edit { TabletopEdits.clearStrokes(it) }
    }

    // —— 撤销 / 重做 ——

    fun undo(): Boolean {
        if (!canUndo) return false
        cancelLiveGestures()
        val ok = document.undo()
        if (ok) {
            sanitizeSelection()
            syncExternalViewIfPresent()
            rasterRevision++
        }
        return ok
    }

    fun redo(): Boolean {
        if (!canRedo) return false
        cancelLiveGestures()
        val ok = document.redo()
        if (ok) {
            sanitizeSelection()
            syncExternalViewIfPresent()
            rasterRevision++
        }
        return ok
    }

    // —— 实时拖拽预览与松手提交（供手势处理器调用） ——

    fun startNodeDrag(nodeId: String) {
        if (aiLocked) return
        val ids = if (nodeId in selectedNodeIds) selectedNodeIds else setOf(nodeId)
        val moving = TabletopEdits.dragSet(doc, ids)
        if (moving.isEmpty()) return
        dragSessionAnchor = DragSession.Move(moving)
        liveDragPreview = TabletopDragPreview.MoveNodes(moving, 0.0, 0.0)
        activeHandle = TabletopActiveHandle.NONE
    }

    fun updateNodeDrag(dxCanvas: Double, dzCanvas: Double) {
        val session = dragSessionAnchor as? DragSession.Move ?: return
        if (!dxCanvas.isFinite() || !dzCanvas.isFinite()) return
        liveDragPreview = TabletopDragPreview.MoveNodes(session.movingIds, dxCanvas, dzCanvas)
    }

    fun commitNodeDrag(): Boolean {
        val session = dragSessionAnchor as? DragSession.Move
        val preview = liveDragPreview as? TabletopDragPreview.MoveNodes
        dragSessionAnchor = null
        liveDragPreview = null
        activeHandle = TabletopActiveHandle.NONE
        if (aiLocked || session == null || preview == null) return false
        val dx = preview.dxCanvas
        val dz = preview.dzCanvas
        if (abs(dx) < 0.5 && abs(dz) < 0.5) return false
        return document.edit { TabletopEdits.move(it, session.movingIds, dx, dz) }
    }

    fun startElevationDrag(nodeId: String) {
        if (aiLocked) return
        val node = doc.node(nodeId) ?: return
        if (node.tabletopKind == CanvasTabletopKind.GROUP) return
        val cur = node.tabletopElevation.toFloat()
        dragSessionAnchor = DragSession.Elevate(nodeId, cur)
        liveDragPreview = TabletopDragPreview.ElevateNode(nodeId, cur)
        activeHandle = TabletopActiveHandle.ELEVATION
    }

    fun updateElevationDrag(elevationMeters: Float) {
        val session = dragSessionAnchor as? DragSession.Elevate ?: return
        if (!elevationMeters.isFinite()) return
        val snapped = TabletopMath.snapElevation(elevationMeters)
        liveDragPreview = TabletopDragPreview.ElevateNode(session.nodeId, snapped)
    }

    fun commitElevationDrag(): Boolean {
        val session = dragSessionAnchor as? DragSession.Elevate
        val preview = liveDragPreview as? TabletopDragPreview.ElevateNode
        dragSessionAnchor = null
        liveDragPreview = null
        activeHandle = TabletopActiveHandle.NONE
        if (aiLocked || session == null || preview == null) return false
        val target = TabletopMath.snapElevation(preview.elevationMeters)
        if (abs(target - session.startElevation) < 0.0005f) return false
        return document.edit { TabletopEdits.setElevation(it, session.nodeId, target.toDouble()) }
    }

    fun startYawDrag(nodeId: String) {
        if (aiLocked) return
        val node = doc.node(nodeId) ?: return
        if (node.tabletopKind == CanvasTabletopKind.GROUP) return
        val cur = node.tabletopYaw.toFloat()
        dragSessionAnchor = DragSession.Yaw(nodeId, cur)
        liveDragPreview = TabletopDragPreview.RotateNodeYaw(nodeId, cur)
        activeHandle = TabletopActiveHandle.YAW
    }

    fun updateYawDrag(yawDeg: Float) {
        val session = dragSessionAnchor as? DragSession.Yaw ?: return
        if (!yawDeg.isFinite()) return
        val snapped = TabletopMath.snapYaw(yawDeg)
        liveDragPreview = TabletopDragPreview.RotateNodeYaw(session.nodeId, snapped)
    }

    fun commitYawDrag(): Boolean {
        val session = dragSessionAnchor as? DragSession.Yaw
        val preview = liveDragPreview as? TabletopDragPreview.RotateNodeYaw
        dragSessionAnchor = null
        liveDragPreview = null
        activeHandle = TabletopActiveHandle.NONE
        if (aiLocked || session == null || preview == null) return false
        val target = TabletopMath.snapYaw(preview.yawDeg)
        if (abs(TabletopView.normalizeYaw((target - session.startYaw).toDouble())) < 0.05) return false
        return document.edit { TabletopEdits.setYaw(it, session.nodeId, target.toDouble()) }
    }

    fun startModelScaleDrag(nodeId: String) {
        if (aiLocked) return
        val node = doc.node(nodeId) ?: return
        if (node.tabletopKind != CanvasTabletopKind.MODEL || nodeId in modelLoadErrors) return
        val cur = node.tabletopModelScale
        dragSessionAnchor = DragSession.Scale(nodeId, cur)
        liveDragPreview = TabletopDragPreview.ScaleModel(nodeId, cur)
        activeHandle = TabletopActiveHandle.SCALE
    }

    fun updateModelScaleDrag(scale: Double) {
        val session = dragSessionAnchor as? DragSession.Scale ?: return
        if (!scale.isFinite()) return
        val snapped = TabletopMath.snapModelScale(scale)
        liveDragPreview = TabletopDragPreview.ScaleModel(session.nodeId, snapped)
    }

    fun commitModelScaleDrag(): Boolean {
        val session = dragSessionAnchor as? DragSession.Scale
        val preview = liveDragPreview as? TabletopDragPreview.ScaleModel
        dragSessionAnchor = null
        liveDragPreview = null
        activeHandle = TabletopActiveHandle.NONE
        if (aiLocked || session == null || preview == null) return false
        val target = TabletopMath.snapModelScale(preview.scale)
        if (abs(target - session.startScale) < 0.005) return false
        return document.edit { TabletopEdits.setModelScale(it, session.nodeId, target) }
    }

    /** 取消所有未提交的实时手势状态（绝不写撤销栈，供双指抢占与 `aiLocked` 调用）。 */
    fun cancelLiveGestures() {
        dragSessionAnchor = null
        liveDragPreview = null
        draftStroke = null
        activeHandle = TabletopActiveHandle.NONE
    }

    companion object {
        private fun computeInitialView(
            document: CanvasDocument,
            tiltOverride: Float?,
        ): TabletopView {
            document.tableView?.let { return it.copy(yaw = 0.0) }
            val bounds = document.doc.tabletopFitAllBounds()
            val tilt = (tiltOverride ?: TabletopView.TILT_FLAT.toFloat()).toDouble()
            return computeFitView(bounds, currentTilt = tilt)
        }

        fun computeFitView(
            bounds: CanvasRect?,
            currentTilt: Double = TabletopView.TILT_FLAT,
            volumeBounds: TabletopMath.VolumeBounds = TabletopMath.VolumeBounds.DEFAULT,
        ): TabletopView {
            if (bounds == null || bounds.w <= 0.0 || bounds.h <= 0.0) {
                return TabletopView(
                    cx = 0.0,
                    cz = 0.0,
                    zoom = 1.0,
                    yaw = 0.0,
                    tilt = TabletopView.normalizeTilt(currentTilt),
                )
            }
            val usableW = (volumeBounds.halfDeckX * 2f * 0.86f) / TabletopMath.BASE_METERS_PER_UNIT
            val usableH = (volumeBounds.halfDeckZ * 2f * 0.86f) / TabletopMath.BASE_METERS_PER_UNIT
            val zx = usableW / max(1.0, bounds.w)
            val zy = usableH / max(1.0, bounds.h)
            val zoom = TabletopView.clampZoom(min(1.0, min(zx, zy)))
            return TabletopView(
                cx = bounds.centerX,
                cz = bounds.centerY,
                zoom = zoom,
                yaw = 0.0,
                tilt = TabletopView.normalizeTilt(currentTilt),
            )
        }
    }
}
