package com.fuan.notes.ui.matrix

/**
 * 矩阵模式无手追兜底退出状态机：
 * 即使此前已进入过手部追踪（`timeline.handsSeen == true`），只要连续丢失手部追踪超过 [timeoutSec]（默认 4 秒），
 * 自动恢复显示 `[ 退出矩阵 ]` 面板，避免用户中途拿起手柄或切换输入模态后无法在应用内退出。
 */
internal class MatrixHandLossTracker(
    private val timeoutSec: Float = MatrixTuning.HANDS_WAIT_MS / 1000f,
) {
    private var firstSeenAt: Float? = null
    private var lastHandAt: Float? = null
    var lastLostElapsed: Float = 0f
        private set

    fun update(nowSec: Float, sawAnyHand: Boolean): Boolean {
        if (firstSeenAt == null) firstSeenAt = nowSec
        if (sawAnyHand) {
            lastHandAt = nowSec
            lastLostElapsed = 0f
            return false
        }
        val anchor = lastHandAt ?: firstSeenAt!!
        val lost = (nowSec - anchor).coerceAtLeast(0f)
        lastLostElapsed = lost
        return lost >= timeoutSec
    }
}
