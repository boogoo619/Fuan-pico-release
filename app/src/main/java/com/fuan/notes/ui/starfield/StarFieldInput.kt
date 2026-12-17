package com.fuan.notes.ui.starfield

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fuan.notes.core.starfield.DEG
import com.fuan.notes.core.starfield.OneEuroFilter3
import com.fuan.notes.core.starfield.StarAngularInertia
import com.fuan.notes.core.starfield.StarFieldPalm
import com.fuan.notes.core.starfield.StarFieldPalmGate
import com.fuan.notes.core.starfield.StarFieldPalmPose
import com.fuan.notes.core.starfield.StarFieldPoseMath
import com.fuan.notes.core.starfield.StarFrontDrag
import com.fuan.notes.core.starfield.StarGazeForce
import com.fuan.notes.core.starfield.StarGazeRoute
import com.fuan.notes.core.starfield.StarGazeRouting
import com.fuan.notes.core.starfield.StarGestureSession
import com.fuan.notes.core.starfield.StarHandSide
import com.fuan.notes.core.starfield.StarPinchArbiter
import com.fuan.notes.core.starfield.StarPinchDetector
import com.fuan.notes.core.starfield.StarPinchHit
import com.fuan.notes.core.starfield.StarPinchRelease
import com.fuan.notes.core.starfield.StarPinchRules
import com.fuan.notes.core.starfield.StarPinchTarget
import com.fuan.notes.core.starfield.StarSingleHandOrbit
import com.fuan.notes.core.starfield.V3
import com.fuan.notes.core.starfield.angleBetween
import com.pico.spatial.core.ecs.Entity

/** 一只手这一帧的读数（Stage 坐标，米）。 */
data class StarHandFrame(val pinch: Float?, val pinchPoint: V3?, val palm: StarFieldPalmPose?)

/** 注视射线（Stage 坐标）。 */
data class StarGazeRay(val origin: V3, val direction: V3)

/**
 * 星图的输入控制：
 * - 单手 / 单射线点按星：流星唤落至面前并伴随名片（已唤落则选中切换）；
 * - 单手 / 单射线拖空白：纯水平拨转环绕记忆星域（零俯仰）+ 松手水平角动量惯性滑行；
 * - 双手操作星空：缩放（夹在 scaleRange）、平移、绕竖直轴水平旋转；
 * - 路一实时指针悬停：精确同步星体微光环、标题与晶体微音效。
 */
class StarFieldInput(private val controller: StarFieldController, private val scene: StarFieldScene) {
    var force = StarGazeForce.AUTO
    var eyePermitted = false
    var route by mutableStateOf(StarGazeRoute.HOVER)
        private set
    var palmShown by mutableStateOf(false)
        private set
    var palmPlacement: StarFieldPalm.Placement? = null
        private set
    var pinPalm = false

    private var lastEyeAt: Double? = null
    private val detectors = mapOf(StarHandSide.LEFT to StarPinchDetector(), StarHandSide.RIGHT to StarPinchDetector())
    private val pressedAt = HashMap<StarHandSide, Double>()
    private val handPos = HashMap<StarHandSide, V3>()
    private val seaFilters = mapOf(StarHandSide.LEFT to OneEuroFilter3(0.7f), StarHandSide.RIGHT to OneEuroFilter3(0.7f))
    private val dragFilter = OneEuroFilter3(StarFrontDrag.FILTER_MIN_CUTOFF, StarFrontDrag.FILTER_BETA)
    private val orbitFilter = OneEuroFilter3(2.2f, 8f)
    private val session = StarGestureSession(0.95f) { controller.reduceMotion }
    private val controllerSession = StarGestureSession(0.95f) { controller.reduceMotion }
    private val controllerSeaFilters = mapOf(StarHandSide.LEFT to OneEuroFilter3(0.7f), StarHandSide.RIGHT to OneEuroFilter3(0.7f))
    private var controllerGripActive = false
    private val inertia = StarAngularInertia()
    private val arbiter = StarPinchArbiter()
    private val down = HashMap<StarHandSide, StarPinchTarget>()
    private var first: StarHandSide? = null
    private var twoHands = false
    private val palmGate = StarFieldPalmGate()
    private var leftPinchForPanel = false
    private val systemDownAt = HashMap<Long, Double>()
    private var lastFrameNow: Double? = null

