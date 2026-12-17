package com.fuan.notes.ui.canvas

import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import com.fuan.notes.app.DebugProps
import com.fuan.notes.core.ai.AgentEvent
import com.fuan.notes.core.ai.AgentOutcome
import com.fuan.notes.core.ai.AgentPhase
import com.fuan.notes.ui.common.GuideClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** 正文开头的「# 标题」已在面板标题里显示，不重复（同星图预览卡）。 */
internal fun stripTitle(text: String): String {
    val lines = text.lines().toMutableList()
    if (lines.firstOrNull()?.startsWith("# ") == true) {
        lines.removeAt(0)
        while (lines.firstOrNull()?.isBlank() == true) lines.removeAt(0)
    }
    return lines.joinToString("\n")
}

/** 同一个值只跑一次（切走再回来不重跑）。 */
private object CanvasAutomationMemo {
    var lastSay: String? = null
}

/**
 * 画布 AI 的调试开关（仅 Debuggable 构建生效；模拟器上不能说话，用它走真机同一条路截图自查；都缺省关闭）：
 * - `debug.fuan.canvas.say "分一下类@5|#undo@3"`：画布打开后第 5 秒让真的 AI 跑这句话（要 AI 服务配齐）；多句用 `|` 隔开，
 *   秒数是等上一句跑完后再等多久；`#undo` 按一次底栏的「撤销」。同一个值只跑一次。
 * - `debug.fuan.canvas.select "id,id"`：配合 say，先选中这些对象（多个时进选择模式）作为 AI 的范围。
 * - `debug.fuan.canvas.guide hold|states`：引路光一直停在「听」（验证它不挡点按、平移缩放）/ 循环播放全部阶段（截图）。每秒读一次。
 * - `debug.fuan.canvas.reduce 1`：按「减弱动态效果」处理。
 */
@Composable
internal fun CanvasAiAutomation(state: CanvasState, ai: CanvasAiController) {
    val context = LocalContext.current
    if (!DebugProps.isDebuggable(context)) return
    LaunchedEffect(ai) {
        val (say, select, reduce) = withContext(Dispatchers.IO) {
            Triple(
                DebugProps.get(context, "debug.fuan.canvas.say"),
                DebugProps.get(context, "debug.fuan.canvas.select"),
                DebugProps.get(context, "debug.fuan.canvas.reduce"),
            )
        }
        if (reduce == "1") ai.reduceMotion = true
        if (say.isEmpty() || say == CanvasAutomationMemo.lastSay) return@LaunchedEffect
        CanvasAutomationMemo.lastSay = say
        val ids = select.split(',').map { it.trim() }.filter { it.isNotEmpty() && state.doc.node(it) != null }
        if (ids.size == 1) state.selection = CanvasSelection.Node(ids[0])
        if (ids.size > 1) {
            state.toggleSelecting()
            for (id in ids) state.tap(id)
        }
        val steps = say.split('|')
        fun label(step: String): String = step.substringBeforeLast('@').trim()
        for ((i, step) in steps.withIndex()) {
            val at = step.lastIndexOf('@')
            val text = if (at > 0) step.substring(0, at) else step
            val secs = if (at > 0) step.substring(at + 1).toDoubleOrNull() ?: 3.0 else 3.0
            // `#create` / `#cancel`：等新笔记的预览卡出现，再按「创建」/「取消」（C4，AI 还在运行，不等它跑完）
            if (text.trim() == "#create" || text.trim() == "#cancel") {
                for (k in 0 until 900) { if (ai.confirmRequest != null) break; delay(200) }
                delay(((if (at > 0) secs else 1.0) * 1000).toLong())
                Log.i("FuanCanvasAI", "自动化：${text.trim()}")
                ai.answerConfirm(text.trim() == "#create")
                while (ai.isBusy) delay(200)
                delay(600L)
                continue
            }
            delay((secs * 1000).toLong())
            if (text.trim() == "#undo") {
                Log.i("FuanCanvasAI", "自动化：撤销")
                state.undo()
                continue
            }
            Log.i("FuanCanvasAI", "自动化：说一句（${text.length} 字）")
            val job = ai.run(text) ?: break
            // 下一步是回预览卡：AI 正卡在等它，不能在这里等 AI 跑完
            if (label(steps.getOrNull(i + 1) ?: "") in listOf("#create", "#cancel")) continue
            job.join()
            while (ai.isBusy) delay(100)
        }
    }
    LaunchedEffect(ai) {
        var mode = ""
        var cycle = 0
        val phases = listOf(AgentPhase.LISTENING, AgentPhase.UNDERSTANDING, AgentPhase.SEARCHING, AgentPhase.READING, AgentPhase.ORGANIZING, AgentPhase.MOVING, AgentPhase.WRITING, AgentPhase.DONE)
        while (isActive) {
            val next = withContext(Dispatchers.IO) { DebugProps.get(context, "debug.fuan.canvas.guide") }
            if (next != mode) { mode = next; cycle = 0 }
            val now = GuideClock.now()
            when (mode) {
                "hold" -> if (ai.machine.phase != AgentPhase.LISTENING || !ai.machine.isVisible) ai.machine.handle(AgentEvent.Phase(AgentPhase.LISTENING), now)
                "states" -> {
                    val p = phases[(cycle / 3) % phases.size]
                    if (cycle % 3 == 0) {
                        ai.machine.handle(AgentEvent.Phase(p), now)
                        if (p == AgentPhase.DONE) ai.machine.handle(AgentEvent.Finished(AgentOutcome.Completed(emptyList())), now)
                    }
                    cycle++
                }
            }
            delay(1000)
        }
    }
}
