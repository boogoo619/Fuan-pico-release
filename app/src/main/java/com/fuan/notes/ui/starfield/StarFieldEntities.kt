package com.fuan.notes.ui.starfield

import com.fuan.notes.core.starfield.StarViewPose
import com.fuan.notes.core.starfield.V3
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlin.math.atan2
import kotlin.math.sqrt

/** 实体变换小工具。 */
internal fun Entity.tc(): TransformComponent = components.get<TransformComponent>() ?: TransformComponent().also { components.set(it) }

internal fun Entity.place(p: V3, yaw: Float = 0f, pitch: Float = 0f, scale: Float = 1f) {
    val t = tc()
    t.position = Vector3(p.x, p.y, p.z)
    t.quaternion = orientation(yaw, pitch)
    t.scaleVector = Vector3(scale, scale, scale)
}

internal fun Entity.placePose(pose: StarViewPose) {
    val t = tc()
    t.position = Vector3(pose.position.x, pose.position.y, pose.position.z)
    // 与 StarViewPose.apply(L) = P + rotateY(rotateX(L * s, pitch), yaw) 完全一致
    val qYaw = Quat(Vector3(0f, 1f, 0f), pose.yaw)
    t.quaternion = if (pose.pitch == 0f) qYaw else qYaw.times(Quat(Vector3(1f, 0f, 0f), pose.pitch))
    t.scaleVector = Vector3(pose.scale, pose.scale, pose.scale)
}

internal fun Entity.placeScaled(p: V3, yaw: Float, sx: Float, sy: Float, sz: Float) {
    val t = tc()
    t.position = Vector3(p.x, p.y, p.z)
    t.quaternion = orientation(yaw, 0f)
    t.scaleVector = Vector3(sx, sy, sz)
}

/** 先俯仰（绕 X，使 +Z 指向目标高度）再绕竖直轴。 */
internal fun orientation(yaw: Float, pitch: Float): Quat {
    val y = Quat(Vector3(0f, 1f, 0f), yaw)
    return if (pitch == 0f) y else y.times(Quat(Vector3(1f, 0f, 0f), -pitch))
}

/** 让实体 +Z 朝向 head：返回 (yaw, pitch)。 */
internal fun facing(p: V3, head: V3): Pair<Float, Float> {
    val v = head - p
    val yaw = atan2(v.x, v.z)
    val pitch = atan2(v.y, sqrt(v.x * v.x + v.z * v.z).coerceAtLeast(1e-4f))
    return yaw to pitch
}

internal fun Vector3.v3() = V3(x, y, z)
