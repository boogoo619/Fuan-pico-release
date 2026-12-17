package com.fuan.notes.ui.matrix

import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hand.HandJoint
import com.pico.spatial.tracking.hand.HandPinch
import com.pico.spatial.tracking.hand.HandPose
import com.pico.spatial.tracking.hand.HandTrackingData
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min

/**
 * 手部追踪采集、One-Euro 抖动滤波与 52 关节「代码之手」快照提取：
 * 1. 每帧通过 [MatrixScene.worldToStage] 批量零 JNI 转换双手 26×2 关节；
 * 2. 读取硬件捏合度 [HandPinch.pinchValue]（或拇指-食指尖距回退），供手势引擎实现「捏合翻动期间彻底屏蔽手掌手势」；
 * 3. 对掌心与指尖施加轻量 One-Euro 低通滤波，消除光学追踪帧间噪点引起的虚假速度峰值。
 */
internal data class MatrixHandSample(
    val isRight: Boolean,
    val palmCenter: P3,
    val palmNormal: P3,
    val fingersUp: Float,
    /** 四根手指弯曲度的最小值（伸直通常 > 1.50，自然放松 ~ 1.30，握拳 < 1.15）。 */
    val minCurl: Float,
    /** 捏合强度 0…1（> 0.45 视为正在捏合，仅锁定该手自身）。 */
    val pinch: Float,
    val indexTip: P3,
    val joints: Array<P3>? = null,
    /** 食/中/无名三主指弯曲度最小值；缺省时回退到 [minCurl] 以兼容测试构造。 */
    val coreMinCurl: Float? = null,
) {
    val effectiveCoreCurl: Float get() = coreMinCurl ?: minCurl
}

/** 轻量三维 One-Euro 滤波器（纯逻辑，零 SDK 依赖）。 */
internal class MatrixEuroFilter3(
    private val minCutoff: Float = 1.5f,
    private val beta: Float = 0.045f,
    private val dCutoff: Float = 1.0f,
) {
    private var initialized = false
    private var lastTime = 0f
    private var xHat = P3.ZERO
    private var dxHat = P3.ZERO

    fun reset() { initialized = false }

    fun filter(value: P3, t: Float): P3 {
        if (!initialized) {
            initialized = true
            lastTime = t
            xHat = value
            dxHat = P3.ZERO
            return value
        }
        val dt = (t - lastTime).coerceIn(1e-4f, 0.25f)
        lastTime = t
        val dx = (value - xHat) * (1f / dt)
        val aD = alpha(dt, dCutoff)
        dxHat = dxHat + (dx - dxHat) * aD
        val cutoff = minCutoff + beta * dxHat.length()
        val aX = alpha(dt, cutoff)
        xHat = xHat + (value - xHat) * aX
        return xHat
    }

    private fun alpha(dt: Float, cutoff: Float): Float {
        val tau = 1f / (2f * PI.toFloat() * cutoff)
        return 1f / (1f + tau / dt)
    }
}

internal class MatrixHandTracker {
    private val palmFilters = arrayOf(MatrixEuroFilter3(), MatrixEuroFilter3())
    private val tipFilters = arrayOf(MatrixEuroFilter3(2.0f, 0.06f), MatrixEuroFilter3(2.0f, 0.06f))
    private val lastSeen = floatArrayOf(-10f, -10f)
    private val lastJoints = arrayOfNulls<Array<P3>>(2)
    private val lastWrist = arrayOfNulls<P3>(2)
    private val smoothNormals = arrayOfNulls<P3>(2)
    private val normalLastTime = floatArrayOf(-10f, -10f)
    var sawAnyHand = false
        private set

    fun extract(data: HandTrackingData?, now: Float, scene: MatrixScene): Pair<MatrixHandSample?, MatrixHandSample?> {
        if (data == null) return null to null
        val left = parseHand(data.left, data.leftPinch, isRight = false, slot = 0, now = now, scene = scene)
        val right = parseHand(data.right, data.rightPinch, isRight = true, slot = 1, now = now, scene = scene)
        if (left != null || right != null) sawAnyHand = true
        return left to right
    }

