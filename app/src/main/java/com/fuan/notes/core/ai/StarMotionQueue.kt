package com.fuan.notes.core.ai

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 星空动效的排队（参见 docs/features/star-map.md、star-map-ai.md）：
 * 「看」类动效（点亮、飞行、聚拢、还原）与标签名浮出，不论来自 AI、剧本还是面板按钮，都排进同一条队，前一件播完才开始下一件。
 * [cancelAll]（停止、退出星图）之后，还没开始的全部跳过；正在播的那一件由星图自己收尾（已完成的动画保留）。
 * 排队按先来后到（kotlinx 的 Mutex 是公平锁）。
 */
class StarMotionQueue {
    private val mutex = Mutex()
    @Volatile private var generation = 0

    /** 排到队尾执行，播完返回 true；排队期间被 [cancelAll] 跳过返回 false。 */
    suspend fun run(job: suspend () -> Unit): Boolean {
        val gen = generation
        return mutex.withLock {
            if (gen != generation) return@withLock false
            job()
            true
        }
    }

    /** 跳过所有还没开始的动效。 */
    fun cancelAll() { generation++ }
}
