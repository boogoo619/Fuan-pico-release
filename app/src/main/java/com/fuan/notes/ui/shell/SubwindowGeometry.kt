package com.fuan.notes.ui.shell

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.foundation.geometry.NormalizedPoint3D
import com.pico.spatial.ui.foundation.geometry.Rotation3D
import com.pico.spatial.ui.foundation.geometry.RotationAxis3D
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * 左侧独立 `Subwindow` 侧栏的几何与自适应内倾角计算。
 *
 * PICO Planar 窗口默认出现在距人眼 1.75 m 处并启用动态缩放，单位 dp 对应视角近似恒定。
 * 设主窗宽 W、与主窗左缘间距 g、侧窗宽 S（SDK 固定 360 dp）、右缘铰链距主窗中心 h = W/2 + g，
 * 令侧窗绕右缘（[NormalizedPoint3D.Right]）朝用户旋转后中心法线正对人眼 (0, D)，精确解为：
 *     θ_face = atan2(h, D) + arcsin(S / (2·sqrt(D² + h²)))
 */
object SubwindowGeometry {
    /** PICO SDK `Subwindow` 固定宽（与 `SubwindowDefaults.FixWidth` 一致）。 */
    val Width: Dp = 360.dp

    /** 左侧 `Subwindow` 与主窗左缘的间距（官方默认 `SubwindowDefaults.Gap = 24 dp`）。 */
    val Gap: Dp = 24.dp

    /** PICO Planar 窗口默认视距（米）。 */
    const val DefaultViewDistanceMeters: Float = 1.75f

    /** 系统物理长度换算不可用时的回退视距（dp）。 */
    const val FallbackViewDistanceDp: Float = 1750f

    /** 认为系统换算出的视距有效的最小下限（dp）。 */
    const val MinValidViewDistanceDp: Float = 400f

    /** 包裹系数：1.0 表示侧窗中心法线直面用户。 */
    const val WrapFactor: Float = 1.0f

    /** 自适应内倾角上限（度），避免超宽窗口时折角过大。 */
    const val MaxDegrees: Float = 38f

    /** 低于此角度视为与主窗平齐，不再构造 `Rotation3D`。 */
    private const val FlatEpsilonDegrees: Float = 0.05f

    fun resolveViewDistanceDp(measuredDp: Float): Float =
        if (measuredDp > MinValidViewDistanceDp) measuredDp else FallbackViewDistanceDp

    /** 计算使左侧 Subwindow 中心法线正对用户时的内倾角（度）。 */
    fun faceUserDegrees(
        mainWidth: Dp,
        viewDistanceDp: Float,
        gap: Dp = Gap,
        subwindowWidth: Dp = Width,
    ): Float {
        if (mainWidth <= 0.dp || viewDistanceDp <= 1f) return 0f
        val hingeX = mainWidth.value / 2f + gap.value.coerceAtLeast(0f)
        val radius = hypot(viewDistanceDp.toDouble(), hingeX.toDouble())
        val hingeAngle = atan2(hingeX.toDouble(), viewDistanceDp.toDouble())
        val halfSpanRatio = (subwindowWidth.value / (2.0 * radius)).coerceIn(0.0, 1.0)
        return Math.toDegrees(hingeAngle + asin(halfSpanRatio)).toFloat()
    }

    /** 按主窗宽度计算最终应用到左侧 Subwindow 的内倾角（度）。 */
    fun adaptiveDegrees(
        mainWidth: Dp,
        viewDistanceDp: Float,
        gap: Dp = Gap,
        wrapFactor: Float = WrapFactor,
        subwindowWidth: Dp = Width,
        maxDegrees: Float = MaxDegrees,
    ): Float {
        if (wrapFactor <= 0f) return 0f
        val raw = faceUserDegrees(mainWidth, viewDistanceDp, gap, subwindowWidth) * wrapFactor
        return raw.coerceIn(0f, maxDegrees)
    }

    /** 构造左侧 Subwindow 绕右缘向用户内倾的 `Rotation3D`；接近 0° 时返回 null。 */
    fun rotationForLeftSubwindow(degree: Float): Rotation3D? =
        if (abs(degree) < FlatEpsilonDegrees) {
            null
        } else {
            Rotation3D(
                degree = degree,
                axis = RotationAxis3D.Y,
                pivot = NormalizedPoint3D.Right,
            )
        }

    /** 构造右侧 Subwindow 绕左缘向用户内倾的 `Rotation3D`（绕 +Y 取负角）；接近 0° 时返回 null。 */
    fun rotationForRightSubwindow(degree: Float): Rotation3D? =
        if (abs(degree) < FlatEpsilonDegrees) {
            null
        } else {
            Rotation3D(
                degree = -degree,
                axis = RotationAxis3D.Y,
                pivot = NormalizedPoint3D.Left,
            )
        }
}