    val isDraggingFront: Boolean get() = drag != null

    fun stopInertia() { inertia.stop() }

    private class Drag(
        var side: StarHandSide,
        val pointerId: Long?,
        val target: StarPinchTarget,
        val drag: StarFrontDrag,
        val useHandTracking: Boolean,
        val fromWall: Boolean = false,
    ) {
        var moved = false
        var depthOffset = 0f
    }
    private var drag: Drag? = null

    private class Orbit(var side: StarHandSide, val pointerId: Long?, val orbit: StarSingleHandOrbit)
    private var singleOrbit: Orbit? = null

    /** 系统指针（路一）：pointerId → 这次捏的那只手。 */
    private val systemSides = HashMap<Long, StarHandSide>()
    private var lastHoveredIndex: Int? = null
    private var lastHoverStar: Int? = null
    private var lastHoverAt: Double = -1.0
    private var lastPointerActivityAt: Double = -10.0
    private var lastEyeStar: Int? = null
    private var lastEyeStarAt: Double = -1.0

    var gaze: StarGazeRay? = null
        private set

    /** 路一实时悬停检测（手柄射线 / 眼手指针 / 鼠标）。 */
    fun pointerHover(entity: Entity?, now: Double, isRayOrPointer: Boolean = false) {
        if (isRayOrPointer && entity != null) {
            lastPointerActivityAt = now
        }
        val allowRayHoverInEye = isRayOrPointer && (now - lastPointerActivityAt <= POINTER_RAY_GRACE_SEC)
        if (route == StarGazeRoute.EYE && !allowRayHoverInEye) return
        val hit = entity?.let { scene.targetKind(it, controller::cardHandleOf) }
        val next = (hit as? StarPinchHit.Star)?.index
        if (next != null) {
            lastHoverStar = next
            lastHoverAt = now
        }
        if (next != lastHoveredIndex) {
            lastHoveredIndex = next
            scene.hoveredStar = next
        }
    }

    /** 路一 / 统一指针按下期间移动（优先驱动面前星/团/卡片横条拖动，其次驱动单手拨转星系）。 */
    fun pointerMove(pointerId: Long, hitPoint3D: V3, now: Double, isRayOrPointer: Boolean = false) {
        if (isRayOrPointer) lastPointerActivityAt = now
        drag?.let { d ->
            if (!d.useHandTracking && d.pointerId == pointerId) {
                val p = if (d.fromWall) {
                    val dist = (d.drag.objectStart.distance(scene.head) + d.depthOffset)
                        .coerceIn(StarFrontDrag.DISTANCE_MIN, StarFrontDrag.DISTANCE_MAX)
                    val dir = (hitPoint3D - scene.head).let {
                        if (it.lengthSquared() > 1e-6f) it.normalized() else scene.headForward
                    }
                    scene.head + dir * dist
                } else {
                    hitPoint3D
                }
                val nextPos = d.drag.update(dragFilter.filter(p, now), scene.head) ?: return
                val adjusted = if (d.fromWall || d.depthOffset == 0f) {
                    nextPos
                } else {
                    val v = nextPos - scene.head
                    val dir = if (v.lengthSquared() > 1e-6f) v.normalized() else scene.headForward
                    StarFrontDrag.clamp(nextPos + dir * d.depthOffset, scene.head)
                }
                if (!d.moved) {
                    d.moved = true
                    Log.i(TAG, "星图开始拖动: target=${d.target} pointerId=$pointerId")
                }
                applyDrag(d.target, adjusted, now)
                scene.isUserInteracting = true
                return
            }
        }
        val o = singleOrbit ?: return
        if (o.pointerId != pointerId || twoHands) return
        // 手部追踪已在 frame() 中用真实三维手点按下驱动时，不重复覆盖；手松开或切到手柄/鼠标时立即放行
        if (detectors.getValue(o.side).pressed && handPos[o.side] != null) return
        val dir = (hitPoint3D - scene.head).let { if (it.lengthSquared() > 1e-6f) it.normalized() else scene.headForward }
        val virtualPoint = scene.head + dir * 0.45f
        val nextPose = o.orbit.update(orbitFilter.filter(virtualPoint, now), now) ?: return
        scene.seaPose = nextPose
        scene.isUserInteracting = true
    }

