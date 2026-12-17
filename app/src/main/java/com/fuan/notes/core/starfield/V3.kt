package com.fuan.notes.core.starfield

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt

/**
 * 星图三维向量：米，y 向上，正前方 −Z。纯值类型，JVM 单测可用，不依赖 SDK。
 */
data class V3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: V3) = V3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: V3) = V3(x - o.x, y - o.y, z - o.z)
    operator fun times(k: Float) = V3(x * k, y * k, z * k)
    operator fun div(k: Float) = V3(x / k, y / k, z / k)
    operator fun unaryMinus() = V3(-x, -y, -z)

    fun dot(o: V3) = x * o.x + y * o.y + z * o.z
    fun cross(o: V3) = V3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun length() = sqrt(x * x + y * y + z * z)
    fun lengthSquared() = x * x + y * y + z * z
    fun normalized(): V3 {
        val l = length()
        return if (l > 1e-9f) this / l else ZERO
    }
    fun distance(o: V3) = (this - o).length()
    fun isFinite() = x.isFinite() && y.isFinite() && z.isFinite()

    /** 水平长度（只看 x、z）。 */
    fun flatLength() = sqrt(x * x + z * z)

    companion object {
        val ZERO = V3(0f, 0f, 0f)
        val UP = V3(0f, 1f, 0f)
        val FORWARD = V3(0f, 0f, -1f)
    }
}

/** 两个单位向量（或任意向量）的夹角（弧度）。 */
fun angleBetween(a: V3, b: V3): Float {
    val la = a.length()
    val lb = b.length()
    if (la < 1e-6f || lb < 1e-6f) return Math.PI.toFloat()
    return acos((a.dot(b) / (la * lb)).coerceIn(-1f, 1f))
}

/** 二维（x 向右、y 向上）。 */
data class V2(val x: Float, val y: Float) {
    operator fun plus(o: V2) = V2(x + o.x, y + o.y)
}

internal const val PI_F = Math.PI.toFloat()
internal const val DEG = PI_F / 180f

internal fun smoothstep(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return t * t * (3 - 2 * t)
}
