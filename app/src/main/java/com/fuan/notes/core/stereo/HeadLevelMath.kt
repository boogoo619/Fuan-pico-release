package com.fuan.notes.core.stereo

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

data class Vec3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = Vec3(x * s, y * s, z * s)

    fun dot(o: Vec3): Float = x * o.x + y * o.y + z * o.z

    fun cross(o: Vec3): Vec3 = Vec3(
        y * o.z - z * o.y,
        z * o.x - x * o.z,
        x * o.y - y * o.x,
    )

    fun length(): Float = sqrt(x * x + y * y + z * z)

    fun normalized(): Vec3 {
        val len = length()
        return if (len > 1e-6f) Vec3(x / len, y / len, z / len) else Vec3(0f, 0f, 0f)
    }

    companion object {
        val UP = Vec3(0f, 1f, 0f)
        val RIGHT = Vec3(1f, 0f, 0f)
        val FORWARD = Vec3(0f, 0f, -1f)
    }
}

/**
 * 头部欧拉角（单位：度，右手坐标系 +X 右 / +Y 上 / -Z 前）：
 * - [yawDeg]：水平偏航（向左转头为正）
 * - [pitchDeg]：俯仰（抬头为正、低头为负）
 * - [rollDeg]：横滚歪斜（右耳下倾 / 顺时针歪头为正；水平仪线按 `-rollDeg` 旋转即可与真实地平线保持平行）
 */
data class HeadAngles(
    val yawDeg: Float,
    val pitchDeg: Float,
    val rollDeg: Float,
)

data class DeadZonePose(
    val yawDeg: Float,
    val pitchDeg: Float,
)

object HeadLevelMath {
    private const val RAD_TO_DEG = (180.0 / PI).toFloat()
    private const val DEG_TO_RAD = (PI / 180.0).toFloat()

    /** 使用单位化四元数 `(qx, qy, qz, qw)` 旋转向量 `v`。 */
    fun rotateByQuat(qx: Float, qy: Float, qz: Float, qw: Float, v: Vec3): Vec3 {
        val norm = sqrt(qx * qx + qy * qy + qz * qz + qw * qw)
        if (norm < 1e-6f) return v
        val x = qx / norm
        val y = qy / norm
        val z = qz / norm
        val w = qw / norm

        val u = Vec3(x, y, z)
        val t = u.cross(v) * 2f
        return v + (t * w) + u.cross(t)
    }

    /** 从头部四元数提取朝向角与地平线横滚角（避开俯仰接近 ±90° 时的奇异跳变）。 */
    fun extractHeadAngles(qx: Float, qy: Float, qz: Float, qw: Float): HeadAngles {
        val forward = rotateByQuat(qx, qy, qz, qw, Vec3.FORWARD).normalized()
        val right = rotateByQuat(qx, qy, qz, qw, Vec3.RIGHT).normalized()

        val pitchRad = asin(forward.y.coerceIn(-1f, 1f).toDouble())
        val pitchDeg = (pitchRad * RAD_TO_DEG).toFloat()
        val yawDeg = (atan2(-forward.x.toDouble(), -forward.z.toDouble()) * RAD_TO_DEG).toFloat()

        // 水平参考基：horizonRight = normalize(forward × UP)
        val horizCross = forward.cross(Vec3.UP)
        val horizLen = horizCross.length()
        val rollDeg = if (horizLen > 0.18f) {
            // 常规俯仰（约 ±79° 内）：直接与真实地平线求夹角
            val horizonRight = horizCross * (1f / horizLen)
            val horizonUp = horizonRight.cross(forward).normalized()
            val sinRoll = -right.dot(horizonUp)
            val cosRoll = right.dot(horizonRight)
            (atan2(sinRoll.toDouble(), cosRoll.toDouble()) * RAD_TO_DEG).toFloat()
        } else {
            // 极端垂直俯仰（看正脚下/正头顶）时渐弱避免奇点翻转
            0f
        }

        return HeadAngles(
            yawDeg = normalizeAngleDeg(yawDeg),
            pitchDeg = pitchDeg,
            rollDeg = normalizeAngleDeg(rollDeg),
        )
    }

    /** 由 `(yawDeg, pitchDeg)` 重建单位前向向量。 */
    fun forwardFromYawPitch(yawDeg: Float, pitchDeg: Float): Vec3 {
        val yaw = yawDeg * DEG_TO_RAD
        val pitch = pitchDeg * DEG_TO_RAD
        val cosP = cos(pitch)
        return Vec3(
            x = -sin(yaw) * cosP,
            y = sin(pitch),
            z = -cos(yaw) * cosP,
        ).normalized()
    }

    /** 计算相邻两帧前向向量之间的角速度（度/秒），用于稳定性提示。 */
    fun angularSpeedDegPerSec(prevForward: Vec3, curForward: Vec3, dtSec: Float): Float {
        if (dtSec <= 1e-4f) return 0f
        val d = prevForward.normalized().dot(curForward.normalized()).coerceIn(-1f, 1f)
        val angleDeg = (acos(d.toDouble()) * RAD_TO_DEG).toFloat()
        return angleDeg / dtSec
    }

