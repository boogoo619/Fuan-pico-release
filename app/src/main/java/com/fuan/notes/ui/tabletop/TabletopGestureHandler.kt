package com.fuan.notes.ui.tabletop

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Density
import com.fuan.notes.core.canvas.CanvasDrawTool
import com.fuan.notes.core.canvas.CanvasNode
import com.fuan.notes.core.canvas.CanvasTabletopKind
import com.fuan.notes.core.canvas.LiveStrokeFilter
import com.fuan.notes.core.canvas.StrokeDrawing
import com.fuan.notes.core.canvas.TabletopEdits
import com.fuan.notes.core.canvas.TabletopMath
import com.fuan.notes.core.canvas.TabletopStroke
import com.fuan.notes.core.canvas.TabletopStrokeKind
import com.fuan.notes.core.canvas.tabletopElevation
import com.fuan.notes.core.canvas.tabletopKind
import com.fuan.notes.core.canvas.tabletopModelScale
import com.fuan.notes.core.canvas.tabletopYaw
import com.pico.spatial.core.ecs.ViewCoordinateSpace
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.foundation.gesture.SpatialDragValue
import com.pico.spatial.ui.foundation.gesture.SpatialPointerInfo
import com.pico.spatial.ui.foundation.gesture.SpatialScaleValue
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.data.InputDevicePose
import com.pico.spatial.ui.foundation.gesture.data.InteractionKind
import com.pico.spatial.ui.foundation.gesture.detectSpatialDragGesture
import com.pico.spatial.ui.foundation.gesture.detectSpatialPointerEvent
import com.pico.spatial.ui.foundation.gesture.detectSpatialScaleGesture
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture
import com.pico.spatial.ui.geometry.Offset3D
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.PhysicalLengthConverter
import kotlinx.coroutines.CancellationException
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 桌面沙盘空间手势协调器与仲裁器（SPEC §6.3, §8 M3；docs/pitfalls/pico.md #22）。
 *
 * 1. **`PointerEventPass.Initial` 全局双指抢占（`targetedToEntity = null`）**：
 *    - 在 `Initial` 阶段先监听非消费空间指针（`detectSpatialPointerEvent(..., null)`）记录 3D 位置与射线位姿，
 *      再运行全局缩放（`detectSpatialScaleGesture(..., targetedToEntity = null)`），任意位置或跨物体双指捏合均可命中；
 *    - 一旦检测到 `>= 2` 根手指按下，立即取消进行中的单手节点拖动、手柄拖拽或地面笔迹草稿（**绝不写入撤销栈**）
 *      并恢复抢占前选区，同时执行双指中心平移 + 锚点缩放，直到所有手指全部抬起；
 * 2. **`detectSpatialTapGesture(TargetEntity.any())`**：
 *    - 节点单击选中，380 ms 内双击笔记/图片卡触发打开回调、双击文本卡进入编辑；
 *    - 桌面单击清空选中，或在 `ERASE` 模式下按画布容差擦除笔迹；
 * 3. **`detectSpatialDragGesture(TargetEntity.any())`**：
 *    - 节点本体拖动：仅在 `SELECT` 且非 `aiLocked` 下沿水平 `XZ` 滑动（`elevation` 保持不变；分组带成员联动），松手提交 1 步撤销；
 *    - `↑↓` 升降手柄拖动：调整 `elevation` 并经 `TabletopMath.snapElevation` 磁吸，松手提交 1 步撤销；
 *    - 贴地圆弧手柄拖动：调整单节点 `yaw` 朝向并经 `TabletopMath.snapYaw`（`45° ± 4°`）磁吸，松手提交 1 步撤销；
 *    - 桌面拖动：`SELECT` 模式平移 `tableView`；`DRAW_*` 模式将射线/命中点变换到 `worldRoot` `Y = 0` 平面
 *      （`TabletopMath.intersectGroundPlane` + `>= 4.0` 单位抽稀），实时预览 `draftStroke` 并在松手提交 1 步撤销；
 *      `ERASE` 模式沿轨迹连续擦除笔迹。
 */
