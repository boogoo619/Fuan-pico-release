package com.fuan.notes.ui.common

/**
 * 全空间 Stage 的进程级单实例登记结果。
 */
internal data class StageSessionRegistration(
    val sessionId: Long,
    val accepted: Boolean,
)

/**
 * 进程内尚未走完 `onDispose` 的全空间 Stage 实例记录。
 */
internal data class StageSessionRecord<Nav : Any>(
    val id: Long,
    val navigator: Nav,
    val forceFinish: () -> Unit,
    var foreground: Boolean = false,
    var closing: Boolean = false,
)

/**
 * 全空间 Stage 单实例生命周期超时常量（毫秒）。
 */
internal object StageLifecycleTimeouts {
    /** 系统切出（`ON_STOP`）时等待关联窗口还原的上限。 */
    const val SYSTEM_EXIT_RESTORE_WAIT_MS = 800L

    /** 调用 `closeStage()` 后等待 `onDispose` 销毁的上限，超时触发 `Activity.finish()` 兜底。 */
    const val STAGE_CLOSE_WAIT_MS = 600L

    /** 重入前关闭残留后台 Stage 实例的等待上限。 */
    const val STALE_CLOSE_WAIT_MS = 1_000L

    /** `openStage` 返回 Allowed 后保持 `entering` 等待新 Stage 挂载登记的上限。 */
    const val LAUNCH_MOUNT_WAIT_MS = 2_000L
}

/**
 * 全空间 Stage 进程级单实例会话登记表（纯逻辑，零 Android/SDK 依赖）：
 * - 同一时间至多存在一个未关闭的活跃实例，重复拉起的并发实例直接拒绝并由宿主 `Activity.finish()` 自毁；
 * - 追踪所有尚未执行 `onDispose` 释放原生资源的残留实例，防止系统最小化后叠开。
 */
internal class StageSessionRegistry<Nav : Any> {
    private var nextId = 1L
    private val sessions = LinkedHashMap<Long, StageSessionRecord<Nav>>()

    var activeSessionId: Long? = null
        private set

    var registrationSequence: Long = 0L
        private set

    val hasForegroundSession: Boolean
        get() = activeSessionId?.let { id ->
            sessions[id]?.let { it.foreground && !it.closing }
        } == true

    val hasAliveSession: Boolean
        get() = sessions.isNotEmpty()

    val aliveCount: Int
        get() = sessions.size

    fun register(navigator: Nav, forceFinish: () -> Unit): StageSessionRegistration {
        val id = nextId++
        if (sessions.values.any { !it.closing }) {
            return StageSessionRegistration(sessionId = id, accepted = false)
        }
        sessions[id] = StageSessionRecord(
            id = id,
            navigator = navigator,
            forceFinish = forceFinish,
        )
        activeSessionId = id
        registrationSequence++
        return StageSessionRegistration(sessionId = id, accepted = true)
    }

    fun onStart(sessionId: Long): Boolean {
        if (activeSessionId != sessionId) return false
        val rec = sessions[sessionId] ?: return false
        if (rec.closing) return false
        rec.foreground = true
        return true
    }

    fun markClosing(sessionId: Long): Boolean {
        val rec = sessions[sessionId] ?: return false
        rec.foreground = false
        val firstTransition = !rec.closing
        if (firstTransition) {
            rec.closing = true
        }
        if (activeSessionId == sessionId) {
            activeSessionId = null
        }
        return firstTransition
    }

    fun markAllClosing(): List<StageSessionRecord<Nav>> {
        val snapshot = sessions.values.toList()
        for (rec in snapshot) {
            rec.foreground = false
            rec.closing = true
        }
        activeSessionId = null
        return snapshot
    }

    fun unregister(sessionId: Long) {
        sessions.remove(sessionId)
        if (activeSessionId == sessionId) {
            activeSessionId = null
        }
    }

    fun isAlive(sessionId: Long): Boolean = sessions.containsKey(sessionId)

    fun isOwner(sessionId: Long): Boolean = activeSessionId == sessionId

    fun isOwnerOrIdle(sessionId: Long): Boolean = activeSessionId == null || activeSessionId == sessionId

    fun record(sessionId: Long): StageSessionRecord<Nav>? = sessions[sessionId]

    fun aliveRecords(): List<StageSessionRecord<Nav>> = sessions.values.toList()
}
