package com.fuan.notes.core.stereo

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

enum class PinchHandSide {
    LEFT,
    RIGHT,
}

data class PinchHandInput(
    val pinchValue: Float?,
    val palmFacingHead: Boolean,
)

/**
 * 空间拍照手势与水平仪纯数学工具：
 * - 识别「掌心朝脸」以避让 PICO 全局系统手势（看掌心呼出 Home 键）；
 * - 俯拍桌面 / 仰拍时平滑淡出中央水平仪，避免遮挡目标文字。
 */
object CameraPalmMath {
    private const val COS_65_DEG = 0.42261826f

    fun isPalmFacingHeadForSystemGesture(
        wrist: Vec3,
        indexProximal: Vec3,
        middleProximal: Vec3,
        littleProximal: Vec3,
        isLeft: Boolean,
        headPos: Vec3,
        headForward: Vec3,
    ): Boolean {
        val palmCenter = (wrist + middleProximal) * 0.5f
        val cross = (indexProximal - wrist).cross(littleProximal - wrist)
        val crossLen = cross.length()
        if (crossLen <= 1e-6f) return false

        // 与 StarFieldPalm 对齐：左手取反，右手为 (食指根 - 腕) × (小指根 - 腕)
        val palmNormal = cross * ((if (isLeft) -1f else 1f) / crossLen)
        val toHead = headPos - palmCenter
        val dist = toHead.length()
        if (dist < 0.15f || dist > 0.85f) return false

        val facing = palmNormal.dot(toHead * (1f / dist))
        if (facing < 0.62f) return false

        val flatFwdLen = sqrt(headForward.x * headForward.x + headForward.z * headForward.z)
        if (flatFwdLen > 1e-4f) {
            val f = Vec3(headForward.x / flatFwdLen, 0f, headForward.z / flatFwdLen)
            val v = palmCenter - headPos
            val flatV = Vec3(v.x, 0f, v.z)
            val ahead = flatV.dot(f)
            if (ahead < 0.12f) return false
            val flatLen = flatV.length().coerceAtLeast(1e-4f)
            if (ahead / flatLen < COS_65_DEG) return false
        } else {
            val fLen = headForward.length().coerceAtLeast(1e-4f)
            val f3 = headForward * (1f / fLen)
            if ((palmCenter - headPos).dot(f3) < 0.12f) return false
        }
        return true
    }

    fun computeLevelAlpha(
        pitchDeg: Float,
        fadeStartDeg: Float = 45f,
        fadeEndDeg: Float = 58f,
    ): Float {
        if (!pitchDeg.isFinite()) return 1f
        val p = abs(pitchDeg)
        if (p <= fadeStartDeg) return 1f
        if (p >= fadeEndDeg) return 0f
        val span = (fadeEndDeg - fadeStartDeg).coerceAtLeast(1e-3f)
        return (1f - (p - fadeStartDeg) / span).coerceIn(0f, 1f)
    }
}

/**
 * 全局盲捏快门仲裁状态机（方案 A：捏下后短仲裁窗即拍，双手均可用）：
 * - 无需注视任何按钮，任意单手由张开到捏紧（>= [downThreshold]）并连续稳定 [minHoldSec]（默认 30 ms），
 *   再经 [arbitrationDelaySec]（默认 90 ms）面板按下仲裁窗即触发拍摄；
 * - 若仲裁期内任意面板收到空间指针按下或按钮点击，立即取消本次挂起并进入 [panelCooldownSec] 冷却，杜绝点击底部栏/缩略图误拍；
 * - 支持进场静默（[entryGraceSec]）、进场前已捏合不误触发、掌心朝脸系统手势屏蔽与丢手防护。
 */