    private fun parseHand(
        pose: HandPose?,
        pinchData: HandPinch?,
        isRight: Boolean,
        slot: Int,
        now: Float,
        scene: MatrixScene,
    ): MatrixHandSample? {
        if (pose == null) {
            if (now - lastSeen[slot] > 0.25f) {
                palmFilters[slot].reset()
                tipFilters[slot].reset()
                lastJoints[slot] = null
                lastWrist[slot] = null
                smoothNormals[slot] = null
                normalLastTime[slot] = -10f
            }
            return null
        }
        val rawWrist = runCatching { pose[HandJoint.Index.WRIST].position }.getOrNull()?.takeIf { it.valid() } ?: return null
        val wrist = scene.worldToStage(rawWrist)
        val prevJoints = lastJoints[slot]
        val wristDelta = lastWrist[slot]?.let { wrist - it } ?: P3.ZERO

        val allIndices = HandJoint.Index.entries
        val joints = Array(allIndices.size) { P3.ZERO }
        var thumbTipValid = false
        var palmValid = false
        for (idx in allIndices) {
            if (idx == HandJoint.Index.WRIST) {
                joints[idx.ordinal] = wrist
                continue
            }
            val raw = runCatching { pose[idx].position }.getOrNull()
            if (raw != null && raw.valid()) {
                joints[idx.ordinal] = scene.worldToStage(raw)
                if (idx == HandJoint.Index.THUMB_TIP) thumbTipValid = true
                if (idx == HandJoint.Index.PALM) palmValid = true
            } else if (idx in CORE_HAND_JOINTS) {
                return null
            } else {
                joints[idx.ordinal] = prevJoints?.get(idx.ordinal)?.plus(wristDelta) ?: wrist
            }
        }
        lastSeen[slot] = now

        val indexBase = joints[HandJoint.Index.INDEX_PROXIMAL.ordinal]
        val middleBase = joints[HandJoint.Index.MIDDLE_PROXIMAL.ordinal]
        val ringBase = joints[HandJoint.Index.RING_PROXIMAL.ordinal]
        val littleBase = joints[HandJoint.Index.LITTLE_PROXIMAL.ordinal]
        if (!palmValid && prevJoints == null) {
            joints[HandJoint.Index.PALM.ordinal] = (wrist + middleBase) * 0.5f
        }

        val thumbTip = joints[HandJoint.Index.THUMB_TIP.ordinal]
        val indexTipRaw = joints[HandJoint.Index.INDEX_TIP.ordinal]
        val middleTip = joints[HandJoint.Index.MIDDLE_TIP.ordinal]
        val ringTip = joints[HandJoint.Index.RING_TIP.ordinal]
        val littleTip = joints[HandJoint.Index.LITTLE_TIP.ordinal]

        val bases = arrayOf(indexBase, middleBase, ringBase, littleBase)
        val tips = arrayOf(indexTipRaw, middleTip, ringTip, littleTip)
        var minCurl = Float.MAX_VALUE
        var coreMinCurl = Float.MAX_VALUE
        for (i in 0..3) {
            val baseLen = (bases[i] - wrist).length()
            if (baseLen < 0.01f) return null
            val curl = (tips[i] - wrist).length() / baseLen
            if (curl < minCurl) minCurl = curl
            if (i <= 2 && curl < coreMinCurl) coreMinCurl = curl
        }

        // 右手：(食指根 − 腕) × (小指根 − 腕) 指向掌心正前方；左手取反（与 StarFieldPalm 一致）
        val cross = (indexBase - wrist).cross(littleBase - wrist)
        if (cross.lengthSquared() < 1e-10f) return null
        val rawNormal = (if (isRight) cross else -cross).normalized()
        val prevNormal = smoothNormals[slot]
        val normal = if (prevNormal != null && prevNormal.dot(rawNormal) > -0.2f) {
            val dtN = (now - normalLastTime[slot]).coerceIn(1e-4f, 0.25f)
            val alpha = 1f - exp(-18f * dtN)
            val blended = prevNormal + (rawNormal - prevNormal) * alpha
            if (blended.lengthSquared() > 1e-8f) blended.normalized() else rawNormal
        } else {
            rawNormal
        }
        smoothNormals[slot] = normal
        normalLastTime[slot] = now

        val rawPalm = (wrist + middleBase) * 0.5f
        val smoothPalm = palmFilters[slot].filter(rawPalm, now)
        val smoothIndexTip = tipFilters[slot].filter(indexTipRaw, now)
        joints[HandJoint.Index.INDEX_TIP.ordinal] = smoothIndexTip
        lastJoints[slot] = joints.copyOf()
        lastWrist[slot] = wrist

        val pinchFromSdk = pinchData?.takeIf { it.isReady }?.pinchValue
        val pinchFallback = if (thumbTipValid) {
            ((0.038f - (thumbTip - indexTipRaw).length()) / 0.022f).coerceIn(0f, 1f)
        } else {
            0f
        }
        val pinch = (pinchFromSdk ?: pinchFallback).coerceIn(0f, 1f)

        val fingersUp = (middleTip - wrist).normalized().y
        return MatrixHandSample(
            isRight = isRight,
            palmCenter = smoothPalm,
            palmNormal = normal,
            fingersUp = fingersUp,
            minCurl = min(minCurl, 3f),
            pinch = pinch,
            indexTip = smoothIndexTip,
            joints = joints,
            coreMinCurl = min(coreMinCurl, 3f),
        )
    }

    fun toVisuals(
        left: MatrixHandSample?,
        right: MatrixHandSample?,
        gestures: MatrixGestures,
    ): List<CodeHandVisual> {
        if (left == null && right == null) return emptyList()
        val out = ArrayList<CodeHandVisual>(2)
        for ((idx, sample) in arrayOf(left, right).withIndex()) {
            val s = sample ?: continue
            val j = s.joints ?: continue
            val isOwner = gestures.ownerHand == idx && (gestures.action == MatrixGestures.Action.CHARGING || gestures.action == MatrixGestures.Action.FREEZE)
            val energy = when {
                gestures.action == MatrixGestures.Action.FREEZE && isOwner -> 1f
                gestures.action == MatrixGestures.Action.CHARGING && isOwner -> gestures.charge
                idx == 0 && gestures.phoneShown -> 0.55f + 0.38f * gestures.phoneEarApproach
                else -> s.pinch * 0.45f
            }
            val tips = arrayOf(j[5], j[10], j[15], j[20], j[25])
            out += CodeHandVisual(s.isRight, s.palmCenter, j, tips, s.pinch, energy)
        }
        return out
    }

    private fun Vector3.valid() =
        x.isFinite() && y.isFinite() && z.isFinite() && (abs(x) > 1e-5f || abs(y) > 1e-5f || abs(z) > 1e-5f)

    private companion object {
        val CORE_HAND_JOINTS = setOf(
            HandJoint.Index.WRIST,
            HandJoint.Index.INDEX_PROXIMAL,
            HandJoint.Index.MIDDLE_PROXIMAL,
            HandJoint.Index.RING_PROXIMAL,
            HandJoint.Index.LITTLE_PROXIMAL,
            HandJoint.Index.INDEX_TIP,
            HandJoint.Index.MIDDLE_TIP,
            HandJoint.Index.RING_TIP,
            HandJoint.Index.LITTLE_TIP,
        )
    }
}
