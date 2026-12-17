package com.fuan.notes.core.starfield

import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.sqrt

// 左手面板（star-map-ai.md 第 2 节、star-map.md「与左手面板」）：左手掌心朝向自己 + 手在头部前方，保持约 0.3 秒出现；
// 放下或翻掌约 0.3 秒后淡出；短暂抖动不闪；双手操作星空期间不出现，结束后要重新保持 0.3 秒。对应 AVP `StarFieldPalm.swift`。
// 坐标都是 Stage 坐标（米）。PICO 的指根关节是 `*_PROXIMAL`（OpenXR 约定：近节指骨的根 = 掌指关节）。

/** 一只手这一帧用到的关节。 */
data class StarFieldPalmPose(val wrist: V3, val indexKnuckle: V3, val middleKnuckle: V3, val littleKnuckle: V3, val isLeft: Boolean = true) {
    /** 掌心中心：腕与中指根的中点。 */
    val center get() = (wrist + middleKnuckle) * 0.5f

    /** 掌心朝向（单位向量）：(食指根 − 腕) × (小指根 − 腕) 对右手指出掌心，左手取反。符号只在 [StarFieldPalm.LEFT_SIGN] 一处。 */
    val palmNormal: V3
        get() {
            val c = (indexKnuckle - wrist).cross(littleKnuckle - wrist)
            val l = c.length()
            if (l <= 1e-6f) return V3.ZERO
            return c * ((if (isLeft) StarFieldPalm.LEFT_SIGN else 1f) / l)
        }

    /** 手指方向（腕 → 中指根）。 */
    val fingers: V3
        get() {
            val v = middleKnuckle - wrist
            val l = v.length()
            return if (l > 1e-6f) v / l else V3.UP
        }
}

object StarFieldPalm {
    /** 左手的掌心方向 = −(食指根 − 腕) × (小指根 − 腕)。真机若发现「掌心朝外才出现」，只改这里。 */
    const val LEFT_SIGN = -1f
    const val FACING = 0.5f
    const val MIN_AHEAD = 0.15f
    const val MAX_ANGLE = 60 * DEG
    const val MAX_ABOVE = 0.25f
    const val MAX_BELOW = 0.75f
    const val HOLD = 0.3
    /** 面板相对掌心：与掌心同高、朝脸 5 cm、往右（朝身体中线）15 cm、往指尖 5 cm；整体 0.7 倍（visionOS 第四批真机最终值）。 */
    const val LIFT = 0f
    const val TOWARD_EYE = 0.05f
    const val SHIFT_RIGHT = 0.15f
    const val TOWARD_FINGERS = 0.05f
    const val SCALE = 0.7f
    const val TILT_TO_HEAD = 1f

    fun qualifies(pose: StarFieldPalmPose, head: V3, forward: V3) = facingAmount(pose, head) >= FACING && inFront(pose, head, forward)

    fun facingAmount(pose: StarFieldPalmPose, head: V3): Float {
        val toEye = head - pose.center
        val l = toEye.length()
        if (l <= 1e-4f) return -1f
        return pose.palmNormal.dot(toEye / l)
    }

    fun inFront(pose: StarFieldPalmPose, head: V3, forward: V3): Boolean {
        var f = V3(forward.x, 0f, forward.z)
        if (f.lengthSquared() <= 1e-8f) return false
        f = f.normalized()
        val v = pose.center - head
        val flat = V3(v.x, 0f, v.z)
        val ahead = flat.dot(f)
        if (ahead < MIN_AHEAD) return false
        val angle = acos((ahead / max(flat.length(), 1e-4f)).coerceIn(-1f, 1f))
        if (angle > MAX_ANGLE) return false
        return v.y <= MAX_ABOVE && v.y >= -MAX_BELOW
    }

    data class Placement(val position: V3, val yaw: Float, val pitch: Float)

    fun placement(pose: StarFieldPalmPose, head: V3) = placement(pose.center, pose.fingers, head)

    /** 只给掌心中心与手指方向（截图用的固定位置也走这里，手指缺省朝上）。 */
    fun placement(palm: V3, fingers: V3 = V3.UP, head: V3): Placement {
        var toEye = head - palm
        toEye = V3(toEye.x, 0f, toEye.z)
        val d = if (toEye.length() > 1e-4f) toEye.normalized() else V3(0f, 0f, 1f)
        val right = (-d).cross(V3.UP)
        val p = palm + V3(0f, LIFT, 0f) + d * TOWARD_EYE + right * SHIFT_RIGHT + fingers * TOWARD_FINGERS
        val v = head - p
        val yaw = atan2(v.x, v.z)
        val pitch = atan2(v.y, max(sqrt(v.x * v.x + v.z * v.z), 1e-4f)) * TILT_TO_HEAD
        return Placement(p, yaw, pitch)
    }
}

/**
 * 左手面板的出现 / 隐藏状态机：合格持续 0.3 s 才出现；出现后不合格持续 0.3 s 才隐藏；被挡（双手操作星空中）立刻隐藏并清计时。
 */
class StarFieldPalmGate {
    var isShown = false; private set
    private var since: Double? = null

    fun update(qualifies: Boolean, blocked: Boolean, now: Double): Boolean {
        if (blocked) {
            isShown = false
            since = null
            return isShown
        }
        val wantsFlip = if (isShown) !qualifies else qualifies
        val s = since
        if (!wantsFlip) since = null
        else if (s != null) {
            if (now - s >= StarFieldPalm.HOLD) { isShown = !isShown; since = null }
        } else since = now
        return isShown
    }

    fun reset() { isShown = false; since = null }
}