    fun frame(now: Double, head: V3, forward: V3, left: StarHandFrame?, right: StarHandFrame?, eye: StarGazeRay?) {
        val dt = (lastFrameNow?.let { (now - it).coerceIn(0.0, 0.1) } ?: 0.0).toFloat()
        lastFrameNow = now

        if (eye != null) { lastEyeAt = now; gaze = eye }
        val next = StarGazeRouting.resolve(force, eyePermitted, lastEyeAt?.let { now - it })
        if (next != route) { route = next; Log.i(TAG, "注视路线：${if (next == StarGazeRoute.EYE) "路二（眼动）" else "路一（系统悬停）"}") }
        scene.drawGazeGlow = route == StarGazeRoute.EYE
        if (route != StarGazeRoute.EYE) {
            gaze = null
            lastEyeStar = null
        } else {
            val rayActive = now - lastPointerActivityAt <= POINTER_RAY_GRACE_SEC
            if (!rayActive && (lastHoveredIndex != null || scene.hoveredStar != null)) {
                lastHoveredIndex = null
                scene.hoveredStar = null
            }
            val eyePick = gaze?.let { scene.pick(it.origin, it.direction, StarFieldScene.GAZE_PICK_LIMIT) }
            if (eyePick != null) {
                lastEyeStar = eyePick
                lastEyeStarAt = now
            }
        }
        if ((left?.pinch != null || right?.pinch != null) && !controller.handTrackingSeen) {
            controller.handTrackingSeen = true
            Log.i(TAG, "已收到手部追踪捏合数据")
        }

        // 左手面板
        val palm = left?.palm
        val qualifies = palm != null && StarFieldPalm.qualifies(palm, head, forward)
        val shown = palmGate.update(qualifies, blocked = twoHands, now = now)
        palmPlacement = when {
            shown && palm != null -> StarFieldPalm.placement(palm, head)
            pinPalm -> StarFieldPalm.placement(head + V3(forward.x, 0f, forward.z).normalized() * 0.42f + V3(-0.18f, -0.28f, 0f), V3.UP, head)
            else -> null
        }
        if (palmShown != (palmPlacement != null)) palmShown = palmPlacement != null

        // 捏合边沿（丢手时清理 handPos，避免切回手柄/鼠标后陈旧手坐标阻断旋转）
        for ((side, frame) in listOf(StarHandSide.LEFT to left, StarHandSide.RIGHT to right)) {
            val pt = frame?.pinchPoint
            if (pt != null) handPos[side] = pt else handPos.remove(side)
            when (detectors.getValue(side).feed(frame?.pinch)) {
                1 -> handDown(side, now, head)
                -1 -> handUp(side, now)
            }
        }

        // 双手操作整个星系
        val feeding = HashMap<StarHandSide, V3>()
        for (side in StarHandSide.entries) {
            val active = detectors.getValue(side).pressed || systemSides.containsValue(side)
            if (!active || side !in down) continue
            if (!arbiter.feedsSea()) continue
            val p = handPos[side] ?: continue
            feeding[side] = seaFilters.getValue(side).filter(p, now)
        }
        if (feeding.isNotEmpty()) {
            session.shellRadius = scene.shellRadius
            session.math.scaleRange = scene.scaleRange()
            session.update(now, head, feeding, scene.seaPose)?.let { pose ->
                inertia.stop()
                singleOrbit = null
                scene.seaPose = pose.copy(pitch = 0f)
            }
            if (session.mode == StarGestureSession.Mode.TWO_HANDS && !twoHands) {
                twoHands = true
                singleOrbit = null
                inertia.stop()
            }
        }

        // 单手（手部追踪）拨转星系
        singleOrbit?.let { o ->
            if (!twoHands) {
                val p = handPos[o.side]
                if (p != null) {
                    o.orbit.update(orbitFilter.filter(p, now), now)?.let { nextPose ->
                        inertia.stop()
                        scene.seaPose = nextPose
                    }
                }
            }
        }

        // 拖动面前的东西（仅手部追踪直驱模式；指针拖动在 pointerMove 中逐帧更新）
        drag?.let { d ->
            if (!d.useHandTracking) return@let
            val p = handPos[d.side] ?: return@let
            val target = d.drag.update(dragFilter.filter(p, now), head) ?: return@let
            if (!d.moved) d.moved = true
            applyDrag(d.target, target, now)
        }

        // 松手后角动量惯性滑行
        if (down.isEmpty() && !controller.isAnimatingPose) {
            inertia.step(scene.seaPose, dt, controller.reduceMotion)?.let {
                scene.seaPose = it
            }
        }

        scene.isUserInteracting = down.isNotEmpty() || drag != null || singleOrbit?.orbit?.active == true || inertia.isMoving || controllerGripActive
    }