class TabletopGestureHandler(
    private val state: TabletopState,
    private val scene: TabletopScene,
    private val context: Context,
    private val density: Density,
    private val lengthConverter: PhysicalLengthConverter,
    private val onOpenNode: (CanvasNode) -> Unit = {},
) {
    var modifierMultiSelect: Boolean = false
    private var twoHandPreempting = false
    private var pendingScaleDelta: SpatialScaleValue? = null
    private val activePointerInfos = HashMap<Long, SpatialPointerInfo>()
    private var activeDrag: DragSession? = null
    private var preTouchSelectedIds: Set<String>? = null
    private var lastTwoHandPairIds: Pair<Long, Long>? = null
    private var lastTwoHandMidWorld: Pair<Float, Float>? = null
    private var lastTwoHandSpanM: Float? = null

    private var lastTapNodeId: String? = null
    private var lastTapUptimeMs: Long = 0L

    private sealed interface DragSession {
        data class NodeMove(
            val nodeId: String,
            var totalViewPx: Offset3D = Offset3D.Zero,
        ) : DragSession

        data class Elevation(
            val nodeId: String,
            val startElevation: Float,
            var accumElevation: Float = 0f,
        ) : DragSession

        data class Yaw(
            val nodeId: String,
            val startYawDeg: Float,
            val centerWorldX: Float,
            val centerWorldZ: Float,
            var startPointerAngleDeg: Float?,
            var accumFallbackDxM: Float = 0f,
        ) : DragSession

        data class ModelScale(
            val nodeId: String,
            val startScale: Double,
            var accumDiagM: Float = 0f,
        ) : DragSession

        data object DeckPan : DragSession

        data class GroundStroke(
            val strokeId: String,
            val kind: TabletopStrokeKind,
            val startOffsetPx: Offset3D,
            var totalDragPx: Offset3D = Offset3D.Zero,
            val filter: LiveStrokeFilter? = null,
            var circleCenter: Pair<Double, Double>? = null,
            var circleEdge: Pair<Double, Double>? = null,
        ) : DragSession

        data class GroundErase(
            val startOffsetPx: Offset3D,
            var totalDragPx: Offset3D = Offset3D.Zero,
            var lastCanvasPt: Pair<Double, Double>? = null,
        ) : DragSession
    }

    /** 供 M4 将整套沙盘手势挂接到 [SpatialView] 的 `Modifier`。 */
    fun attach(modifier: Modifier): Modifier = modifier
        // 1. Initial 阶段最先监听非消费空间指针（targetedToEntity = null 覆盖跨物体与空白区）
        .pointerInput(state, scene, context) {
            try {
                InitialPassPointerInput(this).detectSpatialPointerEvent(
                    context = context,
                    targetedToEntity = null,
                ) { infos ->
                    for (info in infos) {
                        if (info.isUpEvent() || !info.pressed) {
                            activePointerInfos.remove(info.pointerId.value)
                        } else {
                            activePointerInfos[info.pointerId.value] = info
                        }
                    }
                    false
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w(TAG, "空间指针监听异常", t)
            }
        }
        // 2. Initial 阶段全局捕获 SDK 空间缩放（targetedToEntity = null 允许跨实体/空白处双指捏合）
        .pointerInput(state, scene, context) {
            try {
                InitialPassPointerInput(this).detectSpatialScaleGesture(
                    context = context,
                    targetedToEntity = null,
                    onScale = { pendingScaleDelta = it },
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w(TAG, "空间缩放手势异常", t)
            }
        }
        // 3. Initial 阶段双指抢占：取消进行中的单手操作并恢复误触选区，同步执行双指平移与锚点缩放
        .pointerInput(state, scene) {
            watchTwoHandPreemption()
        }
        // 4. 单指单击与双击
        .pointerInput(state, scene, context) {
            try {
                detectSpatialTapGesture(context, TargetEntity.any()) { tap ->
                    if (twoHandPreempting) return@detectSpatialTapGesture
                    handleTap(tap.position, scene.resolveHitTarget(tap.targetEntity))
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w(TAG, "空间单击手势异常", t)
            }
        }
        // 5. 单指拖拽（节点平拖 / 升降手柄 / 旋转手柄 / 桌面平移 / 贴地笔迹 / 橡皮擦）
        .pointerInput(state, scene, context) {
            try {
                detectSpatialDragGesture(
                    context = context,
                    targetedToEntity = TargetEntity.any(),
                    onDragStart = { startOffset, value -> handleDragStart(startOffset, value) },
                    onDragEnd = { handleDragEnd() },
                    onDragCancel = { handleDragCancel() },
                onDrag = { value -> handleDrag(value) },
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w(TAG, "空间拖拽手势异常", t)
            }
        }
        // 6. 鼠标滚轮 & 手柄摇杆（系统转译 ACTION_SCROLL）围绕光标地面交点缩放沙盘
        .pointerInput(state, scene) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    if (event.type != PointerEventType.Scroll) continue
                    val change = event.changes.firstOrNull() ?: continue
                    val dy = change.scrollDelta.y
                    if (dy == 0f) continue
                    val factor = exp(-dy * 0.12f)
                    val anchor = latestActivePointerWorld()
                        ?: viewOffsetToWorldGround(Offset3D(change.position.x, change.position.y, 0f))
                    if (anchor != null) {
                        state.zoomAt(factor, anchor.first, anchor.second)
                    } else {
                        state.zoomBy(factor)
                    }
                    change.consume()
                }
            }
        }

    // —— 双指抢占与全局平移/锚点缩放 ——

    private suspend fun PointerInputScope.watchTwoHandPreemption() {
        var prevPressedCount = 0
        try {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.type == PointerEventType.Scroll) continue
                    val pressedChanges = event.changes.filter { it.pressed }
                    val pressed = pressedChanges.size

                    if (prevPressedCount == 0 && pressed > 0) {
                        preTouchSelectedIds = state.selectedNodeIds
                        lastTwoHandPairIds = null
                        lastTwoHandMidWorld = null
                        lastTwoHandSpanM = null
                        pendingScaleDelta = null
                    }
                    prevPressedCount = pressed

                    if (!twoHandPreempting && pressed >= 2) {
                        twoHandPreempting = true
                        activeDrag = null
                        state.cancelLiveGestures()
                        preTouchSelectedIds?.let { state.restoreSelection(it) }
                        preTouchSelectedIds = null
                    }

                    if (!twoHandPreempting) {
                        if (pressed == 0) {
                            preTouchSelectedIds = null
                        }
                        continue
                    }

                    if (pressed >= 2) {
                        val c0 = pressedChanges[0]
                        val c1 = pressedChanges[1]
                        val w0 = pointerPanWorldXZ(c0)
                        val w1 = pointerPanWorldXZ(c1)

                        var panDx = 0f
                        var panDz = 0f
                        var anchorX = 0f
                        var anchorZ = 0f
                        var curSpan: Float? = null
                        var pairIds: Pair<Long, Long>? = null
                        val prevPairIds = lastTwoHandPairIds
                        val prevSpan = lastTwoHandSpanM
                        if (w0 != null && w1 != null) {
                            val midX = (w0.first + w1.first) * 0.5f
                            val midZ = (w0.second + w1.second) * 0.5f
                            val ids = minOf(c0.id.value, c1.id.value) to maxOf(c0.id.value, c1.id.value)
                            pairIds = ids
                            curSpan = hypot((w1.first - w0.first).toDouble(), (w1.second - w0.second).toDouble()).toFloat()
                            val prevMid = lastTwoHandMidWorld
                            if (ids == prevPairIds && prevMid != null) {
                                panDx = (midX - prevMid.first).coerceIn(-MAX_TWO_HAND_PAN_M, MAX_TWO_HAND_PAN_M)
                                panDz = (midZ - prevMid.second).coerceIn(-MAX_TWO_HAND_PAN_M, MAX_TWO_HAND_PAN_M)
                            }
                            lastTwoHandPairIds = ids
                            lastTwoHandMidWorld = midX to midZ
                            lastTwoHandSpanM = curSpan

                            val a0 = pointerAnchorWorldXZ(c0)
                            val a1 = pointerAnchorWorldXZ(c1)
                            val rawAnchor = if (a0 != null && a1 != null) {
                                ((a0.first + a1.first) * 0.5f) to ((a0.second + a1.second) * 0.5f)
                            } else {
                                midX to midZ
                            }
                            val clampedAnchor = clampWorldToDeck(rawAnchor.first, rawAnchor.second)
                            anchorX = clampedAnchor?.first ?: 0f
                            anchorZ = clampedAnchor?.second ?: 0f
                        } else {
                            lastTwoHandPairIds = null
                            lastTwoHandMidWorld = null
                            lastTwoHandSpanM = null
                        }

                        val sdkScale = pendingScaleDelta?.scaleValue?.takeIf { it.isFinite() && it > 0f }
                        val composeZoom = event.calculateZoom()
                            .takeIf { it.isFinite() && it > 0f && abs(it - 1f) > 1e-4f }
                        val spanZoom = if (
                            sdkScale == null &&
                            composeZoom == null &&
                            pairIds != null &&
                            pairIds == prevPairIds &&
                            prevSpan != null &&
                            prevSpan >= 0.04f &&
                            curSpan != null &&
                            curSpan >= 0.04f
                        ) {
                            (curSpan / prevSpan).takeIf { it.isFinite() && it > 0f }
                        } else {
                            null
                        }
                        val rawZoom = sdkScale ?: composeZoom ?: spanZoom ?: 1f
                        val zoom = rawZoom.coerceIn(MIN_TWO_HAND_ZOOM_STEP, MAX_TWO_HAND_ZOOM_STEP)
                        val hasZoom = abs(zoom - 1f) > 1e-4f
                        val hasPan = hypot(panDx.toDouble(), panDz.toDouble()) > 1e-4
                        if (hasZoom || hasPan) {
                            state.panAndZoomAt(
                                panDxMeters = panDx,
                                panDzMeters = panDz,
                                zoomFactor = if (hasZoom) zoom else 1f,
                                anchorWorldX = anchorX,
                                anchorWorldZ = anchorZ,
                            )
                        }
                        pendingScaleDelta = null
                    } else {
                        lastTwoHandPairIds = null
                        lastTwoHandMidWorld = null
                        lastTwoHandSpanM = null
                        pendingScaleDelta = null
                    }

                    event.changes.forEach { if (it.pressed || it.previousPressed) it.consume() }

                    if (pressed == 0) {
                        twoHandPreempting = false
                        pendingScaleDelta = null
                        lastTwoHandPairIds = null
                        lastTwoHandMidWorld = null
                        lastTwoHandSpanM = null
                        preTouchSelectedIds = null
                    }
                }
            }
        } finally {
            twoHandPreempting = false
            pendingScaleDelta = null
            lastTwoHandPairIds = null
            lastTwoHandMidWorld = null
            lastTwoHandSpanM = null
            preTouchSelectedIds = null
        }
    }

    // —— 单击与双击 ——

    private fun handleTap(positionPx: Offset3D, target: TabletopScene.HitTarget?) {
        val now = SystemClock.uptimeMillis()
        if (state.toolMode != CanvasDrawTool.SELECT) {
            lastTapNodeId = null
            if (state.toolMode == CanvasDrawTool.ERASE && !state.aiLocked) {
                val canvasPt = viewOffsetToGroundCanvas(positionPx, inputDevicePose = null)
                if (canvasPt != null) {
                    state.eraseStrokeAt(canvasPt.first, canvasPt.second)
                }
            }
            return
        }
        when (target) {
            is TabletopScene.HitTarget.Node -> {
                val nodeId = target.nodeId
                val multi = modifierMultiSelect
                val isDoubleTap = !multi && lastTapNodeId == nodeId && (now - lastTapUptimeMs) in 1L..DOUBLE_TAP_WINDOW_MS
                lastTapNodeId = if (multi) null else nodeId
                lastTapUptimeMs = now
                state.selectNode(nodeId, multi = multi)
                if (isDoubleTap) {
                    lastTapNodeId = null
                    val node = state.doc.node(nodeId) ?: return
                    when (node.tabletopKind) {
                        CanvasTabletopKind.FILE, CanvasTabletopKind.IMAGE -> onOpenNode(node)
                        CanvasTabletopKind.STICKY, CanvasTabletopKind.LABEL, CanvasTabletopKind.TEXT -> {
                            if (!state.aiLocked) state.beginEditNode(nodeId)
                        }
                        else -> Unit
                    }
                }
            }
            is TabletopScene.HitTarget.ElevationHandle -> {
                lastTapNodeId = null
                state.selectNode(target.nodeId, multi = false)
            }
            is TabletopScene.HitTarget.YawHandle -> {
                lastTapNodeId = null
                state.selectNode(target.nodeId, multi = false)
            }
            is TabletopScene.HitTarget.ScaleHandle -> {
                lastTapNodeId = null
                state.selectNode(target.nodeId, multi = false)
            }
            TabletopScene.HitTarget.Deck, null -> {
                lastTapNodeId = null
                if (state.toolMode == CanvasDrawTool.ERASE) {
                    if (!state.aiLocked) {
                        val canvasPt = viewOffsetToGroundCanvas(positionPx, inputDevicePose = null)
                        if (canvasPt != null) {
                            state.eraseStrokeAt(canvasPt.first, canvasPt.second)
                        }
                    }
                } else {
                    state.cancelEditNode()
                    state.clearSelection()
                }
            }
        }
    }

    // —— 拖拽手势分发 ——

    private fun handleDragStart(startOffsetPx: Offset3D, value: SpatialDragValue) {
        if (twoHandPreempting) return
        activeDrag = null
        val target = scene.resolveHitTarget(value.targetEntity)

        // 绘制或擦除模式下，禁用节点本体拖动；抓手平移开关开启时直接平移桌面，否则落在桌面 Y = 0 平面绘制
        if (state.toolMode != CanvasDrawTool.SELECT) {
            if (state.drawPanMode) {
                activeDrag = DragSession.DeckPan
                return
            }
            if (state.aiLocked) return
            when (val kind = state.toolMode.strokeKind) {
                null -> {
                    // ERASE
                    val pt = resolveGroundCanvasPoint(startOffsetPx, value.inputDevicePose)
                    val session = DragSession.GroundErase(startOffsetPx, lastCanvasPt = pt)
                    activeDrag = session
                    if (pt != null) state.eraseStrokeAt(pt.first, pt.second)
                }
                TabletopStrokeKind.CIRCLE -> {
                    val pt = resolveGroundCanvasPoint(startOffsetPx, value.inputDevicePose)
                    val session = DragSession.GroundStroke(
                        strokeId = strokeId(),
                        kind = kind,
                        startOffsetPx = startOffsetPx,
                        circleCenter = pt,
                        circleEdge = pt,
                    )
                    if (pt != null) {
                        state.draftStroke = TabletopStroke(
                            id = session.strokeId,
                            kind = kind,
                            color = state.strokeColor,
                            width = state.strokeWidth,
                            points = listOf(pt, pt),
                        )
                    }
                    activeDrag = session
                }
                else -> {
                    val filter = LiveStrokeFilter(state.strokeSmoothing, state.view.zoom)
                    val session = DragSession.GroundStroke(
                        strokeId = strokeId(),
                        kind = kind,
                        startOffsetPx = startOffsetPx,
                        filter = filter,
                    )
                    val pt = resolveGroundCanvasPoint(startOffsetPx, value.inputDevicePose)
                    if (pt != null && filter.start(pt, SystemClock.uptimeMillis())) {
                        state.draftStroke = TabletopStroke(
                            id = session.strokeId,
                            kind = kind,
                            color = state.strokeColor,
                            width = state.strokeWidth,
                            points = filter.previewPoints(),
                        )
                    }
                    activeDrag = session
                }
            }
            return
        }

        // SELECT 模式
        when (target) {
            is TabletopScene.HitTarget.ElevationHandle -> {
                if (state.aiLocked) return
                val nodeId = target.nodeId
                val startElev = state.doc.node(nodeId)?.tabletopElevation?.toFloat() ?: 0f
                state.selectNode(nodeId, multi = false)
                state.startElevationDrag(nodeId)
                activeDrag = DragSession.Elevation(nodeId, startElev)
            }
            is TabletopScene.HitTarget.YawHandle -> {
                if (state.aiLocked) return
                val nodeId = target.nodeId
                val node = state.doc.node(nodeId) ?: return
                val startYaw = node.tabletopYaw.toFloat()
                val (cxW, czW) = scene.nodeWorldCenter(state, nodeId)
                    ?: TabletopMath.canvasToWorld(node.frame.centerX, node.frame.centerY, state.view)
                val hitW = resolveGroundWorldPoint(startOffsetPx, value.inputDevicePose)
                val startAngle = hitW?.let { (hx, hz) ->
                    angleDegAroundCenter(hx - cxW, hz - czW)
                }
                state.selectNode(nodeId, multi = false)
                state.startYawDrag(nodeId)
                activeDrag = DragSession.Yaw(
                    nodeId = nodeId,
                    startYawDeg = startYaw,
                    centerWorldX = cxW,
                    centerWorldZ = czW,
                    startPointerAngleDeg = startAngle,
                )
            }
            is TabletopScene.HitTarget.ScaleHandle -> {
                if (state.aiLocked) return
                val nodeId = target.nodeId
                val node = state.doc.node(nodeId) ?: return
                if (node.tabletopKind != CanvasTabletopKind.MODEL || nodeId in state.modelLoadErrors) return
                val startScale = node.tabletopModelScale
                state.selectNode(nodeId, multi = false)
                state.startModelScaleDrag(nodeId)
                activeDrag = DragSession.ModelScale(nodeId, startScale)
            }
            is TabletopScene.HitTarget.Node -> {
                if (state.aiLocked) return
                val nodeId = target.nodeId
                if (nodeId !in state.selectedNodeIds) {
                    state.selectNode(nodeId, multi = false)
                }
                state.startNodeDrag(nodeId)
                activeDrag = DragSession.NodeMove(nodeId)
            }
            TabletopScene.HitTarget.Deck, null -> {
                activeDrag = DragSession.DeckPan
            }
        }
    }

    private fun handleDrag(value: SpatialDragValue) {
        if (twoHandPreempting) return
        val session = activeDrag ?: return

        when (session) {
            is DragSession.NodeMove -> {
                if (state.aiLocked) {
                    handleDragCancel()
                    return
                }
                session.totalViewPx += value.dragAmount
                val deltaSpatial = pxDeltaToSpatialMeters(session.totalViewPx)
                val worldDelta = spatialDeltaToWorldXZ(deltaSpatial)
                val scale = (TabletopMath.BASE_METERS_PER_UNIT * state.view.zoom).toFloat()
                if (scale > 0f) {
                    state.updateNodeDrag((worldDelta.first / scale).toDouble(), (worldDelta.second / scale).toDouble())
                }
            }
            is DragSession.Elevation -> {
                if (state.aiLocked) {
                    handleDragCancel()
                    return
                }
                val d = pxDeltaToSpatialMeters(value.dragAmount)
                val tiltRad = Math.toRadians(state.tiltDeg.toDouble())
                val deltaElev = d.y * cos(tiltRad).toFloat() + d.z * sin(tiltRad).toFloat()
                session.accumElevation += deltaElev
                state.updateElevationDrag(session.startElevation + session.accumElevation)
            }
            is DragSession.Yaw -> {
                if (state.aiLocked) {
                    handleDragCancel()
                    return
                }
                val pointerWorld = latestActivePointerWorld()
                val startAng = session.startPointerAngleDeg
                if (pointerWorld != null && startAng != null) {
                    val curAng = angleDegAroundCenter(
                        pointerWorld.first - session.centerWorldX,
                        pointerWorld.second - session.centerWorldZ,
                    )
                    if (curAng != null) {
                        val deltaDeg = curAng - startAng
                        state.updateYawDrag(session.startYawDeg + deltaDeg)
                        return
                    }
                }
                // 兜底：若射线无法稳定落在地面，用横向位移驱动旋转
                val dxM = pxToMeters(value.dragAmount.x)
                session.accumFallbackDxM += dxM
                state.updateYawDrag(session.startYawDeg + session.accumFallbackDxM * 260f)
            }
            is DragSession.ModelScale -> {
                if (state.aiLocked) {
                    handleDragCancel()
                    return
                }
                val d = pxDeltaToSpatialMeters(value.dragAmount)
                val tiltRad = Math.toRadians(state.tiltDeg.toDouble())
                val dyTable = d.y * cos(tiltRad).toFloat() + d.z * sin(tiltRad).toFloat()
                val deltaDiag = (d.x + dyTable) * 0.70710677f
                session.accumDiagM += deltaDiag
                val nextScale = session.startScale * exp((session.accumDiagM * 4.5f).toDouble())
                state.updateModelScaleDrag(nextScale)
            }
            DragSession.DeckPan -> {
                val deltaSpatial = pxDeltaToSpatialMeters(value.dragAmount)
                val tiltDelta = spatialDeltaToTiltXZ(deltaSpatial)
                state.panBy(tiltDelta.first, tiltDelta.second)
            }
            is DragSession.GroundStroke -> {
                if (state.aiLocked) {
                    handleDragCancel()
                    return
                }
                session.totalDragPx += value.dragAmount
                val candidatePx = session.startOffsetPx + session.totalDragPx
                val pt = resolveGroundCanvasPoint(candidatePx, value.inputDevicePose) ?: return
                if (session.kind == TabletopStrokeKind.CIRCLE) {
                    val center = session.circleCenter ?: pt.also { session.circleCenter = it }
                    session.circleEdge = pt
                    state.draftStroke = TabletopStroke(
                        id = session.strokeId,
                        kind = session.kind,
                        color = state.strokeColor,
                        width = state.strokeWidth,
                        points = listOf(center, pt),
                    )
                } else {
                    val filter = session.filter ?: return
                    val changed = filter.move(pt, SystemClock.uptimeMillis())
                    if (changed) {
                        state.draftStroke = TabletopStroke(
                            id = session.strokeId,
                            kind = session.kind,
                            color = state.strokeColor,
                            width = state.strokeWidth,
                            points = filter.previewPoints(),
                        )
                    }
                }
            }
            is DragSession.GroundErase -> {
                if (state.aiLocked) {
                    handleDragCancel()
                    return
                }
                session.totalDragPx += value.dragAmount
                val candidatePx = session.startOffsetPx + session.totalDragPx
                val pt = resolveGroundCanvasPoint(candidatePx, value.inputDevicePose) ?: return
                val prev = session.lastCanvasPt
                session.lastCanvasPt = pt
                if (prev != null) {
                    state.eraseAlongSegment(prev.first, prev.second, pt.first, pt.second)
                } else {
                    state.eraseStrokeAt(pt.first, pt.second)
                }
            }
        }
    }

    private fun handleDragEnd() {
        val session = activeDrag
        activeDrag = null
        if (twoHandPreempting || session == null) {
            state.cancelLiveGestures()
            return
        }
        when (session) {
            is DragSession.NodeMove -> state.commitNodeDrag()
            is DragSession.Elevation -> state.commitElevationDrag()
            is DragSession.Yaw -> state.commitYawDrag()
            is DragSession.ModelScale -> state.commitModelScaleDrag()
            DragSession.DeckPan -> Unit
            is DragSession.GroundStroke -> {
                if (session.kind == TabletopStrokeKind.CIRCLE) {
                    val center = session.circleCenter
                    val edge = session.circleEdge
                    val minRadius = StrokeDrawing.minCircleRadiusForZoom(state.view.zoom)
                    if (center != null && edge != null &&
                        hypot(edge.first - center.first, edge.second - center.second) >= minRadius
                    ) {
                        val sanitized = StrokeDrawing.sanitizeStrokePoints(listOf(center, edge))
                        if (sanitized.size == 2) {
                            state.commitStroke(
                                TabletopStroke(
                                    id = session.strokeId,
                                    kind = TabletopStrokeKind.CIRCLE,
                                    color = state.strokeColor,
                                    width = state.strokeWidth,
                                    points = sanitized,
                                ),
                            )
                        } else {
                            state.draftStroke = null
                        }
                    } else {
                        state.draftStroke = null
                    }
                } else {
                    val finalPts = session.filter?.finish().orEmpty()
                    val valid = when (session.kind) {
                        TabletopStrokeKind.FREEHAND -> finalPts.size >= 2
                        TabletopStrokeKind.ARROW -> finalPts.size >= 2 &&
                            TabletopMath.arrowGeometry(finalPts, state.strokeWidth) != null
                        TabletopStrokeKind.CIRCLE -> false
                    }
                    if (valid) {
                        state.commitStroke(
                            TabletopStroke(
                                id = session.strokeId,
                                kind = session.kind,
                                color = state.strokeColor,
                                width = state.strokeWidth,
                                points = finalPts,
                            ),
                        )
                    } else {
                        state.draftStroke = null
                    }
                }
            }
            is DragSession.GroundErase -> Unit
        }
    }

    private fun handleDragCancel() {
        activeDrag = null
        state.cancelLiveGestures()
    }

    // —— 坐标变换与地面 Y = 0 射线求交 ——

    private fun pxToMeters(px: Float): Float =
        with(density) { lengthConverter.dpToLength(px.toDp(), LengthUnit.Meters) }

    private fun pxDeltaToSpatialMeters(deltaPx: Offset3D): Vector3 = Vector3(
        x = pxToMeters(deltaPx.x),
        y = pxToMeters(-deltaPx.y),
        z = pxToMeters(deltaPx.z),
    )

    private fun spatialDeltaToTiltXZ(deltaSpatial: Vector3): Pair<Float, Float> {
        val tilt = state.tiltDeg
        val inTilt = TabletopMath.rotateAroundX(
            TabletopMath.Vec3(deltaSpatial.x, deltaSpatial.y, deltaSpatial.z),
            -tilt,
        )
        // 模拟器 2D 鼠标拖拽在 0° 平放桌面时 dragAmount.z 可能为 0，用 -dy 补足前后滑动
        val dz = if (abs(inTilt.z) < 1e-6f && abs(deltaSpatial.y) > 1e-6f && abs(tilt) < 1f) {
            -deltaSpatial.y
        } else {
            inTilt.z
        }
        return inTilt.x to dz
    }

    private fun spatialDeltaToWorldXZ(deltaSpatial: Vector3): Pair<Float, Float> =
        spatialDeltaToTiltXZ(deltaSpatial)

    private fun pointerPanWorldXZ(change: PointerInputChange): Pair<Float, Float>? {
        val info = activePointerInfos[change.id.value]
        if (info != null) {
            if (info.kind == InteractionKind.DirectPinch || info.kind == InteractionKind.GazePinch) {
                rawPosePositionToWorldXZ(info.inputDevicePose)?.let { return it }
                viewOffsetToWorldXZ(info.position3D)?.let { return it }
            } else {
                intersectInputPoseWithWorldGroundRaw(info.inputDevicePose)?.let { return it }
                viewOffsetToWorldXZ(info.position3D)?.let { return it }
            }
        }
        return viewOffsetToWorldXZ(Offset3D(change.position.x, change.position.y, 0f))
    }

    private fun pointerAnchorWorldXZ(change: PointerInputChange): Pair<Float, Float>? {
        val info = activePointerInfos[change.id.value]
        if (info != null) {
            when (info.kind) {
                InteractionKind.GazePinch -> {
                    viewOffsetToWorldXZ(info.position3D)?.let { return it }
                    rawPosePositionToWorldXZ(info.inputDevicePose)?.let { return it }
                }
                InteractionKind.DirectPinch -> {
                    rawPosePositionToWorldXZ(info.inputDevicePose)?.let { return it }
                    viewOffsetToWorldXZ(info.position3D)?.let { return it }
                }
                else -> {
                    intersectInputPoseWithWorldGroundRaw(info.inputDevicePose)?.let { return it }
                    viewOffsetToWorldXZ(info.position3D)?.let { return it }
                }
            }
        }
        return viewOffsetToWorldXZ(Offset3D(change.position.x, change.position.y, 0f))
    }

    private fun rawPosePositionToWorldXZ(pose: InputDevicePose): Pair<Float, Float>? {
        val content = scene.content ?: return null
        val rawPos = pose.rawPosition
        val hasPos = abs(rawPos.x) > 1e-4f || abs(rawPos.y) > 1e-4f || abs(rawPos.z) > 1e-4f
        if (!hasPos) return null
        val spatial = content.convertPosition(
            Vector3(rawPos.x, rawPos.y, rawPos.z),
            ViewCoordinateSpace.Global,
            content.localSpatialCoordinateSpace,
        )
        val local = scene.worldRoot.convertPositionFrom(spatial, scene.rootEntity)
        return if (local.x.isFinite() && local.z.isFinite()) local.x to local.z else null
    }

    private fun resolveGroundCanvasPoint(
        fallbackViewPx: Offset3D,
        inputDevicePose: InputDevicePose?,
    ): Pair<Double, Double>? {
        val worldPt = resolveGroundWorldPoint(fallbackViewPx, inputDevicePose) ?: return null
        return TabletopMath.worldToCanvas(worldPt.first, worldPt.second, state.view)
    }

    private fun resolveGroundWorldPoint(
        fallbackViewPx: Offset3D,
        inputDevicePose: InputDevicePose?,
    ): Pair<Float, Float>? {
        // 1. 优先使用输入设备三维射线与 worldRoot Y = 0 平面求交（TabletopMath.intersectGroundPlane）
        if (inputDevicePose != null) {
            intersectInputPoseWithWorldGround(inputDevicePose)?.let { return it }
        }
        // 2. 其次使用最新空间指针事件（若正在命中桌面则 position3D 为实时射线交点）
        val latest = activePointerInfos.values.lastOrNull()
        if (latest != null) {
            if (scene.resolveHitTarget(latest.targetedEntity) == TabletopScene.HitTarget.Deck) {
                viewOffsetToWorldGround(latest.position3D)?.let { return it }
            }
            intersectInputPoseWithWorldGround(latest.inputDevicePose)?.let { return it }
        }
        // 3. 兜底将累积视口像素坐标转换到 worldRoot 空间
        return viewOffsetToWorldGround(fallbackViewPx)
    }

    private fun latestActivePointerWorld(): Pair<Float, Float>? {
        val latest = activePointerInfos.values.lastOrNull() ?: return null
        intersectInputPoseWithWorldGround(latest.inputDevicePose)?.let { return it }
        return viewOffsetToWorldGround(latest.position3D)
    }

    private fun intersectInputPoseWithWorldGroundRaw(pose: InputDevicePose): Pair<Float, Float>? {
        val content = scene.content ?: return null
        val rawPos = pose.rawPosition
        val rotQuat = pose.rawRotation.toQuaternion()
        val hasPos = abs(rawPos.x) > 1e-4f || abs(rawPos.y) > 1e-4f || abs(rawPos.z) > 1e-4f
        val hasRot = abs(pose.rawRotation.degree) > 1e-3f
        if (!hasPos && !hasRot) return null

        val originSpatial = content.convertPosition(
            Vector3(rawPos.x, rawPos.y, rawPos.z),
            ViewCoordinateSpace.Global,
            content.localSpatialCoordinateSpace,
        )
        val dirSpatial = content.convertRotation(
            rotQuat,
            ViewCoordinateSpace.Global,
            content.localSpatialCoordinateSpace,
        ).rotateVector(Vector3(0f, 0f, -1f))

        val originW = scene.worldRoot.convertPositionFrom(originSpatial, scene.rootEntity)
        val tipW = scene.worldRoot.convertPositionFrom(originSpatial + dirSpatial, scene.rootEntity)
        val dirW = tipW - originW

        return TabletopMath.intersectGroundPlane(
            origin = TabletopMath.Vec3(originW.x, originW.y, originW.z),
            dir = TabletopMath.Vec3(dirW.x, dirW.y, dirW.z),
            halfDeckX = state.volumeBounds.halfDeckX * 2f,
            halfDeckZ = state.volumeBounds.halfDeckZ * 2f,
        )
    }

    private fun intersectInputPoseWithWorldGround(pose: InputDevicePose): Pair<Float, Float>? {
        val rawHit = intersectInputPoseWithWorldGroundRaw(pose) ?: return null
        return clampWorldToDeck(rawHit.first, rawHit.second)
    }

    private fun viewOffsetToWorldXZ(viewPx: Offset3D): Pair<Float, Float>? {
        val content = scene.content ?: return null
        val spatial = content.convertPosition(
            Vector3(viewPx.x, viewPx.y, viewPx.z),
            ViewCoordinateSpace.Local,
            content.localSpatialCoordinateSpace,
        )
        val local = scene.worldRoot.convertPositionFrom(spatial, scene.rootEntity)
        return if (local.x.isFinite() && local.z.isFinite()) local.x to local.z else null
    }

    private fun viewOffsetToWorldGround(viewPx: Offset3D): Pair<Float, Float>? {
        val local = viewOffsetToWorldXZ(viewPx) ?: return null
        return clampWorldToDeck(local.first, local.second)
    }

    private fun viewOffsetToGroundCanvas(
        viewPx: Offset3D,
        inputDevicePose: InputDevicePose?,
    ): Pair<Double, Double>? = resolveGroundCanvasPoint(viewPx, inputDevicePose)

    private fun clampWorldToDeck(wx: Float, wz: Float): Pair<Float, Float>? {
        if (!wx.isFinite() || !wz.isFinite()) return null
        return wx.coerceIn(-state.volumeBounds.halfDeckX, state.volumeBounds.halfDeckX) to
            wz.coerceIn(-state.volumeBounds.halfDeckZ, state.volumeBounds.halfDeckZ)
    }

    private fun angleDegAroundCenter(dx: Float, dz: Float): Float? {
        if (!dx.isFinite() || !dz.isFinite()) return null
        if (dx * dx + dz * dz < 1e-6f) return null
        return Math.toDegrees(atan2(dx.toDouble(), dz.toDouble())).toFloat()
    }

    private fun strokeId(): String = TabletopEdits.newStrokeId(state.doc)

    companion object {
        private const val TAG = "TabletopGestureHandler"
        private const val DOUBLE_TAP_WINDOW_MS = 380L
        private const val MIN_TWO_HAND_ZOOM_STEP = 0.75f
        private const val MAX_TWO_HAND_ZOOM_STEP = 1.35f
        private const val MAX_TWO_HAND_PAN_M = 0.15f
    }
}

/** 将 SDK 空间缩放/旋转的默认 Main 读取阶段提前到 Initial 阶段，先于单手交互截获双指事件。 */
@Suppress("ILLEGAL_RESTRICTED_SUSPENDING_FUNCTION_CALL")
private class InitialPassPointerInput(private val scope: PointerInputScope) : PointerInputScope by scope {
    override suspend fun <R> awaitPointerEventScope(block: suspend AwaitPointerEventScope.() -> R): R =
        scope.awaitPointerEventScope {
            val original = this
            val early = object : AwaitPointerEventScope by original {
                override suspend fun awaitPointerEvent(pass: PointerEventPass) =
                    original.awaitPointerEvent(if (pass == PointerEventPass.Main) PointerEventPass.Initial else pass)
            }
            early.block()
        }
}
