package com.fuan.notes.core.starfield

// PICO 的注视路线选择与捏合滞回。给 AI 的接口与类型（StarMapActions、StarGroup、StarRestoreScope 等）统一在
// com.fuan.notes.core.ai.StarMapActions。

/**
 * PICO 注视识别与自动切换路线（star-map.md「平台差异」）：
 * - 路一 HOVER：每颗星挂看不见的命中体 + 系统 `HoverEffectComponent`，捏合由系统点按给出；「注视显示标题」用头的朝向近似；
 * - 路二 EYE：眼动权限 + `EyeTrackingProvider` 自算命中、自画白色光圈，捏合用手部追踪判断。
 * 自动：有眼动权限且确实读到注视数据就用路二，否则路一。开发版调试开关（`debug.fuan.star.gaze`）可强制某一路。
 */
enum class StarGazeRoute { HOVER, EYE }

enum class StarGazeForce(val raw: String) {
    AUTO("auto"), HOVER("hover"), EYE("eye");

    companion object {
        fun of(raw: String?) = entries.firstOrNull { it.raw == raw?.trim()?.lowercase() } ?: AUTO
    }
}

object StarGazeRouting {
    /** 注视数据多久没来就算「读不到」（秒）。 */
    const val STALE = 0.5

    fun resolve(force: StarGazeForce, permitted: Boolean, lastEyeDataAge: Double?): StarGazeRoute = when (force) {
        StarGazeForce.HOVER -> StarGazeRoute.HOVER
        StarGazeForce.EYE -> StarGazeRoute.EYE
        StarGazeForce.AUTO -> if (permitted && lastEyeDataAge != null && lastEyeDataAge <= STALE) StarGazeRoute.EYE else StarGazeRoute.HOVER
    }
}

/** 手部追踪的捏合判断（路二、拖动、双手操作用）：带滞回，按下 ≥ 0.85、松开 < 0.6，免得在阈值附近抖。 */
class StarPinchDetector(private val down: Float = 0.85f, private val up: Float = 0.6f) {
    var pressed = false; private set

    /** 喂这一帧的捏合值（0…1，null = 这只手没追踪到 / 数据不可用）。返回 +1 按下、−1 松开、0 不变。 */
    fun feed(value: Float?): Int {
        if (value == null) {
            if (pressed) { pressed = false; return -1 }
            return 0
        }
        if (!pressed && value >= down) { pressed = true; return 1 }
        if (pressed && value < up) { pressed = false; return -1 }
        return 0
    }
}