    /** 拖动面前物体（星体/聚拢群组/卡片）时，用左摇杆前后推拉径向距离（0.5-2.0 m）。 */
    fun adjustFrontDragDepth(deltaMeters: Float, now: Double): Boolean {
        val d = drag ?: return false
        if (!deltaMeters.isFinite() || deltaMeters == 0f) return false
        val cur = objectPosition(d.target) ?: return false
        val radial = cur - scene.head
        val curDist = radial.length()
        val dir = if (curDist > 1e-4f) radial / curDist else scene.headForward
        val clamped = StarFrontDrag.clamp(cur + dir * deltaMeters, scene.head)
        val actualDelta = clamped.distance(scene.head) - curDist
        d.depthOffset += actualDelta
        d.moved = true
        applyDrag(d.target, clamped, now)
        scene.isUserInteracting = true
        return true
    }

    /** 双手手柄同时按住 Grip（非 Trigger）时的双手星系缩放/平移/旋转驱动。 */
    fun controllerTwoHandGrip(now: Double, head: V3, leftPos: V3?, rightPos: V3?) {
        if (leftPos != null && rightPos != null) {
            controllerGripActive = true
            val feeding = mapOf(
                StarHandSide.LEFT to controllerSeaFilters.getValue(StarHandSide.LEFT).filter(leftPos, now),
                StarHandSide.RIGHT to controllerSeaFilters.getValue(StarHandSide.RIGHT).filter(rightPos, now),
            )
            controllerSession.shellRadius = scene.shellRadius
            controllerSession.math.scaleRange = scene.scaleRange()
            controllerSession.update(now, head, feeding, scene.seaPose)?.let { pose ->
                inertia.stop()
                singleOrbit = null
                controller.cancelPoseAnim()
                scene.seaPose = pose.copy(pitch = 0f)
            }
            scene.isUserInteracting = true
        } else if (controllerGripActive) {
            controllerGripActive = false
            controllerSession.end()
            controllerSeaFilters.values.forEach { it.reset() }
            scene.resizeHits()
        }
    }

    private fun pickEyeStar(g: StarGazeRay, now: Double): Int? {
        var picked = scene.pick(g.origin, g.direction, StarFieldScene.GAZE_PICK_LIMIT)
        if (picked == null && lastEyeStar != null && now - lastEyeStarAt <= PINCH_GRACE_SEC) {
            val cand = lastEyeStar!!
            val pos = scene.positions.getOrNull(cand)?.let { scene.rootPoint(it) }
            if (pos != null && !scene.shield.covers(pos)) {
                val v = pos - g.origin
                if (v.lengthSquared() > 1e-4f && angleBetween(v, g.direction) <= EYE_GRACE_ANGLE) {
                    picked = cand
                }
            }
        }
        return picked
    }

