package com.fuan.notes.ui.canvas

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.fuan.notes.core.canvas.CanvasArrow
import com.fuan.notes.core.canvas.CanvasContrast
import com.fuan.notes.core.canvas.CanvasCurve
import com.fuan.notes.core.canvas.CanvasDoc
import com.fuan.notes.core.canvas.CanvasDrawTool
import com.fuan.notes.core.canvas.CanvasEdge
import com.fuan.notes.core.canvas.CanvasEdits
import com.fuan.notes.core.canvas.CanvasFontSize
import com.fuan.notes.core.canvas.CanvasGeometry
import com.fuan.notes.core.canvas.CanvasItemKind
import com.fuan.notes.core.canvas.CanvasNode
import com.fuan.notes.core.canvas.CanvasPoint
import com.fuan.notes.core.canvas.CanvasRect
import com.fuan.notes.core.canvas.CanvasSize
import com.fuan.notes.core.canvas.CanvasSizes
import com.fuan.notes.core.canvas.CanvasTone
import com.fuan.notes.core.canvas.CanvasView
import com.fuan.notes.core.canvas.StrokeDrawing
import com.fuan.notes.core.canvas.StrokeSmoothing
import com.fuan.notes.core.canvas.TabletopEdits
import com.fuan.notes.core.canvas.TabletopMath
import com.fuan.notes.core.canvas.TabletopStroke
import com.fuan.notes.core.canvas.fitAllBounds
import com.fuan.notes.core.canvas.tabletopModelDisplayName
import com.fuan.notes.core.canvas.tabletopStrokes
import com.fuan.notes.core.settings.CanvasTheme
import com.fuan.notes.core.stereo.PhotoPlaylistExtractor
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.data.CanvasDocument
import com.fuan.notes.data.CanvasDrawPrefs
import com.fuan.notes.data.VaultRepository
import com.fuan.notes.ui.common.FuanMotion
import com.fuan.notes.ui.page.PageDialog
import com.fuan.notes.ui.page.PageState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sin

/** 画布上被选中的东西。 */
sealed interface CanvasSelection {
    data object None : CanvasSelection
    data class Node(val id: String) : CanvasSelection
    data class Nodes(val ids: Set<String>) : CanvasSelection
    data class Edge(val id: String) : CanvasSelection
}

/** 底栏弹出的四个面板。 */
enum class CanvasPanel { NOTE, IMAGE, VIEW, APPEARANCE }

internal enum class CanvasGroupAction { UNGROUP, DELETE }

internal data class CanvasGroupConfirmation(val id: String, val action: CanvasGroupAction)

/**
 * 一张画布在一个标签里的全部界面状态（AVP `CanvasWindowModel` 的对应物）。内容与撤销栈在共享的
 * [CanvasDocument] 里，同一张画布开在几个标签里时，每个标签各有自己的视图、选中和编辑。
 *
 * 相机分两层：[view] 是「已提交」的，决定对象排在哪、按多大排版；手势进行中只改
 * [liveOffset] / [liveScale]（画面整体变换），松手才并入 [view]。拖动对象只改 [dragDelta]，松手才写内容。
 * 坐标单位：画布单位；视图坐标是 dp（缩放 100% 时 1 画布单位 = 1 dp）。
 */