    /**
     * 死区延迟跟随（Lazy-Follow）：
     * 头部转角在 `[deadZoneYawDeg, deadZonePitchDeg]` 范围内时面板保持世界锁定不动，
     * 方便视线向下点击快门按钮；超出死区后以平滑阻尼跟上；[locked] 为 true（如倒计时）时完全锁定。
     */
    fun updateDeadZoneFollow(
        current: DeadZonePose,
        headYawDeg: Float,
        headPitchDeg: Float,
        dtSec: Float,
        deadZoneYawDeg: Float = 16f,
        deadZonePitchDeg: Float = 14f,
        followSpeed: Float = 7.5f,
        locked: Boolean = false,
    ): DeadZonePose {
        if (locked || dtSec <= 0f) return current
        val alpha = (1f - exp((-followSpeed * dtSec.coerceIn(0f, 0.25f)).toDouble())).toFloat()

        val dy = normalizeAngleDeg(headYawDeg - current.yawDeg)
        val excessYaw = if (abs(dy) > deadZoneYawDeg) dy - sign(dy) * deadZoneYawDeg else 0f

        val dp = headPitchDeg - current.pitchDeg
        val excessPitch = if (abs(dp) > deadZonePitchDeg) dp - sign(dp) * deadZonePitchDeg else 0f

        return DeadZonePose(
            yawDeg = normalizeAngleDeg(current.yawDeg + excessYaw * alpha),
            pitchDeg = (current.pitchDeg + excessPitch * alpha).coerceIn(-70f, 70f),
        )
    }

    /** 由 3×3 相机内参矩阵的 `(fx, fy)` 计算整幅图像的水平/垂直视场角（度）。 */
    fun computeFovFromIntrinsics(width: Int, height: Int, fx: Float, fy: Float): Pair<Float, Float> {
        if (width <= 0 || height <= 0 || fx <= 1f || fy <= 1f || !fx.isFinite() || !fy.isFinite()) {
            return 88f to 66f
        }
        val hFov = (2.0 * atan(width / (2.0 * fx)) * RAD_TO_DEG).toFloat().coerceIn(25f, 140f)
        val vFov = (2.0 * atan(height / (2.0 * fy)) * RAD_TO_DEG).toFloat().coerceIn(20f, 120f)
        return hFov to vFov
    }

    fun normalizeAngleDeg(deg: Float): Float {
        var a = deg % 360f
        if (a > 180f) a -= 360f
        if (a <= -180f) a += 360f
        return a
    }
}

/**
 * 头部移动过快提示防抖状态机：
 * 结合低通滤波、触发持续时间门槛、双阈值迟滞与最短停留时间，防止临界晃动导致 HUD 频繁闪烁。
 */
class HeadStabilityTracker(
    private val enterThresholdDegPerSec: Float = 38f,
    private val exitThresholdDegPerSec: Float = 18f,
    private val smoothingTauSec: Float = 0.14f,
    private val enterHoldSec: Float = 0.25f,
    private val minVisibleSec: Float = 1.1f,
    private val exitCalmSec: Float = 0.35f,
) {
    var filteredSpeedDegPerSec: Float = 0f
        private set
    var isUnsteady: Boolean = false
        private set

    private var aboveEnterSec: Float = 0f
    private var visibleSec: Float = 0f
    private var belowExitSec: Float = 0f

    fun reset() {
        filteredSpeedDegPerSec = 0f
        isUnsteady = false
        aboveEnterSec = 0f
        visibleSec = 0f
        belowExitSec = 0f
    }

    fun update(rawSpeedDegPerSec: Float, dtSec: Float): Boolean {
        val dt = dtSec.coerceIn(0f, 0.25f)
        if (dt <= 0f) return isUnsteady
        val safeRaw = if (rawSpeedDegPerSec.isFinite()) rawSpeedDegPerSec.coerceIn(0f, 360f) else 0f
        val alpha = (1.0 - exp((-dt / smoothingTauSec).toDouble())).toFloat()
        filteredSpeedDegPerSec += (safeRaw - filteredSpeedDegPerSec) * alpha

        if (!isUnsteady) {
            if (filteredSpeedDegPerSec >= enterThresholdDegPerSec) {
                aboveEnterSec += dt
                if (aboveEnterSec >= enterHoldSec) {
                    isUnsteady = true
                    visibleSec = 0f
                    belowExitSec = 0f
                    aboveEnterSec = 0f
                }
            } else {
                aboveEnterSec = 0f
            }
        } else {
            visibleSec += dt
            if (filteredSpeedDegPerSec <= exitThresholdDegPerSec) {
                belowExitSec += dt
                if (visibleSec >= minVisibleSec && belowExitSec >= exitCalmSec) {
                    isUnsteady = false
                    aboveEnterSec = 0f
                    visibleSec = 0f
                    belowExitSec = 0f
                }
            } else {
                belowExitSec = 0f
            }
        }
        return isUnsteady
    }
}