    private fun handDown(side: StarHandSide, now: Double, head: V3) {
        pressedAt[side] = now
        inertia.stop()
        if (side == StarHandSide.LEFT && palmShown) { leftPinchForPanel = true; return }
        if (side !in down) {
            val wrong = systemSides.entries.firstOrNull { (_, s) -> s != side && !detectors.getValue(s).pressed && s in down }
            if (wrong != null) {
                val oldSide = wrong.value
                val t = down.remove(oldSide)!!
                if (first == oldSide) first = side
                down[side] = t
                systemSides[wrong.key] = side
                drag?.let { if (it.side == oldSide) it.side = side }
                singleOrbit?.let { if (it.side == oldSide) it.side = side }
                arbiter.allUp(); arbiter.down(side, t)
            }
        }
        down[side]?.let {
            maybeStartDrag(side, null, it, head, handPos[side], fromWall = false)
            maybeStartOrbit(side, null, it, handPos[side])
            return
        }
        if (down.isNotEmpty() && arbiter.feedsSea()) {
            begin(side, StarPinchTarget.Empty, head, pointerId = null, startPos = handPos[side])
        }
    }

    private fun handUp(side: StarHandSide, now: Double) {
        pressedAt.remove(side)
        if (side == StarHandSide.LEFT && leftPinchForPanel) { leftPinchForPanel = false; return }
        if (systemSides.containsValue(side)) return
        end(side)
    }

    /** 路一 / 统一空间指针按下（看 + 捏 / 射线 / 鼠标；路二下仅非射线指针才由眼动射线兜底选星）。 */
    fun systemDown(pointerId: Long, entity: Entity?, hitPoint3D: V3, now: Double, isRayOrPointer: Boolean = false) {
        var hit = scene.targetKind(entity, controller::cardHandleOf) ?: return
        inertia.stop()
        if (isRayOrPointer) lastPointerActivityAt = now
        if (pointerId !in systemSides && systemSides.isNotEmpty()) {
            val stale = systemSides.entries.filter { (oldPid, oldSide) ->
                !detectors.getValue(oldSide).pressed && oldSide !in pressedAt && now - (systemDownAt[oldPid] ?: now) > 0.25
            }
            if (stale.isNotEmpty()) {
                for ((oldPid, oldSide) in stale) {
                    systemSides.remove(oldPid)
                    systemDownAt.remove(oldPid)
                    down.remove(oldSide)
                    if (drag?.side == oldSide) {
                        drag = null
                        scene.dragging = emptySet()
                        controller.draggingCardPath = null
                    }
                    if (singleOrbit?.side == oldSide) singleOrbit = null
                }
                if (systemSides.isEmpty() && down.isEmpty()) resetAll()
            }
        }
        val rayActive = isRayOrPointer || (now - lastPointerActivityAt <= POINTER_RAY_GRACE_SEC)
        val target = if (route == StarGazeRoute.EYE && gaze != null && !rayActive) {
            val g = gaze!!
            val eyePick = pickEyeStar(g, now)
            when (hit) {
                is StarPinchHit.CardHandle -> StarPinchTarget.CardHandle(hit.path)
                is StarPinchHit.Group -> StarPinchTarget.FrontGroup(hit.id)
                is StarPinchHit.Star -> {
                    val chosen = eyePick ?: hit.index
                    scene.frontPath(chosen)?.let { StarPinchTarget.FrontStar(chosen, it) } ?: StarPinchTarget.SeaStar(chosen)
                }
                StarPinchHit.Wall -> {
                    controller.hitCardHandle(g.origin, g.direction)?.let { StarPinchTarget.CardHandle(it) }
                        ?: StarPinchRules.classify(StarPinchHit.Wall, eyePick, scene::frontPath, g.direction, scene.shield, scene.frontThings())
                }
            }
        } else {
            if (hit == StarPinchHit.Wall) {
                val cand = scene.hoveredStar ?: lastHoverStar?.takeIf { now - lastHoverAt <= PINCH_GRACE_SEC }
                if (cand != null) {
                    val pos = scene.positions.getOrNull(cand)?.let { scene.rootPoint(it) }
                    if (pos != null && !scene.shield.covers(pos)) {
                        val rayDir = hitPoint3D - scene.head
                        val starDir = pos - scene.head
                        val nearHit = rayDir.lengthSquared() <= 1e-6f || starDir.lengthSquared() <= 1e-6f ||
                            angleBetween(rayDir, starDir) <= HOVER_GRACE_ANGLE
                        if (nearHit) hit = StarPinchHit.Star(cand)
                    }
                }
            }
            StarPinchRules.classify(hit, null, scene::frontPath)
        }
        val taken = systemSides.values.toSet() + down.keys
        val side = StarHandSide.entries.filter { it !in taken && (pressedAt[it]?.let { t -> now - t < 0.3 } ?: false) }.minByOrNull { now - (pressedAt[it] ?: 0.0) }
            ?: StarHandSide.entries.firstOrNull { it !in taken && detectors.getValue(it).pressed }
            ?: StarHandSide.entries.firstOrNull { it !in taken } ?: return
        if (side == StarHandSide.LEFT && leftPinchForPanel) return
        systemSides[pointerId] = side
        systemDownAt[pointerId] = now
        Log.i(TAG, "星图点击按下: route=$route hit=$hit target=$target side=$side handSeen=${controller.handTrackingSeen}")
        val dir = (hitPoint3D - scene.head).let { if (it.lengthSquared() > 1e-6f) it.normalized() else scene.headForward }
        val orbitStartPos = handPos[side] ?: (scene.head + dir * 0.45f)
        val fromWall = hit == StarPinchHit.Wall
        val dragStartPos = if (fromWall) {
            val dist = objectPosition(target)?.distance(scene.head)?.coerceAtLeast(0.5f) ?: 1.15f
            scene.head + dir * dist
        } else {
            hitPoint3D
        }
        begin(side, target, scene.head, pointerId, if (target.isFrontThing) dragStartPos else orbitStartPos, fromWall = fromWall)
    }