class CanvasState(
    val page: PageState,
    val document: CanvasDocument,
    private val scope: CoroutineScope,
) {
    val repo: VaultRepository get() = page.repo
    val doc: CanvasDoc get() = document.doc
    val theme: CanvasTheme get() = page.windowTheme().toCanvasTheme()
    val tone: CanvasTone get() = CanvasContrast.planarTone(theme)

    // —— 相机 ——

    var view by mutableStateOf(document.view ?: CanvasView.DEFAULT)
        private set
    var viewSize by mutableStateOf(CanvasSize(0.0, 0.0))
        private set

    /** 手势进行中的平移（dp）与缩放；缩放以 [liveAnchor]（视图坐标）为中心。 */
    var liveOffset by mutableStateOf(CanvasPoint.ZERO)
    var liveScale by mutableDoubleStateOf(1.0)
    var liveAnchor by mutableStateOf(CanvasPoint.ZERO)

    val gesturing: Boolean get() = liveScale != 1.0 || liveOffset != CanvasPoint.ZERO

    // —— 选中与模式 ——

    private var storedSelection by mutableStateOf<CanvasSelection>(CanvasSelection.None)
    private val validSelection by derivedStateOf {
        when (val current = storedSelection) {
            is CanvasSelection.Node -> current.takeIf { doc.node(it.id) != null } ?: CanvasSelection.None
            is CanvasSelection.Nodes -> nodeSelection(current.ids.filterTo(mutableSetOf()) { doc.node(it)?.kind?.isContent == true })
            is CanvasSelection.Edge -> current.takeIf { doc.edge(it.id) != null } ?: CanvasSelection.None
            CanvasSelection.None -> CanvasSelection.None
        }
    }
    var selection: CanvasSelection
        get() = validSelection
        set(value) { storedSelection = value }
    var editingId by mutableStateOf<String?>(null)
        private set
    var editingValue by mutableStateOf(TextFieldValue(""))
        private set
    /** 编辑中文字的实测高度（画布单位），结束编辑时写回。 */
    var editingHeight by mutableStateOf<Double?>(null)
        private set
    var isSelecting by mutableStateOf(false)
        private set
    val multiSelection: Set<String> get() = (selection as? CanvasSelection.Nodes)?.ids.orEmpty()
    /** 点了「连线」后，等用户点目标对象。 */
    var connectingFrom by mutableStateOf<String?>(null)
        private set

    // —— 2D 绘制态（与桌面沙盘共用 fuan.strokes 与设备绘制偏好） ——

    var drawTool by mutableStateOf(CanvasDrawTool.SELECT)
    val isDrawing: Boolean get() = drawTool.isDrawing
    var drawPanMode by mutableStateOf(false)
    var marqueeStart by mutableStateOf<CanvasPoint?>(null)
    var marqueeCurrent by mutableStateOf<CanvasPoint?>(null)
    var draftStroke by mutableStateOf<TabletopStroke?>(null)
    var strokeColor: String?
        get() = CanvasDrawPrefs.color
        set(value) { CanvasDrawPrefs.setColor(null, value) }
    var strokeWidth: Double
        get() = CanvasDrawPrefs.width
        set(value) { CanvasDrawPrefs.setWidth(null, value) }
    var strokeSmoothing: StrokeSmoothing
        get() = CanvasDrawPrefs.smoothing
        set(value) { CanvasDrawPrefs.setSmoothing(null, value) }
    val lastDrawTool: CanvasDrawTool get() = CanvasDrawPrefs.lastTool

    // —— 拖动、尺寸、拖线（都只是临时值，松手才写内容） ——

    var dragIds by mutableStateOf(emptySet<String>())
        private set
    var dragDelta by mutableStateOf(CanvasPoint.ZERO)
        private set
    var resizingId by mutableStateOf<String?>(null)
        private set
    var resizeFrame by mutableStateOf(CanvasRect(0.0, 0.0, 0.0, 0.0))
        private set
    /** 从连接点拖出、还没松手的连线：起点对象与终点（画布坐标）。 */
    var linkDrag by mutableStateOf<Pair<String, CanvasPoint>?>(null)
        private set

    // —— 弹层 ——

    var panel by mutableStateOf<CanvasPanel?>(null)
    /** 长按对象弹出的菜单。 */
    var menuFor by mutableStateOf<String?>(null)
    internal var groupConfirmation by mutableStateOf<CanvasGroupConfirmation?>(null)
        private set
    var renamingGroup by mutableStateOf<String?>(null)
    var renamingModel by mutableStateOf<String?>(null)
    var labelingEdge by mutableStateOf<String?>(null)

    /** 由界面层注入：量文字高度、让画布拿回键盘焦点。 */
    internal var measurer: TextMeasurer? = null
    internal var density: Density? = null
    internal var focusCanvas: () -> Unit = {}
    internal val keyboardInput = CanvasKeyboardInput()

    private var viewAnimation: Job? = null
    private var viewTarget: CanvasView? = null
    private var editAfterViewSettles: (() -> Unit)? = null

    /** 左侧大纲等定位群组后的短暂边框脉冲提示（与画布 AI 动效解耦）。 */
    var locatePulseId by mutableStateOf<String?>(null)
        private set
    var locatePulseAlpha by mutableFloatStateOf(0f)
        private set
    private var locatePulseJob: Job? = null

    // —— 画布里的 AI（canvas-ai.md C2）——

    /** 这个页面的画布 AI（页面显示时由 [CanvasPage] 建、离开时收起）。 */
    var ai by mutableStateOf<CanvasAiController?>(null)
        internal set

    /** AI 动效的显示状态。 */
    val anim = CanvasAiAnim()

    /**
     * 画布 AI 正在听、识别或运行（锁在文档上，同一张画布的其他标签一样）：对象不能拖、不能编辑，没有胶囊和长按菜单，
     * 新建、撤销重做、粘贴都不可用；单击仍可选中，平移、缩放、视图、外观、选择模式照常（canvas-ai.md 第 5 节）。
     */
    val locked: Boolean get() = document.aiLocked

    /** AI 开始（锁住）时：收起编辑、拖动、手柄、菜单与新建面板。 */
    fun lockForAi() {
        finishEditing()
        menuFor = null
        groupConfirmation = null
        renamingGroup = null
        renamingModel = null
        labelingEdge = null
        dragIds = emptySet()
        dragDelta = CanvasPoint.ZERO
        resizingId = null
        linkDrag = null
        connectingFrom = null
        exitDrawMode()
        if (panel == CanvasPanel.NOTE || panel == CanvasPanel.IMAGE) panel = null
    }

    /** 视图平移缩放到这块区域（AI 的 focus、完成时「适应」）；底部留出引路光的高度。 */
    fun fitTo(bounds: CanvasRect, bottomInset: Double) {
        animateView(CanvasGeometry.fit(bounds, viewSize, bottomInset = bottomInset))
    }

    /** 用户自己动了视图或点了东西：AI 的「聚焦」淡化恢复。 */
    private fun userActed() {
        if (anim.focus != null) anim.focus = null
    }

    // —— 视图 ——

    /** 视图尺寸第一次确定时：文件里没有视图就按「适应全部」。 */
    fun sizeChanged(size: CanvasSize) {
        val first = viewSize.w <= 0 || viewSize.h <= 0
        viewSize = size
        if (first && document.view == null) fitAll(animated = false)
    }

    private fun commitView(v: CanvasView) {
        viewAnimation?.cancel()
        viewAnimation = null
        viewTarget = null
        editAfterViewSettles = null
        view = v
        document.view = v
    }

    /** [view] 随动画更新，目标单独保留给后续视图操作和保存。 */
    private fun animateView(
        target: CanvasView,
        durationMs: Int = DEFAULT_VIEW_ANIM_MS,
        edit: (() -> Unit)? = null,
    ) {
        editAfterViewSettles = edit
        if (target == viewTarget) return
        if (target == view || page.context?.let(FuanMotion::isReduceMotionEnabled) == true) {
            commitView(target)
            edit?.invoke()
            return
        }
        val from = view
        viewAnimation?.cancel()
        viewTarget = target
        document.view = target
        viewAnimation = scope.launch {
            animate(0f, 1f, animationSpec = tween(durationMs, easing = FuanMotion.EasingStandard)) { t, _ ->
                view = CanvasGeometry.interpolateView(from, target, t.toDouble())
            }
            view = target
            viewTarget = null
            viewAnimation = null
            val pendingEdit = editAfterViewSettles
            editAfterViewSettles = null
            pendingEdit?.invoke()
        }
    }

    /** 「视图」面板开着时压在视图底部的高度：适应全部时把内容排在它上面。 */
    private val viewPanelInset = 110.0

    /** 当前底部避让高度：视图面板展开时让出面板，否则让出底部骑跨胶囊。 */
    val currentBottomInset: Double
        get() = if (panel == CanvasPanel.VIEW) viewPanelInset else BOTTOM_BAR_INSET

    fun fitAll(animated: Boolean = true) {
        val target = CanvasGeometry.fit(doc.fitAllBounds(), viewSize, bottomInset = if (panel == CanvasPanel.VIEW) viewPanelInset else 0.0)
        if (animated) animateView(target) else commitView(target)
    }

    /**
     * 平滑移动并缩放到完整查看指定群组（用于左侧大纲点击跳转）：
     * 结束正在进行的文字编辑，保留当前多选 / 连线 / 绘制状态，不写撤销栈且不标脏文件。
     */
    fun focusGroup(groupId: String, animated: Boolean = true, select: Boolean = false): Boolean {
        val group = doc.node(groupId)?.takeIf { it.kind == CanvasItemKind.GROUP } ?: return false
        if (editingId != null) finishEditing()
        menuFor = null
        userActed()
        if (gesturing) commitLive()
        if (select) selection = CanvasSelection.Node(groupId)
        if (viewSize.w > 0 && viewSize.h > 0) {
            val target = CanvasGeometry.fit(
                bounds = group.frame,
                size = viewSize,
                margin = GROUP_FIT_MARGIN,
                bottomInset = currentBottomInset,
            )
            if (animated) animateView(target, durationMs = FOCUS_ANIM_DURATION_MS) else commitView(target)
        }
        if (!select && animated) triggerLocatePulse(groupId)
        return true
    }

    private fun clearLocatePulse() {
        locatePulseJob?.cancel()
        locatePulseJob = null
        locatePulseId = null
        locatePulseAlpha = 0f
    }

    private fun triggerLocatePulse(groupId: String) {
        clearLocatePulse()
        if (page.context?.let(FuanMotion::isReduceMotionEnabled) == true) return
        locatePulseId = groupId
        locatePulseJob = scope.launch {
            try {
                animate(0f, 1f, animationSpec = tween(LOCATE_PULSE_DURATION_MS, easing = LinearEasing)) { t, _ ->
                    locatePulseAlpha = sin(t * PI).toFloat()
                }
            } finally {
                if (locatePulseId == groupId) {
                    locatePulseId = null
                    locatePulseAlpha = 0f
                }
            }
        }
    }

    fun zoomBy(factor: Double) {
        val center = CanvasPoint(viewSize.w / 2, viewSize.h / 2)
        animateView(CanvasGeometry.zoom(currentTarget(), currentTarget().zoom * factor, center, viewSize))
    }

    fun resetZoom() = animateView(currentTarget().copy(zoom = 1.0))

    /** 动画进行中时以目标为准，连点「放大」不会丢步。 */
    private fun currentTarget(): CanvasView = viewTarget ?: view

    fun panPreview(delta: CanvasPoint) {
        if (viewTarget != null) commitView(view)
        liveOffset = CanvasPoint(liveOffset.x + delta.x, liveOffset.y + delta.y)
    }

    fun scalePreview(factor: Double) {
        liveScale = CanvasGeometry.clampZoom(view.zoom * liveScale * factor) / view.zoom
    }

    /** 第二个指针按下，将尚未提交的单指预览收回，再由整张画布接手缩放。 */
    fun cancelSinglePointerGesture() {
        if (viewTarget != null) commitView(view)
        liveOffset = CanvasPoint.ZERO
        dragIds = emptySet()
        dragDelta = CanvasPoint.ZERO
        resizingId = null
        linkDrag = null
        draftStroke = null
        menuFor = null
    }

    /** 松手：先按锚点缩放，再平移（与画面变换的次序一致）。 */
    fun commitLive() {
        userActed()
        var v = view
        if (liveScale != 1.0) v = CanvasGeometry.zoom(v, v.zoom * liveScale, liveAnchor, viewSize)
        if (liveOffset != CanvasPoint.ZERO) v = CanvasGeometry.pan(v, liveOffset.x, liveOffset.y)
        liveScale = 1.0
        liveOffset = CanvasPoint.ZERO
        commitView(v)
    }

    /** 滚轮（模拟器的鼠标、外接鼠标）：以指针为中心缩放，直接提交。 */
    fun wheelZoom(factor: Double, anchorDp: CanvasPoint) {
        userActed()
        commitView(CanvasGeometry.zoom(view, view.zoom * factor, anchorDp, viewSize))
    }

    /** 已提交视图加上进行中的手势（点阵用）。 */
    fun liveView(): CanvasView {
        var v = view
        if (liveScale != 1.0) v = CanvasGeometry.zoom(v, v.zoom * liveScale, liveAnchor, viewSize)
        if (liveOffset != CanvasPoint.ZERO) v = CanvasGeometry.pan(v, liveOffset.x, liveOffset.y)
        return v
    }

    val visibleRect: CanvasRect get() = CanvasGeometry.visibleRect(view, viewSize)

    fun screen(p: CanvasPoint): CanvasPoint = CanvasGeometry.toScreen(p, view, viewSize)
    fun canvas(p: CanvasPoint): CanvasPoint = CanvasGeometry.toCanvas(p, view, viewSize)

    // —— 显示用的外框 ——

    /** 对象当前显示用的外框：叠上拖动中的位移、手柄的临时尺寸、编辑中长出来的高度。 */
    fun displayFrame(node: CanvasNode): CanvasRect {
        val f = displayRect(node)
        return if (node.id in dragIds) f.offset(dragDelta.x, dragDelta.y) else f
    }

    /** 不含拖动位移的外框。排版只读它，拖动时不必重组，只重新摆位置。 */
    fun displayRect(node: CanvasNode): CanvasRect {
        if (resizingId == node.id) return resizeFrame
        val h = editingHeight
        if (editingId == node.id && h != null && !node.fixedHeight) return node.frame.copy(h = h)
        // AI 重排时的滑动（内容已经写进文档，显示上从旧位置滑过去）
        return anim.frame(node.id, node.frame)
    }

    /** 连线在画布坐标里的曲线：两端按显示中的外框取；正在移动的一端按方向现算边。 */
    fun edgeCurve(edge: CanvasEdge): CanvasCurve? {
        val from = doc.node(edge.fromNode) ?: return null
        val to = doc.node(edge.toNode) ?: return null
        val a = displayFrame(from)
        val b = displayFrame(to)
        val moving = from.id in dragIds || to.id in dragIds || resizingId == from.id || resizingId == to.id ||
            (editingId != null && (editingId == from.id || editingId == to.id))
        val auto = CanvasGeometry.sides(a, b)
        val sa = if (moving) auto.first else edge.fromSide ?: auto.first
        val sb = if (moving) auto.second else edge.toSide ?: auto.second
        return CanvasGeometry.curve(a, sa, b, sb)
    }

    // —— 改内容（每次一步撤销） ——

    private fun apply(change: (CanvasDoc) -> CanvasDoc): Boolean {
        if (locked) return false
        document.view = currentTarget()
        return document.edit(change)
    }

    private fun <T> applyWith(change: (CanvasDoc) -> Pair<CanvasDoc, T>?): T? {
        if (locked) return null
        document.view = currentTarget()
        return document.editWith(change)
    }

    val canUndo: Boolean get() = document.canUndo && editingId == null && !locked
    val canRedo: Boolean get() = document.canRedo && editingId == null && !locked

    fun undo() {
        if (editingId != null || locked) return
        editAfterViewSettles = null
        val aiStep = document.aiStepOnTop
        if (document.undo()) {
            dropStaleSelection()
            // 撤掉的是 AI 那一步：视图回到请求前存的那个
            if (aiStep) {
                document.view?.let { animateView(it) }
                ai?.onAiDocStepUndone()
            }
        }
    }

    fun redo() {
        if (editingId != null || locked) return
        editAfterViewSettles = null
        if (document.redo()) dropStaleSelection()
    }

    internal fun dropStaleSelection() {
        storedSelection = selection
    }

    // —— 选中 ——

    val selectedNode: CanvasNode? get() = (selection as? CanvasSelection.Node)?.let { doc.node(it.id) }
    val selectedEdge: CanvasEdge? get() = (selection as? CanvasSelection.Edge)?.let { doc.edge(it.id) }
    internal val selectedNodeIds: Set<String>
        get() = when (val current = selection) {
            is CanvasSelection.Node -> setOf(current.id)
            is CanvasSelection.Nodes -> current.ids
            else -> emptySet()
        }

    fun isSelected(id: String): Boolean =
        (selection as? CanvasSelection.Node)?.id == id || id in multiSelection || connectingFrom == id

    private fun nodeSelection(ids: Set<String>): CanvasSelection = when {
        ids.isEmpty() -> CanvasSelection.None
        ids.size == 1 && !isSelecting -> CanvasSelection.Node(ids.single())
        else -> CanvasSelection.Nodes(ids)
    }

    private fun toggleSelectedNode(id: String) {
        val current = selectedNodeIds.filterTo(mutableSetOf()) { doc.node(it)?.kind?.isContent == true }
        if (!current.remove(id)) current.add(id)
        selection = nodeSelection(current)
    }

    /** 单击对象。[at] 是点中的画布位置（分组框里先看有没有点中连线）。 */
    fun tap(id: String, at: CanvasPoint? = null, extendSelection: Boolean = false) {
        val node = doc.node(id) ?: return
        val kind = node.kind ?: return
        if (extendSelection && !kind.isContent) return
        editAfterViewSettles = null
        menuFor = null
        userActed()
        if (editingId == null) focusCanvas()
        if (kind == CanvasItemKind.GROUP && at != null && connectingFrom == null && !isSelecting && editingId == null) {
            CanvasGeometry.hitEdge(at, doc, EDGE_HIT_TOLERANCE / view.zoom)?.let { tapEdge(it); return }
        }
        if (editingId != null && editingId != id) finishEditing()
        if (extendSelection && editingId == null) {
            connectingFrom = null
            toggleSelectedNode(id)
            return
        }
        connectingFrom?.let { from ->
            if (kind.isContent && from != id) applyWith { CanvasEdits.connect(it, from, id) }
            connectingFrom = null
            selection = CanvasSelection.Node(id)
            return
        }
        if (isSelecting) {
            if (kind.isContent) toggleSelectedNode(id)
            return
        }
        // 对已选中的便签、文本再单击一次：进入编辑
        if (selection == CanvasSelection.Node(id) && kind.isText && editingId == null) {
            beginEditing(id)
            return
        }
        selection = CanvasSelection.Node(id)
    }

    /** 单击空白处：结束编辑、取消连线、清空选中。也可能点中了连线或分组框的空白。[at] 为 null 时（无障碍点击）只做清理。 */
    fun tapBackground(at: CanvasPoint?, extendSelection: Boolean = false) {
        if (extendSelection) return
        editAfterViewSettles = null
        menuFor = null
        userActed()
        if (editingId == null) focusCanvas()
        if (editingId != null) { finishEditing(); return }
        if (connectingFrom != null) { connectingFrom = null; return }
        if (isSelecting) { selection = CanvasSelection.None; return }
        if (at != null) {
            val p = canvas(at)
            CanvasGeometry.hitEdge(p, doc, EDGE_HIT_TOLERANCE / view.zoom)?.let { selection = CanvasSelection.Edge(it); return }
            CanvasGeometry.hitNode(p, doc)?.takeIf { doc.node(it)?.kind == CanvasItemKind.GROUP }?.let {
                selection = CanvasSelection.Node(it)
                return
            }
        }
        selection = CanvasSelection.None
    }

    /** 单击连线（无障碍入口或标注胶囊）。编辑、连线、选择模式下当作点空白。 */
    fun tapEdge(id: String, extendSelection: Boolean = false) {
        if (extendSelection || doc.edge(id) == null) return
        editAfterViewSettles = null
        if (editingId != null || connectingFrom != null || isSelecting) {
            tapBackground(null)
            return
        }
        menuFor = null
        userActed()
        focusCanvas()
        selection = CanvasSelection.Edge(id)
    }

    fun toggleSelecting() {
        finishEditing()
        exitDrawMode()
        connectingFrom = null
        isSelecting = !isSelecting
        selection = CanvasSelection.None
    }

    private fun exitModes() {
        exitDrawMode()
        if (isSelecting || multiSelection.isNotEmpty()) selection = CanvasSelection.None
        isSelecting = false
        connectingFrom = null
    }

    // —— 绘制与笔迹 ——

    fun enterDrawMode(tool: CanvasDrawTool = lastDrawTool, context: Context? = null) {
        if (locked || !tool.isDrawing) return
        finishEditing()
        menuFor = null
        panel = null
        isSelecting = false
        connectingFrom = null
        selection = CanvasSelection.None
        if (tool != CanvasDrawTool.ERASE) {
            CanvasDrawPrefs.setLastTool(context, tool)
        }
        if (drawTool != tool) drawTool = tool
        drawPanMode = false
        draftStroke = null
    }

    fun exitDrawMode() {
        drawTool = CanvasDrawTool.SELECT
        drawPanMode = false
        draftStroke = null
    }

    fun commitStroke(stroke: TabletopStroke): Boolean {
        draftStroke = null
        if (locked || stroke.points.isEmpty()) return false
        return apply { TabletopEdits.addStroke(it, stroke) }
    }

    fun eraseStrokeAt(
        canvasX: Double,
        canvasY: Double,
        tolerance: Double = 20.0 / view.zoom,
    ): Boolean {
        if (locked) return false
        val hitId = TabletopMath.hitTestStroke(doc.tabletopStrokes, canvasX, canvasY, tolerance) ?: return false
        return apply { TabletopEdits.removeStroke(it, hitId) }
    }

    fun eraseAlongSegment(
        fromX: Double,
        fromY: Double,
        toX: Double,
        toY: Double,
        tolerance: Double = 20.0 / view.zoom,
    ): Boolean {
        if (locked) return false
        val step = max(4.0, 10.0 / view.zoom)
        var erased = false
        for ((x, y) in StrokeDrawing.sampleEraseSegment(fromX to fromY, toX to toY, step)) {
            if (eraseStrokeAt(x, y, tolerance)) erased = true
        }
        return erased
    }

    fun clearStrokes(): Boolean {
        if (locked || doc.tabletopStrokes.isEmpty()) return false
        return apply { TabletopEdits.clearStrokes(it) }
    }

    // —— 新建 ——

    /** 视图中心的空位（按 [v] 算，默认当前视图）。 */
    private fun spot(size: CanvasSize, v: CanvasView = currentTarget()): CanvasRect =
        CanvasEdits.spot(doc, size, v.center, CanvasGeometry.visibleRect(v, viewSize))

    /** 新建便签或文本：等视图停稳后在中心的空位新建并进入编辑。 */
    fun addText(kind: CanvasItemKind) {
        if (locked) return
        finishEditing()
        exitModes()
        panel = null
        val target = currentTarget()
        val editView = if (target.zoom < TEXT_EDIT_MIN_ZOOM) target.copy(zoom = 1.0) else target
        val previousSelection = selection
        animateView(editView) {
            if (selection != previousSelection || locked) return@animateView
            val size = if (kind == CanvasItemKind.STICKY) CanvasSizes.sticky else CanvasSizes.label
            val spot = spot(size, view)
            val frame = if (visibleRect.contains(spot.center)) spot else spot.offset(view.cx - spot.centerX, view.cy - spot.centerY)
            val id = applyWith { CanvasEdits.addText(it, kind, frame) } ?: return@animateView
            startEditing(id)
        }
    }

    fun addNote(path: String) {
        exitModes()
        val frame = spot(CanvasSizes.note)
        val id = applyWith { CanvasEdits.addFile(it, path, frame) } ?: return
        selection = CanvasSelection.Node(id)
    }

    /** 加入一张仓库里的图片（已有的，或刚导入的），保持原始比例。 */
    fun addImage(path: String) {
        scope.launch {
            val pixels = withContext(Dispatchers.IO) { imagePixelSize(repo, path) }
            exitModes()
            val frame = spot(CanvasSizes.fit(pixels ?: CanvasSize(CanvasSizes.imageBox, CanvasSizes.imageBox), CanvasSizes.imageBox))
            val id = applyWith { CanvasEdits.addFile(it, path, frame) } ?: return@launch
            selection = CanvasSelection.Node(id)
        }
    }

    /** 批量把多张拍照/导入的图片按当前视图中心空位与原图比例加入画布，合并为一步撤销并自动选中新加入的图片。 */
    fun addImagesBatch(paths: List<String>) {
        val validPaths = paths.filter { it.isNotBlank() }
        if (validPaths.isEmpty() || locked) return
        scope.launch {
            val items = withContext(Dispatchers.IO) {
                validPaths.map { it to imagePixelSize(repo, it) }
            }
            if (locked) return@launch
            exitModes()
            val v = currentTarget()
            val visible = if (viewSize.w > 0 && viewSize.h > 0) {
                CanvasGeometry.visibleRect(v, viewSize)
            } else {
                null
            }
            val center = CanvasEdits.placementCenter(doc, v)
            val ids = applyWith { CanvasEdits.addImagesBatch(it, items, center, visible) } ?: return@launch
            selection = when {
                ids.size == 1 -> CanvasSelection.Node(ids.single())
                ids.size > 1 -> CanvasSelection.Nodes(ids.toSet())
                else -> CanvasSelection.None
            }
        }
    }

    /** 在画布图片节点旁生成干净便签并连线原图（单步撤销）。 */
    fun addStickyForImage(imagePath: String, rawText: String, sourceNodeId: String? = null) {
        val cleanText = rawText.trim()
        if (cleanText.isEmpty() || locked) return
        exitModes()
        val stickyId = applyWith { currentDoc ->
            val src = sourceNodeId?.let { currentDoc.node(it) }
                ?: currentDoc.visibleNodes.firstOrNull { it.kind == CanvasItemKind.IMAGE && it.file == imagePath }
            val estimate = CanvasSizes.sticky
            val fittedH = fittedHeight(cleanText, estimate.w, CanvasFontSize.MEDIUM, sticky = true) ?: estimate.h
            val size = CanvasSize(estimate.w, max(estimate.h, fittedH))
            val frame = if (src != null) {
                val desiredCenter = CanvasPoint(src.frame.right + 60.0 + size.w / 2.0, src.frame.centerY)
                CanvasEdits.spot(currentDoc, size, desiredCenter, null)
            } else {
                spot(size)
            }
            val (addedDoc, newId) = CanvasEdits.addText(currentDoc, CanvasItemKind.STICKY, frame, text = cleanText)
            val finalDoc = if (src != null) {
                CanvasEdits.connect(addedDoc, src.id, newId)?.first ?: addedDoc
            } else {
                addedDoc
            }
            finalDoc to newId
        } ?: return
        selection = CanvasSelection.Node(stickyId)
        page.notify("已生成画布便签", "撤销") { undo() }
    }

    /** 粘贴来的文字生成一个文本。 */
    fun addPastedText(text: String) {
        exitModes()
        // 高度先按实际排版量好再落点，量不了时按行数估
        val estimate = CanvasSizes.pastedText(text)
        val h = fittedHeight(text, estimate.w, CanvasFontSize.MEDIUM, sticky = false) ?: estimate.h
        val frame = spot(CanvasSize(estimate.w, max(40.0, h)))
        val id = applyWith { CanvasEdits.addText(it, CanvasItemKind.LABEL, frame, text = text) } ?: return
        selection = CanvasSelection.Node(id)
    }

    // —— 文字编辑 ——

    fun beginEditing(id: String) {
        if (locked || editingId == id) return
        val node = doc.node(id) ?: return
        if (node.kind?.isText != true) return
        finishEditing()
        menuFor = null
        val v = currentTarget()
        val editView = if (v.zoom < TEXT_EDIT_MIN_ZOOM) {
            CanvasView(node.frame.centerX, node.frame.centerY, 1.0)
        } else if (viewTarget != null && !CanvasGeometry.visibleRect(v, viewSize).contains(node.frame.center)) {
            CanvasView(node.frame.centerX, node.frame.centerY, v.zoom)
        } else {
            v
        }
        selection = CanvasSelection.Node(id)
        animateView(editView) {
            if (selection == CanvasSelection.Node(id)) startEditing(id)
        }
    }

    private fun startEditing(id: String) {
        if (locked) return
        val node = doc.node(id) ?: return
        selection = CanvasSelection.Node(id)
        val text = node.text.orEmpty()
        editingValue = TextFieldValue(text, androidx.compose.ui.text.TextRange(text.length))
        editingHeight = null
        editingId = id
    }

    fun onEditingChange(id: String, value: TextFieldValue) {
        if (editingId != id) return
        val node = doc.node(id) ?: return
        editingValue = value
        val fitted = fittedHeight(value.text, node.width, node.fontSize, node.kind == CanvasItemKind.STICKY) ?: return
        val next = max(node.height, max(CanvasSizes.minTextHeight(node), fitted))
        if (editingHeight?.let { kotlin.math.abs(it - next) > 1 } != false) editingHeight = next
    }

    fun onEditorBlur(id: String) {
        if (editingId == id) finishEditing()
    }

    /** 结束编辑：这一整次编辑算一步撤销。空的文本直接删掉，空便签保留。 */
    fun finishEditing() {
        editAfterViewSettles = null
        val id = editingId ?: return
        val node = doc.node(id)
        val text = editingValue.text
        val height = editingHeight
        editingId = null
        editingHeight = null
        focusCanvas()
        if (node == null) return
        if (text.isBlank() && node.kind == CanvasItemKind.LABEL) {
            apply { CanvasEdits.delete(it, listOf(id)) }
            if (selection == CanvasSelection.Node(id)) selection = CanvasSelection.None
            return
        }
        apply { d ->
            val withText = CanvasEdits.setText(d, id, text)
            if (height != null) CanvasEdits.fitTextHeight(withText, id, height) else withText
        }
    }

    /**
     * 文字在给定宽度下需要的高度（画布单位），与 [CanvasTextNode] 的内边距一致：
     * 便签四周 16、文本 6，上下再留 4。量不了（界面还没起来）时返回 null。
     */
    fun fittedHeight(text: String, width: Double, size: CanvasFontSize, sticky: Boolean): Double? {
        val m = measurer ?: return null
        val d = density ?: return null
        val padding = if (sticky) 16.0 else 6.0
        val widthPx = with(d) { max(20.0, width - padding * 2).dp.roundToPx() }
        val style = TextStyle(fontSize = with(d) { size.points.dp.toSp() }, textAlign = TextAlign.Center)
        val result = m.measure(text.ifEmpty { " " }, style, constraints = Constraints(maxWidth = widthPx))
        val h = with(d) { result.size.height.toDp().value.toDouble() }
        return ceil(h) + padding * 2 + 8
    }

    // —— 对象操作 ——

    fun startDrag(id: String) {
        if (locked) return
        menuFor = null
        if (editAfterViewSettles != null) commitView(view)
        finishEditing()
        dragIds = CanvasEdits.dragSet(doc, listOf(id))
        dragDelta = CanvasPoint.ZERO
        if (!isSelecting) selection = CanvasSelection.Node(id)
    }

    /** [dxDp]、[dyDp] 是视图里的位移；换成画布单位累加。 */
    fun dragBy(dxDp: Double, dyDp: Double) {
        dragDelta = CanvasPoint(dragDelta.x + dxDp / view.zoom, dragDelta.y + dyDp / view.zoom)
    }

    fun endDrag() {
        val ids = dragIds
        val d = dragDelta
        dragIds = emptySet()
        dragDelta = CanvasPoint.ZERO
        if (ids.isNotEmpty()) apply { CanvasEdits.move(it, ids, Math.round(d.x).toDouble(), Math.round(d.y).toDouble()) }
    }

    fun resizePreview(id: String, frame: CanvasRect) {
        resizingId = id
        resizeFrame = frame
    }

    fun endResize() {
        val id = resizingId ?: return
        val frame = resizeFrame
        resizingId = null
        apply { CanvasEdits.resize(it, id, frame) }
    }

    fun setColor(id: String, color: String?) = apply { CanvasEdits.setColor(it, id, color) }

    /** 改字号：没手动拖过尺寸的便签、文本，高度按新字号重新贴合文字，同一步撤销。 */
    fun setFontSize(id: String, size: CanvasFontSize) {
        val node = doc.node(id) ?: return
        if (node.kind?.isText != true) return
        val fitted = if (node.fixedHeight) null else fittedHeight(node.text.orEmpty(), node.width, size, node.kind == CanvasItemKind.STICKY)
        apply { d ->
            val sized = CanvasEdits.setFontSize(d, id, size)
            if (fitted != null) CanvasEdits.fitTextHeight(sized, id, fitted) else sized
        }
    }

    fun setTier(id: String, tier: CanvasSizes.Tier) {
        apply { d ->
            val sized = CanvasEdits.setTier(d, id, tier)
            // 文本的宽度变了，高度重新贴合文字
            val n = sized.node(id)
            if (n != null && n.kind == CanvasItemKind.LABEL) {
                fittedHeight(n.text.orEmpty(), n.width, n.fontSize, sticky = false)?.let { CanvasEdits.fitTextHeight(sized, id, it) } ?: sized
            } else sized
        }
    }

    fun bringToFront(id: String) = apply { CanvasEdits.bringToFront(it, id) }
    fun sendToBack(id: String) = apply { CanvasEdits.sendToBack(it, id) }

    fun duplicate(id: String) {
        val copy = applyWith { CanvasEdits.duplicate(it, id) } ?: return
        selection = CanvasSelection.Node(copy)
    }

    fun delete(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val count = ids.size
        val hadMultiSelection = selection is CanvasSelection.Nodes
        if (!apply { CanvasEdits.delete(it, ids) }) return
        if (connectingFrom in ids) connectingFrom = null
        if (hadMultiSelection) dropStaleSelection() else selection = CanvasSelection.None
        page.notify(if (count > 1) "已删除 $count 个对象" else "已删除", "撤销") { undo() }
    }

    fun startConnecting(id: String) {
        finishEditing()
        menuFor = null
        selection = CanvasSelection.Node(id)
        connectingFrom = id
        page.notify("单击要连到的对象", null, null)
    }

    /** 从连接点拖出时更新临时终点。 */
    fun linkDragTo(from: String, to: CanvasPoint) {
        linkDrag = from to to
    }

    fun endLinkDrag() {
        val (from, p) = linkDrag ?: return
        linkDrag = null
        val target = CanvasGeometry.hitNode(p, doc) ?: return
        if (target == from || doc.node(target)?.kind?.isContent != true) return
        applyWith { CanvasEdits.connect(it, from, target) }
        selection = CanvasSelection.Node(target)
    }

    // —— 连线 ——

    fun setArrow(id: String, arrow: CanvasArrow) = apply { CanvasEdits.setArrow(it, id, arrow) }
    fun setEdgeLabel(id: String, label: String) = apply { CanvasEdits.setEdgeLabel(it, id, label) }
    fun setEdgeColor(id: String, color: String?) = apply { CanvasEdits.setEdgeColor(it, id, color) }

    fun deleteEdge(id: String) {
        if (!apply { CanvasEdits.deleteEdge(it, id) }) return
        selection = CanvasSelection.None
        page.notify("已删除连线", "撤销") { undo() }
    }

    // —— 分组 ——

    fun groupSelection() {
        val gid = applyWith { CanvasEdits.group(it, multiSelection) } ?: return
        exitModes()
        selection = CanvasSelection.Node(gid)
    }

    fun deleteSelection() = delete(multiSelection)

    internal val blocksCanvasKeyboard: Boolean
        get() = editingId != null || renamingGroup != null || labelingEdge != null || groupConfirmation != null ||
            ai?.confirmRequest != null || menuFor != null || panel != null

    internal fun deleteCurrentSelection() {
        if (blocksCanvasKeyboard || locked || dragIds.isNotEmpty() || resizingId != null || linkDrag != null) return
        when (val current = selection) {
            is CanvasSelection.Node -> {
                if (doc.node(current.id)?.kind == CanvasItemKind.GROUP) requestGroupAction(current.id, CanvasGroupAction.DELETE)
                else delete(listOf(current.id))
            }
            is CanvasSelection.Nodes -> deleteSelection()
            is CanvasSelection.Edge -> deleteEdge(current.id)
            CanvasSelection.None -> Unit
        }
    }

    fun selectAllNodes() {
        if (locked) return
        val ids = doc.visibleNodes.filter { it.kind?.isContent == true }.mapTo(mutableSetOf()) { it.id }
        selection = nodeSelection(ids)
    }

    fun duplicateCurrentSelection() {
        if (locked) return
        when (val current = selection) {
            is CanvasSelection.Node -> {
                if (doc.node(current.id)?.kind?.isContent == true) duplicate(current.id)
            }
            is CanvasSelection.Nodes -> {
                val created = mutableSetOf<String>()
                val changed = apply { startDoc ->
                    var cur = startDoc
                    for (id in current.ids) {
                        if (cur.node(id)?.kind?.isContent != true) continue
                        val res = CanvasEdits.duplicate(cur, id) ?: continue
                        cur = res.first
                        created += res.second
                    }
                    cur
                }
                if (changed && created.isNotEmpty()) {
                    selection = nodeSelection(created)
                }
            }
            else -> Unit
        }
    }

    fun ungroupSelectedGroup() {
        if (locked) return
        val id = (selection as? CanvasSelection.Node)?.id ?: return
        if (doc.node(id)?.kind != CanvasItemKind.GROUP) return
        if (!apply { CanvasEdits.deleteGroupOnly(it, id) }) return
        dropStaleSelection()
        page.notify("已解组", "撤销") { undo() }
    }

    fun nudgeSelectedNodes(dx: Double, dy: Double) {
        if (locked) return
        val ids = when (val cur = selection) {
            is CanvasSelection.Node -> listOf(cur.id)
            is CanvasSelection.Nodes -> cur.ids.toList()
            else -> emptyList()
        }
        if (ids.isEmpty()) return
        userActed()
        apply { CanvasEdits.move(it, ids, dx, dy) }
    }

    fun panBy(dx: Double, dy: Double) {
        userActed()
        commitView(CanvasGeometry.pan(currentTarget(), dx, dy))
    }

    fun editCurrentSelection() {
        if (locked) return
        val id = (selection as? CanvasSelection.Node)?.id ?: return
        val k = doc.node(id)?.kind ?: return
        if (k == CanvasItemKind.STICKY || k == CanvasItemKind.LABEL) {
            beginEditing(id)
        }
    }

    fun selectNodesInScreenRect(a: CanvasPoint, b: CanvasPoint, additive: Boolean = false) {
        val ca = canvas(a)
        val cb = canvas(b)
        val minX = minOf(ca.x, cb.x)
        val minY = minOf(ca.y, cb.y)
        val rect = CanvasRect(minX, minY, maxOf(ca.x, cb.x) - minX, maxOf(ca.y, cb.y) - minY)
        if (rect.w < 2.0 && rect.h < 2.0) return
        val hitIds = doc.visibleNodes
            .filter { it.kind?.isContent == true && it.frame.intersects(rect) }
            .mapTo(mutableSetOf()) { it.id }
        val base = if (!additive) emptySet() else when (val cur = selection) {
            is CanvasSelection.Node -> if (doc.node(cur.id)?.kind?.isContent == true) setOf(cur.id) else emptySet()
            is CanvasSelection.Nodes -> cur.ids
            else -> emptySet()
        }
        selection = nodeSelection(base + hitIds)
    }

    internal fun requestGroupAction(id: String, action: CanvasGroupAction) {
        menuFor = null
        if (locked || doc.node(id)?.kind != CanvasItemKind.GROUP) return
        groupConfirmation = CanvasGroupConfirmation(id, action)
    }

    internal fun dismissGroupAction() {
        groupConfirmation = null
    }

    internal fun confirmGroupAction() {
        val (id, action) = groupConfirmation ?: return
        dismissGroupAction()
        if (doc.node(id)?.kind != CanvasItemKind.GROUP) return
        val changed = apply { doc ->
            when (action) {
                CanvasGroupAction.UNGROUP -> CanvasEdits.deleteGroupOnly(doc, id)
                CanvasGroupAction.DELETE -> CanvasEdits.deleteGroupAndContents(doc, id)
            }
        }
        if (!changed) return
        dropStaleSelection()
        val message = when (action) {
            CanvasGroupAction.UNGROUP -> "已解组"
            CanvasGroupAction.DELETE -> "已删除分组"
        }
        page.notify(message, "撤销") { undo() }
    }

    fun renameGroup(id: String, label: String) {
        val trimmed = label.trim()
        apply { d -> CanvasEdits.update(d, id) { it.copy(label = trimmed.ifEmpty { null }) } }
    }

    fun renameModel(id: String, newName: String) {
        apply { d -> TabletopEdits.renameModel(d, id, newName) }
    }

    /** 在窗内极简 3D 预览弹窗中查看画布本地 `.glb` / `.usdz` 模型节点。 */
    fun previewModel(id: String) {
        val node = doc.node(id) ?: return
        val path = node.file.orEmpty()
        if (path.isBlank() || !repo.files.file(path).exists()) {
            page.notify("找不到模型文件", null, null)
            return
        }
        val displayName = node.tabletopModelDisplayName ?: VaultPaths.title(path).ifBlank { "3D 模型" }
        page.dialog = PageDialog.PreviewModel(
            modelPath = path,
            displayName = displayName,
        )
    }

    // —— 打开笔记 ——

    fun openNote(path: String) = page.openInNewWindow(path)
    fun openNoteInNewTab(path: String) = page.openInNewTab(path)
    fun locateInStarMap(path: String) = page.openStarMap(path)

    /** 在窗内沉浸灯箱中查看画布图片节点，自动带上本画布全部图片作为翻页列表。 */
    fun viewImage(path: String, nodeId: String? = null) {
        if (path.isBlank() || path !in repo.index.files || !repo.files.file(path).exists()) {
            page.notify("找不到图片", null, null)
            return
        }
        val resolvedNodeId = nodeId ?: doc.visibleNodes.firstOrNull { it.kind == CanvasItemKind.IMAGE && it.file == path }?.id
        val playlist = PhotoPlaylistExtractor.fromCanvas(doc, repo.index)
        page.dialog = PageDialog.ViewImage(
            path = path,
            playlist = playlist,
            origin = com.fuan.notes.ui.page.PhotoLightboxOrigin.CANVAS,
            canvasNodeId = resolvedNodeId,
        )
    }

    /** 便签、文本里单击 `[[双链]]`：在右侧新窗口打开那篇笔记。 */
    fun followLink(target: String) {
        val path = repo.index.resolve(target, document.path)
        if (path == null) page.notify("找不到「$target」", null, null)
        else if (path.endsWith(".md", ignoreCase = true)) openNote(path)
        else page.open(path)
    }

    // —— 导入与粘贴 ——

    /** 把照片、文件或剪贴板里的图片复制到 `附件/`，依次加到视图中心的空位。 */
    fun importUris(context: Context, uris: List<Uri>): Job? {
        if (uris.isEmpty() || locked) return null
        panel = null
        return scope.launch {
            for (uri in uris) {
                try {
                    val path = CanvasImport.copyToVault(context, repo, uri)
                    val pixels = withContext(Dispatchers.IO) { imagePixelSize(repo, path) }
                    exitModes()
                    val frame = spot(CanvasSizes.fit(pixels ?: CanvasSize(CanvasSizes.imageBox, CanvasSizes.imageBox), CanvasSizes.imageBox))
                    applyWith { CanvasEdits.addFile(it, path, frame) }?.let { selection = CanvasSelection.Node(it) }
                } catch (e: Exception) {
                    page.notify("导入失败：${e.message ?: "无法读取图片"}", null, null)
                }
            }
        }
    }

    /** Ctrl+V 或面板里的「粘贴」：图片优先，其次是文字。 */
    fun pasteFromClipboard(context: Context) {
        if (editingId != null || locked) return
        val clip = CanvasImport.readClipboard(context)
        when {
            clip.images.isNotEmpty() -> importUris(context, clip.images)
            !clip.text.isNullOrEmpty() -> addPastedText(clip.text)
            else -> page.notify("剪贴板里没有图片或文字", null, null)
        }
    }

    // —— 生命周期 ——

    /** 切到别的标签时，收起文字编辑和可能正在等待动画的输入框。 */
    internal fun hideCanvas() {
        keyboardInput.setCanvasFocused(false)
        focusCanvas = {}
        draftStroke = null
        clearLocatePulse()
        finishEditing()
    }

    /** 标签离开画布或关闭时：结束编辑、记下视图（随后由仓库保存进 `fuan.view`）。 */
    fun dispose() {
        hideCanvas()
        ai?.dispose()
        ai = null
        commitView(view)
        repo.releaseCanvas(document)
    }

    companion object {
        private const val TEXT_EDIT_MIN_ZOOM = 0.7
        private const val DEFAULT_VIEW_ANIM_MS = 260
        private const val FOCUS_ANIM_DURATION_MS = 320
        private const val LOCATE_PULSE_DURATION_MS = 600
        private const val GROUP_FIT_MARGIN = 64.0
        private const val BOTTOM_BAR_INSET = 32.0

        /** 连线的命中容差（视图里的 dp，不随缩放）。 */
        const val EDGE_HIT_TOLERANCE = 30.0

        /** 读图片的像素尺寸（只读文件头）。 */
        fun imagePixelSize(repo: VaultRepository, path: String): CanvasSize? = runCatching {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(repo.files.file(path).path, o)
            if (o.outWidth > 0 && o.outHeight > 0) CanvasSize(o.outWidth.toDouble(), o.outHeight.toDouble()) else null
        }.getOrNull()
    }
}
