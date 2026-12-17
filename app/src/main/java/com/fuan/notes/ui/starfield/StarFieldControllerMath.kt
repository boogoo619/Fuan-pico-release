package com.fuan.notes.ui.starfield

import com.fuan.notes.core.starfield.StarFieldGraph
import kotlin.math.abs
import kotlin.math.sign

/**
 * 星图与相机阶段手柄摇杆/按键的纯 Kotlin 逻辑（无 Android 依赖，供单测直接验证）：
 * - 死区与线性重映射
 * - X 键短按（< 450 ms 抬起）与长按（>= 450 ms 按住即刻触发且抬起不再重复）
 * - A / B / Y 沿变检测
 * - `Tab` / `Shift+Tab` 邻星与高连接度星轮换
 */
object StarFieldControllerMath {
    const val STICK_DEADZONE = 0.15f

    /**
     * 摇杆 Y 轴极性符号（+1f 表示向上推返回正值）。
     * 若真机实测 PICO 手柄 Y 轴向下为正，仅需将此处改为 -1f。
     */
    const val STICK_Y_SIGN = 1f

    const val LONG_PRESS_SEC = 0.45

    fun applyDeadzone(raw: Float, deadzone: Float = STICK_DEADZONE): Float {
        if (!raw.isFinite()) return 0f
        val mag = abs(raw)
        if (mag <= deadzone) return 0f
        val span = (1f - deadzone).coerceAtLeast(1e-4f)
        val normalized = ((mag - deadzone) / span).coerceIn(0f, 1f)
        return raw.sign * normalized
    }

    /**
     * `Tab` / `Shift+Tab` 选星顺序：
     * - 未选中时选连接度最高的星（反向时选最末一颗）；
     * - 已选中时若当前星有邻接星则按顺序在邻接星间轮换，否则按全局节点序号前后循环。
     */
    fun pickNextStarIndex(graph: StarFieldGraph?, current: Int?, reverse: Boolean = false): Int? {
        if (graph == null || graph.count <= 0) return null
        if (current == null || current !in 0 until graph.count) {
            return if (reverse) {
                graph.nodes.indices.minByOrNull { graph.nodes[it].linkCount } ?: (graph.count - 1)
            } else {
                graph.nodes.indices.maxByOrNull { graph.nodes[it].linkCount } ?: 0
            }
        }
        val neighbors = graph.neighbors[current]
        if (neighbors.isNotEmpty()) {
            return if (reverse) neighbors.last() else neighbors.first()
        }
        return if (reverse) {
            (current - 1 + graph.count) % graph.count
        } else {
            (current + 1) % graph.count
        }
    }
}

data class StarControllerButtonSnapshot(
    val aPressed: Boolean = false,
    val xPressed: Boolean = false,
    val bPressed: Boolean = false,
    val yPressed: Boolean = false,
)

data class StarControllerEvents(
    val aPressed: Boolean = false,
    val xShortPressed: Boolean = false,
    val xLongPressed: Boolean = false,
    val backPressed: Boolean = false,
)

class StarControllerButtonTracker(
    private val longPressSec: Double = StarFieldControllerMath.LONG_PRESS_SEC,
) {
    private var prev = StarControllerButtonSnapshot()
    private var xDownAtSec: Double? = null
    private var xLongFired = false

    fun update(nowSec: Double, current: StarControllerButtonSnapshot): StarControllerEvents {
        val aDown = !prev.aPressed && current.aPressed
        val backDown = (!prev.bPressed && current.bPressed) || (!prev.yPressed && current.yPressed)

        var xShort = false
        var xLong = false
        if (!prev.xPressed && current.xPressed) {
            xDownAtSec = nowSec
            xLongFired = false
        } else if (prev.xPressed && current.xPressed) {
            val downAt = xDownAtSec
            if (downAt != null && !xLongFired && (nowSec - downAt) >= longPressSec) {
                xLongFired = true
                xLong = true
            }
        } else if (prev.xPressed && !current.xPressed) {
            if (!xLongFired && xDownAtSec != null) {
                xShort = true
            }
            xDownAtSec = null
            xLongFired = false
        }

        prev = current
        return StarControllerEvents(
            aPressed = aDown,
            xShortPressed = xShort,
            xLongPressed = xLong,
            backPressed = backDown,
        )
    }

    fun reset() {
        prev = StarControllerButtonSnapshot()
        xDownAtSec = null
        xLongFired = false
    }
}