    fun systemUp(pointerId: Long) {
        systemDownAt.remove(pointerId)
        val side = systemSides.remove(pointerId) ?: return
        end(side)
    }

    private fun begin(
        side: StarHandSide,
        target: StarPinchTarget,
        head: V3,
        pointerId: Long?,
        startPos: V3?,
        fromWall: Boolean = false,
    ) {
        if (side in down) return
        down[side] = target
        if (first == null) first = side
        val feeds = arbiter.down(side, target)
        if (target.isFrontThing && arbiter.frontHand?.side == side) {
            maybeStartDrag(side, pointerId, target, head, startPos, fromWall)
        } else if (feeds && down.size == 1 && (target is StarPinchTarget.Empty || target is StarPinchTarget.SeaStar)) {
            maybeStartOrbit(side, pointerId, target, startPos)
        }
    }

    private fun maybeStartOrbit(side: StarHandSide, pointerId: Long?, target: StarPinchTarget, startPos: V3?) {
        if (singleOrbit != null || twoHands) return
        // 点击星本身仅作为选中，点击/拖拽空白处驱动单手旋转立体星系
        if (target !is StarPinchTarget.Empty) return
        val p = startPos ?: return
        orbitFilter.reset()
        singleOrbit = Orbit(side, pointerId, StarSingleHandOrbit(p, scene.seaPose, scene.headForward))
    }

    private fun maybeStartDrag(
        side: StarHandSide,
        pointerId: Long?,
        target: StarPinchTarget,
        head: V3,
        startPos: V3?,
        fromWall: Boolean,
    ) {
        if (drag != null || !target.isFrontThing) return
        val useHand = pointerId == null
        val dragStart = if (useHand) handPos[side] else startPos
        val obj = objectPosition(target) ?: return
        if (dragStart == null) return
        dragFilter.reset()
        drag = Drag(side, pointerId, target, StarFrontDrag(dragStart, obj, head), useHand, fromWall)
        if (target is StarPinchTarget.CardHandle) {
            controller.draggingCardPath = target.path
        }
        Log.i(TAG, "星图拖动准备: target=$target pointerId=$pointerId useHand=$useHand")
    }