class CameraPinchShutterController(
    private val downThreshold: Float = 0.94f,
    private val upThreshold: Float = 0.55f,
    private val entryGraceSec: Double = 0.40,
    private val minHoldSec: Double = 0.03,
    private val arbitrationDelaySec: Double = 0.09,
    private val panelCooldownSec: Double = 0.35,
    private val triggerCooldownSec: Double = 0.65,
) {
    private var startedAtSec: Double? = null
    private val wasPressed = booleanArrayOf(false, false)
    private val holdStartSec = doubleArrayOf(-1.0, -1.0)
    private var pendingHand: PinchHandSide? = null
    private var pendingStartSec: Double = 0.0
    private var panelPointerActive: Boolean = false
    private var panelCooldownUntilSec: Double = -1.0
    private var cooldownUntilSec: Double = -1.0

    fun onPanelPointerEvent(nowSec: Double, active: Boolean) {
        panelPointerActive = active
        panelCooldownUntilSec = max(panelCooldownUntilSec, nowSec + panelCooldownSec)
        pendingHand = null
    }

    fun onUiButtonAction(nowSec: Double) {
        panelCooldownUntilSec = max(panelCooldownUntilSec, nowSec + panelCooldownSec)
        pendingHand = null
    }

    fun reset(nowSec: Double) {
        startedAtSec = nowSec
        wasPressed[0] = false
        wasPressed[1] = false
        holdStartSec[0] = -1.0
        holdStartSec[1] = -1.0
        pendingHand = null
        pendingStartSec = 0.0
        panelPointerActive = false
        panelCooldownUntilSec = -1.0
        cooldownUntilSec = -1.0
    }

    fun update(
        nowSec: Double,
        left: PinchHandInput?,
        right: PinchHandInput?,
        blocked: Boolean,
    ): Boolean {
        val start = startedAtSec ?: nowSec.also { startedAtSec = it }
        val inEntryGrace = (nowSec - start) < entryGraceSec
        val suppressed = blocked || panelPointerActive || nowSec < panelCooldownUntilSec || inEntryGrace

        processHand(PinchHandSide.LEFT, slot = 0, input = left, nowSec = nowSec, suppressed = suppressed)
        processHand(PinchHandSide.RIGHT, slot = 1, input = right, nowSec = nowSec, suppressed = suppressed)

        if (suppressed) {
            pendingHand = null
            return false
        }

        val pending = pendingHand
        if (pending != null && (nowSec - pendingStartSec) >= arbitrationDelaySec && nowSec >= cooldownUntilSec) {
            pendingHand = null
            cooldownUntilSec = nowSec + triggerCooldownSec
            return true
        }
        return false
    }

    private fun processHand(
        side: PinchHandSide,
        slot: Int,
        input: PinchHandInput?,
        nowSec: Double,
        suppressed: Boolean,
    ) {
        val raw = input?.pinchValue
        if (raw == null || !raw.isFinite()) {
            wasPressed[slot] = false
            holdStartSec[slot] = -1.0
            if (pendingHand == side) pendingHand = null
            return
        }

        val v = raw.coerceIn(0f, 1f)
        val palmBlocked = input.palmFacingHead
        if (suppressed || palmBlocked) {
            holdStartSec[slot] = -1.0
            updatePressedEdgeOnly(slot, v)
            if (suppressed || pendingHand == side) {
                pendingHand = null
            }
            return
        }

        if (!wasPressed[slot]) {
            if (v >= downThreshold) {
                val holdStart = holdStartSec[slot].let { existing ->
                    if (existing < 0.0) nowSec.also { holdStartSec[slot] = it } else existing
                }
                if ((nowSec - holdStart) >= minHoldSec) {
                    wasPressed[slot] = true
                    holdStartSec[slot] = -1.0
                    if (nowSec >= cooldownUntilSec && pendingHand == null) {
                        pendingHand = side
                        pendingStartSec = nowSec
                    }
                }
            } else {
                holdStartSec[slot] = -1.0
            }
        } else if (v < upThreshold) {
            wasPressed[slot] = false
            holdStartSec[slot] = -1.0
            // 保留已挂起的 pendingHand，避免通过稳定门槛后的干脆轻捏（<90 ms）被吞掉；若落到 UI 面板会被面板回调取消
        }
    }

    private fun updatePressedEdgeOnly(slot: Int, v: Float) {
        if (!wasPressed[slot] && v >= downThreshold) {
            wasPressed[slot] = true
        } else if (wasPressed[slot] && v < upThreshold) {
            wasPressed[slot] = false
        }
    }
}

/**
 * 相机盲拍右手 Trigger（R-Trigger）仲裁器：
 * 与 [CameraPinchShutterController] 对齐的 90 ms 面板按下仲裁窗 + 冷却抑制，
 * 确保射线点击快门栏/缩略图或预览卡 UI 时不会触发双连拍或误拍。
 */
class CameraControllerTriggerArbiter(
    private val arbitrationDelaySec: Double = 0.09,
    private val panelCooldownSec: Double = 0.35,
    private val triggerCooldownSec: Double = 0.55,
) {
    private var wasPressed = false
    private var pendingStartSec: Double? = null
    private var panelPointerActive = false
    private var panelCooldownUntilSec = -1.0
    private var cooldownUntilSec = -1.0

    fun onPanelPointerEvent(nowSec: Double, active: Boolean) {
        panelPointerActive = active
        panelCooldownUntilSec = max(panelCooldownUntilSec, nowSec + panelCooldownSec)
        pendingStartSec = null
    }

    fun onUiButtonAction(nowSec: Double) {
        panelCooldownUntilSec = max(panelCooldownUntilSec, nowSec + panelCooldownSec)
        pendingStartSec = null
    }

    fun reset() {
        wasPressed = false
        pendingStartSec = null
        panelPointerActive = false
        panelCooldownUntilSec = -1.0
        cooldownUntilSec = -1.0
    }

    fun update(nowSec: Double, triggerPressed: Boolean, blocked: Boolean): Boolean {
        val suppressed = blocked || panelPointerActive || nowSec < panelCooldownUntilSec
        val rising = !wasPressed && triggerPressed
        wasPressed = triggerPressed

        if (suppressed) {
            pendingStartSec = null
            return false
        }

        if (rising && pendingStartSec == null && nowSec >= cooldownUntilSec) {
            pendingStartSec = nowSec
        }

        val pending = pendingStartSec
        if (pending != null && (nowSec - pending) >= arbitrationDelaySec && nowSec >= cooldownUntilSec) {
            pendingStartSec = null
            cooldownUntilSec = nowSec + triggerCooldownSec
            return true
        }
        return false
    }
}
