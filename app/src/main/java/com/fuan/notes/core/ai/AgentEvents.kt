package com.fuan.notes.core.ai

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.onCompletion
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** 引路光的状态（star-map-ai.md 第 3 节表格）。界面订阅 [AgentEventHub] 得到它。 */
enum class AgentPhase(
    /** 引路光下方的短语；null 表示不显示（动画本身就是反馈）。 */
    val phrase: String?,
) {
    IDLE(null),
    /** 听用户说话（引路光随音量呼吸，见 [AgentEvent.AudioLevel]）。 */
    LISTENING(null),
    /** 等大模型。 */
    UNDERSTANDING("正在理解"),
    SEARCHING("正在搜索"),
    READING("正在阅读"),
    /** classify_notes。 */
    ORGANIZING("正在整理"),
    /** gather / focus_star：光絮向目标方向舒展。 */
    MOVING(null),
    /** set_tags：闪一下。 */
    TAGGING(null),
    /** create_note_from。 */
    WRITING("正在书写"),
    /** 完成：收拢成一点，向结果方向一送，然后消散。 */
    DONE(null),
    NOT_FOUND("没有找到"),
    DID_NOT_HEAR("没听清，再说一次"),
    /** 网络失败、服务报错或超时。 */
    FAILED("网络好像断了"),
    /** 超过 6 步。 */
    STEP_LIMIT("先做到这里"),
    /** 用户点了停止（已完成的动画保留）。 */
    STOPPED(null);

    val isTerminal: Boolean get() = this == DONE || this == NOT_FOUND || this == DID_NOT_HEAR || this == FAILED || this == STEP_LIMIT || this == STOPPED

    companion object {
        fun forTool(t: AgentToolName): AgentPhase = when (t) {
            AgentToolName.SEARCH_NOTES -> SEARCHING
            AgentToolName.READ_NOTES, AgentToolName.READ_IMAGE -> READING
            AgentToolName.CLASSIFY_NOTES -> ORGANIZING
            AgentToolName.FOCUS_STAR, AgentToolName.GATHER, AgentToolName.HIGHLIGHT, AgentToolName.RESTORE,
            AgentToolName.SET_LAYOUT, AgentToolName.OPEN_CARD -> MOVING
            AgentToolName.SET_TAGS -> TAGGING
            AgentToolName.CREATE_NOTE_FROM, AgentToolName.CREATE_CANVAS, AgentToolName.CANVAS_ADD, AgentToolName.CANVAS_CONNECT,
            AgentToolName.RENAME_CANVAS -> WRITING
            AgentToolName.READ_CANVAS -> READING
            AgentToolName.CANVAS_FOCUS -> MOVING
            AgentToolName.CANVAS_ORGANIZE -> ORGANIZING
        }
    }
}

sealed class AgentOutcome {
    /** 正常完成；`toward` 是完成时引路光要「送」过去的方向（聚焦的星、聚拢的星），可空。 */
    data class Completed(val toward: List<String>) : AgentOutcome()
    data object NotFound : AgentOutcome()
    data object DidNotHear : AgentOutcome()
    data class Failed(val error: AgentError) : AgentOutcome()
    data object StepLimit : AgentOutcome()
    data object Stopped : AgentOutcome()

    val phase: AgentPhase
        get() = when (this) {
            is Completed -> AgentPhase.DONE
            NotFound -> AgentPhase.NOT_FOUND
            DidNotHear -> AgentPhase.DID_NOT_HEAR
            is Failed -> AgentPhase.FAILED
            StepLimit -> AgentPhase.STEP_LIMIT
            Stopped -> AgentPhase.STOPPED
        }
}

sealed class AgentEvent {
    data class Phase(val phase: AgentPhase) : AgentEvent()
    /** 麦克风音量 0–1（给引路光呼吸），每块音频一次（App 采集约 100 ms 一块）。 */
    data class AudioLevel(val level: Double) : AgentEvent()
    /** 自动结束模式下，静音进入收尾预告阶段（0–1；继续说话或切阶段会归零）。 */
    data class ListeningSettle(val progress: Float) : AgentEvent()
    /** 本地拦截到语音取消口令（不送大模型，紧随 `Phase(STOPPED)` + `Finished(Stopped)`）。 */
    data object VoiceCancelled : AgentEvent()
    /** 搜索开始：这些星将被逐篇判断（光波开始循环）。 */
    data class SearchStarted(val candidates: List<String>) : AgentEvent()
    /**
     * 一篇的相关度出来了：`levels` 是到目前为止所有已回来结果的亮度（按目前的最大值相对映射），
     * 星图据此让星一颗颗亮起；不相关的不在其中。
     */
    data class Relevance(val path: String, val score: Double, val levels: List<HighlightItem>) : AgentEvent()
    /** 全部回来，光波停下。随后才调 `highlight` 定稿。 */
    data class SearchFinished(val scores: List<ScoredNote>) : AgentEvent()
    /** read_notes 读到了这些笔记：被读的星轻轻亮一下。 */
    data class Reading(val paths: List<String>) : AgentEvent()
    /** 开始执行一个工具（调试 / 剧本模式 / 日志用；界面靠 [Phase] 就够）。 */
    data class ToolStarted(val tool: AgentToolName) : AgentEvent()
    /** 一次性的小提示，例如「有几篇没能改」。 */
    data class Notice(val text: String) : AgentEvent()
    /** 星夜回响：与过去笔记对话或反思时的简短温和回应，界面以浮卡呈现。 */
    data class Reflection(val text: String) : AgentEvent()
    data class Finished(val outcome: AgentOutcome) : AgentEvent()
    /** 语音按钮是否在忙（听 / 识别 / AI 运行中）：面板上「语音」变成「停止」。由 [VoiceAgentRunner] 发出。 */
    data class Busy(val busy: Boolean) : AgentEvent()
    /** 新的一次请求开始（编号同 [TagChange.request]）：星图可据此收起上一次请求的「撤销」按钮。 */
    data class RequestStarted(val request: Int) : AgentEvent()
}

/**
 * 多订阅者的事件流。每个订阅者一条带缓冲的通道，**调用 [stream] 时就登记**（不是开始收集时），
 * 所以先订阅、后开跑也不会漏事件；订阅之前的事件不补发。缓冲满了丢最旧的（不阻塞发送方）。
 * [emit] 不挂起，任何线程都能调用。
 */
class AgentEventHub {
    private val subscribers = ConcurrentHashMap<Long, Channel<AgentEvent>>()
    private val ids = AtomicLong()

    fun stream(): Flow<AgentEvent> {
        val id = ids.incrementAndGet()
        val channel = Channel<AgentEvent>(256, BufferOverflow.DROP_OLDEST)
        subscribers[id] = channel
        return channel.consumeAsFlow().onCompletion { subscribers.remove(id) }
    }

    fun emit(event: AgentEvent) {
        for (c in subscribers.values) c.trySend(event)
    }
}