    private fun objectPosition(t: StarPinchTarget): V3? = when (t) {
        is StarPinchTarget.FrontStar -> scene.frontTarget(t.path)
        is StarPinchTarget.FrontGroup -> scene.frontGroups.group(t.id)?.center
        is StarPinchTarget.CardHandle -> controller.deck.card(t.path)?.frame?.center
        else -> null
    }

    private fun applyDrag(t: StarPinchTarget, p: V3, now: Double) {
        when (t) {
            is StarPinchTarget.FrontStar -> { scene.dragging = setOf(t.path); scene.setTarget(t.path, p, now, resizeHits = false) }
            is StarPinchTarget.FrontGroup -> scene.moveGroup(t.id, p, now, resizeHits = false)
            is StarPinchTarget.CardHandle -> controller.moveCard(t.path, p)
            else -> Unit
        }
    }

    private fun end(side: StarHandSide) {
        val target = down.remove(side) ?: return
        val d = drag
        val o = singleOrbit
        var orbited = false
        if (o != null && o.side == side) {
            singleOrbit = null
            if (o.orbit.active) {
                orbited = true
                inertia.launch(o.orbit.yawVelocity)
                scene.resizeHits()
            }
        }
        if (d != null && d.side == side) {
            drag = null
            scene.dragging = emptySet()
            controller.draggingCardPath = null
            if (d.moved) {
                scene.resizeHits()
                scene.updateShield(lastFrameNow ?: 0.0, force = true)
                Log.i(TAG, "星图结束拖动: target=${d.target}")
            } else if (!orbited) {
                applyRelease(StarPinchRules.release(target))
            }
        } else if (!orbited && (side == first && !twoHands && (arbiter.frontHand == null || arbiter.frontHand?.side == side))) {
            applyRelease(StarPinchRules.release(target))
        }
        if (down.isEmpty()) {
            if (twoHands) scene.resizeHits()
            drag = null
            scene.dragging = emptySet()
            controller.draggingCardPath = null
            session.end()
            arbiter.allUp()
            first = null
            twoHands = false
            singleOrbit = null
            seaFilters.values.forEach { it.reset() }
        }
    }

    private fun resetAll() {
        drag = null
        singleOrbit = null
        inertia.stop()
        scene.dragging = emptySet()
        controller.draggingCardPath = null
        down.clear()
        systemSides.clear()
        session.end()
        arbiter.allUp()
        first = null
        twoHands = false
        systemDownAt.clear()
        leftPinchForPanel = false
    }

    private fun applyRelease(r: StarPinchRelease) {
        if (r != StarPinchRelease.None) Log.i(TAG, "星图点击释放: $r")
        when (r) {
            is StarPinchRelease.Select -> controller.summonAndSelect(r.index)
            StarPinchRelease.Deselect -> controller.select(null)
            StarPinchRelease.None -> Unit
        }
    }

    fun automationDrag(target: StarPinchTarget, offset: V3, now: Double) {
        val obj = objectPosition(target) ?: return
        val hand = scene.head + (obj - scene.head).normalized() * 0.45f
        val d = StarFrontDrag(hand, obj, scene.head)
        d.update(hand + offset * 0.5f, scene.head)
        d.update(hand + offset, scene.head)?.let { applyDrag(target, it, now) }
        scene.dragging = emptySet()
        scene.resizeHits()
    }

    companion object {
        const val TAG = "FuanStar"
        private const val PINCH_GRACE_SEC = 0.14
        private const val POINTER_RAY_GRACE_SEC = 1.5
        private val EYE_GRACE_ANGLE = 3.8f * DEG
        private val HOVER_GRACE_ANGLE = 4.5f * DEG
    }
}
