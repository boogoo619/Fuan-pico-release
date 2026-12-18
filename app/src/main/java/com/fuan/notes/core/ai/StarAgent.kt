package com.fuan.notes.core.ai

import com.fuan.notes.core.vault.VaultIndex
import com.fuan.notes.core.vault.VaultPaths
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AgentTuning(
    val maxSteps: Int = 6,
    val stepCounting: StepCounting = StepCounting.ROUNDS,
    val autoFocus: AutoFocusPolicy = AutoFocusPolicy.AT_END,
    val maxGather: Int = 30,
    val relevance: RelevanceTuning = RelevanceTuning.STANDARD,
    /** 保留的对话历史条数上限（跨请求，用于「接着说」；退出星图清空）。 */
    val historyLimit: Int = 60,
) {
    /** 回合计数模式：ROUNDS 按模型回合数步进（并行的多次工具调用算一步），CALLS 按单个工具调用计数。 */
    enum class StepCounting { ROUNDS, CALLS }

    /**
     * 搜索后自动聚焦策略：AT_END 在本轮请求结束时按规则 focus（之后若已聚拢 / 聚焦 / 开卡则不飞），
     * IMMEDIATELY 搜索点亮后立即按规则 focus，NEVER 交给大模型自己调 focus_star。
     */
    enum class AutoFocusPolicy { AT_END, IMMEDIATELY, NEVER }

    companion object {
        val STANDARD = AgentTuning()
    }
}

/**
 * 星图 AI 的运行循环：OpenAI 兼容函数调用，最多 6 步（回合），可随时停止（visionOS `StarAgent`）。
 * 一个星图会话一个实例；对话历史跨请求保留（「接着说给每堆打上标签」要用到上一轮的分组），[reset] 在退出星图时清空。
 *
 * 取消的做法：每次请求在 [scope] 里起一个协程；[stop] 取消它。执行体自己接住取消、给每个 tool_call_id 补回复、
 * 发「停止」事件，再把结果放进一个 [CompletableDeferred]，所以等待方拿到的是结果，不是取消异常。
 * 「看」类动效、预览卡用 [awaitCancellable] 等：停止时不等不配合的实现。
 */
class StarAgent(
    private val model: ChatModel,
    private val judge: NoteJudge,
    private val actions: StarMapActions,
    index: VaultIndex,
    private val tuning: AgentTuning = AgentTuning.STANDARD,
    val events: AgentEventHub = AgentEventHub(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val nowMillis: () -> Long = System::currentTimeMillis,
) : VoiceAgent {
    private val lock = Any()
    @Volatile private var index: VaultIndex = index
    private var history: List<JObject> = emptyList()
    private var current: Pair<Job, CompletableDeferred<AgentRunResult>>? = null
    private var runId = 0
    /** 读类工具与聚拢的结果编号（S1、R1、C1、G1…），跨请求保留，退出星图清空。 */
    private val book = ResultBook()

    fun updateIndex(index: VaultIndex) { this.index = index }

    /** 是否正在运行（面板上「语音」变成「停止」）。 */
    val isRunning: Boolean get() = synchronized(lock) { current != null }

    /** 测试用：跨请求保留的对话。 */
    val transcript: List<JObject> get() = synchronized(lock) { history }

    /**
     * 运行一次请求。运行中又来一次：先停止当前的，再开始新的。
     * 调用方被取消（例如语音按钮在识别完的瞬间被按了停止）时这次运行一并停下，等它收好尾再把取消抛出去。
     */
    override suspend fun run(utterance: String): AgentOutcome =
        run(utterance, excludeOnboarding = false)

    override suspend fun run(utterance: String, excludeOnboarding: Boolean): AgentOutcome =
        runInternal(utterance, excludeOnboarding, allowedTools = null, trace = null)

    /** 在技能白名单沙箱下运行（记录逐步 Trace 并对未授权工具进行二次硬拦截）。 */
    suspend fun runWithSkill(
        utterance: String,
        allowedTools: Set<AgentToolName>?,
        trace: SkillTraceCollector?,
        excludeOnboarding: Boolean = true,
    ): AgentOutcome = runInternal(utterance, excludeOnboarding, allowedTools, trace)

    private suspend fun runInternal(
        utterance: String,
        excludeOnboarding: Boolean,
        allowedTools: Set<AgentToolName>?,
        trace: SkillTraceCollector?,
    ): AgentOutcome {
        stopAndWait()
        val text = utterance.trim()
        if (text.isEmpty()) {
            events.emit(AgentEvent.Phase(AgentPhase.DID_NOT_HEAR))
            events.emit(AgentEvent.Finished(AgentOutcome.DidNotHear))
            return AgentOutcome.DidNotHear
        }
        val holder = CompletableDeferred<AgentRunResult>()
        val id: Int
        val hist: List<JObject>
        synchronized(lock) {
            id = ++runId
            hist = history
        }
        val run = AgentRun(
            model = model,
            judge = judge,
            actions = actions,
            index = index,
            tuning = tuning,
            events = events,
            book = book,
            request = id,
            opScope = scope,
            nowMillis = nowMillis,
            excludeOnboarding = excludeOnboarding,
            allowedTools = allowedTools,
            trace = trace,
        )
        // ATOMIC：即使还没开始就被停止，执行体也会进去、接住取消、给出「停止」的结果。
        val job = scope.launch(start = CoroutineStart.ATOMIC) {
            // 执行体自己接住取消与星图实现抛出的异常；这里再兜一层，免得异常漏到作用域外让应用崩溃
            val r = try {
                run.execute(text, hist)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                events.emit(AgentEvent.Phase(AgentPhase.FAILED))
                events.emit(AgentEvent.Finished(AgentOutcome.Failed(AgentError.Transport("星图"))))
                AgentRunResult(AgentOutcome.Failed(AgentError.Transport("星图")), emptyList())
            }
            holder.complete(r)
        }
        job.invokeOnCompletion { holder.complete(AgentRunResult(AgentOutcome.Stopped, emptyList())) }
        synchronized(lock) { current = job to holder }
        val result = try {
            holder.await()
        } catch (e: CancellationException) {
            job.cancel()
            val r = withContext(NonCancellable) { holder.await() }
            finishRun(id, r)
            throw e
        }
        finishRun(id, result)
        return result.outcome
    }

    private fun finishRun(id: Int, r: AgentRunResult) = synchronized(lock) {
        // 停止后 current 可能已被下一次请求替换；只有自己这次才收尾。
        if (runId == id) current = null
        history = trimmed(history + r.newMessages, tuning.historyLimit)
    }

    /** 停止（已完成的动画保留，未确认的预览卡丢弃）。 */
    override fun stop() {
        synchronized(lock) { current }?.first?.cancel()
    }

    private suspend fun stopAndWait() {
        val c = synchronized(lock) { current } ?: return
        c.first.cancel()
        withContext(NonCancellable) { c.second.await() }
        synchronized(lock) { if (current === c) current = null }
    }

    /** 退出星图：中断请求、清空对话与结果编号。 */
    override suspend fun reset() {
        stopAndWait()
        synchronized(lock) { history = emptyList() }
        book.reset()
    }

    companion object {
        /** 只在用户消息处截断，保证 tool_calls 与回复成对。 */
        fun trimmed(messages: List<JObject>, limit: Int): List<JObject> {
            if (messages.size <= limit) return messages
            var start = messages.size - limit
            while (start < messages.size && messages[start]["role"].str != "user") start++
            return messages.subList(start, messages.size).toList()
        }
    }
}

internal class AgentRunResult(val outcome: AgentOutcome, val newMessages: List<JObject>)

/** 一次请求的执行。 */
internal class AgentRun(
    private val model: ChatModel,
    private val judge: NoteJudge,
    private val actions: StarMapActions,
    private val index: VaultIndex,
    private val tuning: AgentTuning,
    private val events: AgentEventHub,
    private val book: ResultBook,
    /** 第几次请求（[TagChange.request]：同一次请求的标签改动一起撤销）。 */
    private val request: Int,
    /** 动效、预览卡在这里跑（停止时不等它们）。 */
    private val opScope: CoroutineScope,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val excludeOnboarding: Boolean = false,
    private val allowedTools: Set<AgentToolName>? = null,
    private val trace: SkillTraceCollector? = null,
) {
    /** 本次请求的可变状态。 */
    class State {
        val messages = mutableListOf<JObject>()
        var steps = 0
        var searched = false
        var anyFound = false
        /** 最近一次搜索的自动 focus 候选（AT_END 用）。 */
        var pendingFocus: String? = null
        var toward: List<String> = emptyList()
        var lookOps = 0
        /** 本次请求里搜索判断过的笔记，及按规则可以飞到面前的那篇（大模型自己调 focus_star 时也按规则把关）。 */
        val searchedPaths = mutableSetOf<String>()
        var ruleFocus: String? = null
        /** 用户明确点名的笔记：对它们的 open_card / focus_star 直接执行，不受「本次搜索结果的自动飞行」阈值限制。 */
        var named: Set<String> = emptySet()
    }

    /** 画布工具（C3）：本次请求新建的画布、请求开始时的星图现状都记在它里面。 */
    private val canvas = StarCanvasTools(actions, index, events, book, tuning.relevance, request)
    private val reads = AgentReads(index, judge, tuning, events, book, nowMillis, excludeOnboarding)

    private suspend fun <T> look(op: suspend () -> T): T = awaitCancellable(opScope, op)

    private fun finish(st: State, o: AgentOutcome): AgentRunResult {
        events.emit(AgentEvent.Phase(o.phase))
        events.emit(AgentEvent.Finished(o))
        return AgentRunResult(o, st.messages.toList())
    }

    private suspend fun active(): Boolean = currentCoroutineContext().isActive

    suspend fun execute(utterance: String, history: List<JObject>): AgentRunResult {
        val st = State()
        events.emit(AgentEvent.RequestStarted(request))
        try {
            val snapshot = actions.snapshot()
            st.named = namedNotes(utterance, snapshot, index)
            canvas.snapshot = snapshot
            st.messages += jobj("role" to "user", "content" to AgentPrompt.userMessage(utterance, snapshot, index))
        } catch (e: CancellationException) {
            return finish(st, AgentOutcome.Stopped)
        } catch (e: Exception) {
            return finish(st, AgentOutcome.Failed(actionError(e)))
        }
        val tools = AgentToolSchemas.forStarMap(allowedTools)
        val system = jobj("role" to "system", "content" to AgentPrompt.system(index, tuning.relevance))

        while (true) {
            if (!active()) return finish(st, AgentOutcome.Stopped)
            events.emit(AgentEvent.Phase(AgentPhase.UNDERSTANDING))
            val turn = try {
                model.complete(listOf(system) + history + st.messages, tools)
            } catch (e: CancellationException) {
                return finish(st, AgentOutcome.Stopped)
            } catch (e: Exception) {
                if (!active()) return finish(st, AgentOutcome.Stopped)
                return finish(st, AgentOutcome.Failed(e as? AgentError ?: AgentError.Transport("其他")))
            }
            if (!active()) return finish(st, AgentOutcome.Stopped)
            st.messages += turn.raw

            if (turn.toolCalls.isEmpty()) {
                val reply = turn.content?.trim().orEmpty()
                val nonReflection = isNonReflectionReply(reply)
                if (st.steps == 0) {
                    if (nonReflection) return finish(st, AgentOutcome.DidNotHear)
                    events.emit(AgentEvent.Reflection(reply))
                    return finish(st, AgentOutcome.Completed(st.toward))
                }
                val pending = st.pendingFocus
                if (pending != null && tuning.autoFocus == AgentTuning.AutoFocusPolicy.AT_END) {
                    events.emit(AgentEvent.Phase(AgentPhase.MOVING))
                    try {
                        look { actions.focusStar(pending) }
                    } catch (e: CancellationException) {
                        return finish(st, AgentOutcome.Stopped)
                    } catch (e: Exception) {
                        return finish(st, AgentOutcome.Failed(actionError(e)))
                    }
                    st.toward = listOf(pending)
                }
                if (st.searched && !st.anyFound && st.lookOps == 0) return finish(st, AgentOutcome.NotFound)
                if (!nonReflection) events.emit(AgentEvent.Reflection(reply))
                return finish(st, AgentOutcome.Completed(st.toward))
            }

            val cost = if (tuning.stepCounting == AgentTuning.StepCounting.ROUNDS) 1 else turn.toolCalls.size
            if (st.steps + cost > tuning.maxSteps) {
                for (c in turn.toolCalls) st.messages += toolReply(c.id, jobj("error" to "已达到步数上限，未执行"))
                return finish(st, AgentOutcome.StepLimit)
            }
            st.steps += cost

            val replies = LinkedHashMap<String, JObject>()
            var stopped = false
            var crashed: Exception? = null
            try {
                executeRound(turn.toolCalls, st, replies)
            } catch (e: CancellationException) {
                stopped = true
            } catch (e: Exception) {
                // 星图的实现抛了异常（不该发生）：按出错收尾，已执行的看类操作保留
                crashed = e
            }
            // 每个 tool_call_id 都要有回复（包括被停止的），否则下一次请求会被服务拒绝。
            for (c in turn.toolCalls) st.messages += toolReply(c.id, replies[c.id] ?: jobj("error" to "已停止，未执行"))
            if (stopped || !active()) return finish(st, AgentOutcome.Stopped)
            crashed?.let { return finish(st, AgentOutcome.Failed(actionError(it))) }
            replies.values.firstNotNullOfOrNull(::fatal)?.let { return finish(st, AgentOutcome.Failed(it)) }
        }
    }

    // —— 一轮 ——

    private fun isAllowed(name: AgentToolName): Boolean =
        name in AgentToolName.starMap && (allowedTools == null || name in allowedTools)

    /** 读类连续的一段并行执行；看类、写类按调用顺序逐个执行。结果写进 [replies]（被停止时已完成的留着）。 */
    private suspend fun executeRound(calls: List<LlmToolCall>, st: State, replies: MutableMap<String, JObject>) {
        var i = 0
        while (i < calls.size) {
            if (!active()) return
            val name = AgentToolName.of(calls[i].name)
            if (name != null && !isAllowed(name)) {
                val msg = "技能白名单未授权工具：${calls[i].name}"
                trace?.recordBlocked(calls[i].name, msg)
                replies[calls[i].id] = jobj("error" to msg)
                i++
                continue
            }
            if (name?.kind == AgentToolKind.READ) {
                val batch = mutableListOf<Pair<LlmToolCall, AgentToolName>>()
                while (i < calls.size) {
                    val n = AgentToolName.of(calls[i].name)
                    if (n?.kind != AgentToolKind.READ || !isAllowed(n)) break
                    batch += calls[i] to n
                    i++
                }
                executeReads(batch, st, replies)
                continue
            }
            val call = calls[i]
            i++
            if (name == null) {
                trace?.recordBlocked(call.name, "未知或不支持的工具：${call.name}")
                replies[call.id] = jobj("error" to "没有这个工具：${call.name}")
                continue
            }
            val args = parseArgs(call)
            if (args == null) {
                replies[call.id] = jobj("error" to "参数不是合法的 JSON 对象")
                continue
            }
            events.emit(AgentEvent.ToolStarted(name))
            events.emit(AgentEvent.Phase(AgentPhase.forTool(name)))
            val t0 = nowMillis()
            val reply = if (name.kind == AgentToolKind.LOOK) executeLook(name, args, st) else executeWrite(name, args, st)
            trace?.recordStep(
                toolName = name.raw,
                summary = summarizeStarTool(name, reply),
                durationMs = nowMillis() - t0,
                error = reply["error"].str,
            )
            replies[call.id] = reply
        }
    }

    private fun summarizeStarTool(name: AgentToolName, reply: JObject): String {
        reply["error"].str?.let { return "失败：$it" }
        return when (name) {
            AgentToolName.SEARCH_NOTES -> "搜索匹配 ${reply["results"].list?.size ?: 0} 篇"
            AgentToolName.READ_NOTES -> "读取 ${reply["notes"].list?.size ?: 0} 篇笔记"
            AgentToolName.CLASSIFY_NOTES -> "归类 ${reply["items"].list?.size ?: 0} 篇"
            AgentToolName.GATHER -> "聚拢 ${reply["groups"].list?.size ?: 0} 组星团"
            AgentToolName.SET_TAGS -> "更新 ${reply["changed"].list?.size ?: 0} 篇标签"
            AgentToolName.CREATE_NOTE_FROM -> "合成新笔记 ${reply["path"].str ?: ""}".trim()
            AgentToolName.CREATE_CANVAS -> "创建画布 ${reply["path"].str ?: ""}".trim()
            else -> SpatialSkillSandbox.describeTool(name.raw).label
        }
    }

    private fun parseArgs(call: LlmToolCall): JObject? = AiJson.parseOrNull(call.arguments.ifEmpty { "{}" }).obj

    // —— 读 ——

    private sealed class ReadOutput {
        class Search(val id: String, val reply: JObject, val scores: List<ScoredNote>) : ReadOutput()
        class Other(val id: String, val reply: JObject) : ReadOutput()
    }

    private suspend fun executeReads(batch: List<Pair<LlmToolCall, AgentToolName>>, st: State, replies: MutableMap<String, JObject>) {
        val parsed = mutableListOf<Triple<String, AgentToolName, JObject>>()
        for ((call, name) in batch) {
            val args = parseArgs(call)
            if (args != null) {
                parsed += Triple(call.id, name, args)
                events.emit(AgentEvent.ToolStarted(name))
            } else {
                replies[call.id] = jobj("error" to "参数不是合法的 JSON 对象")
            }
        }
        // 同一批里有搜索就显示「正在搜索」，否则按第一个工具。
        parsed.firstOrNull()?.let { first ->
            val phase = if (parsed.any { it.second == AgentToolName.SEARCH_NOTES }) AgentPhase.SEARCHING else AgentPhase.forTool(first.second)
            events.emit(AgentEvent.Phase(phase))
        }
        val collector = SearchCollector(tuning.relevance, events)
        val canvases = canvas.canvasPaths()
        val outputs = coroutineScope {
            parsed.map { (id, name, args) ->
                async {
                    val t0 = nowMillis()
                    val out = when (name) {
                        AgentToolName.SEARCH_NOTES -> search(args, collector).let { (reply, scores) -> ReadOutput.Search(id, reply, scores) }
                        AgentToolName.READ_NOTES -> ReadOutput.Other(id, readNotes(args))
                        AgentToolName.READ_CANVAS -> ReadOutput.Other(id, canvas.readCanvas(args, canvases))
                        AgentToolName.CLASSIFY_NOTES -> ReadOutput.Other(id, classify(args))
                        AgentToolName.READ_IMAGE -> ReadOutput.Other(id, jobj("error" to "星图里不能用这个工具"))
                        else -> ReadOutput.Other(id, jobj("error" to "不是读类工具"))
                    }
                    val reply = when (out) {
                        is ReadOutput.Search -> out.reply
                        is ReadOutput.Other -> out.reply
                    }
                    trace?.recordStep(
                        toolName = name.raw,
                        summary = summarizeStarTool(name, reply),
                        durationMs = nowMillis() - t0,
                        error = reply["error"].str,
                    )
                    out
                }
            }.awaitAll()
        }
        val searchLists = mutableListOf<List<ScoredNote>>()
        for (o in outputs) when (o) {
            is ReadOutput.Search -> {
                replies[o.id] = o.reply
                if (!o.reply.containsKey("_fatal")) searchLists += o.scores
            }
            is ReadOutput.Other -> replies[o.id] = o.reply
        }
        if (searchLists.isEmpty() || !active()) return
        st.searched = true
        val merged = RelevanceMapping.mergeMax(searchLists)
        st.searchedPaths += merged.map { it.path }
        st.ruleFocus = RelevanceMapping.autoFocus(merged, tuning.relevance)
        events.emit(AgentEvent.SearchFinished(merged))
        val levels = RelevanceMapping.levels(merged, tuning.relevance)
        if (levels.isEmpty()) {
            st.pendingFocus = null
            return
        }
        st.anyFound = true
        look { actions.highlight(levels) }
        val focus = if (tuning.autoFocus == AgentTuning.AutoFocusPolicy.NEVER) null else RelevanceMapping.autoFocus(merged, tuning.relevance)
        if (focus != null && tuning.autoFocus == AgentTuning.AutoFocusPolicy.IMMEDIATELY && active()) {
            events.emit(AgentEvent.Phase(AgentPhase.MOVING))
            look { actions.focusStar(focus) }
            st.toward = listOf(focus)
            st.pendingFocus = null
        } else {
            st.pendingFocus = focus
        }
    }

    private suspend fun search(args: JObject, collector: SearchCollector) = reads.search(args, collector)
    private fun readNotes(args: JObject) = reads.readNotes(args)

    private suspend fun classify(args: JObject): JObject {
        // 分堆线固定用调参常量（0.5），不让大模型改（实测它会自己传 0.7，把边缘的笔记挡在外面）。
        val ref = reads.referencedPaths(args, tuning.relevance.groupMin)
        if (ref.found.isEmpty()) return jobj("error" to "没有要归类的笔记", "unknown_result_ids" to ref.badRefs)
        val cats = (args["categories"].strings ?: emptyList()).map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
        if (cats.isEmpty()) return jobj("error" to "categories 不能为空")
        if (JudgeTuning.OTHER_CATEGORY !in cats) cats += JudgeTuning.OTHER_CATEGORY
        val inputs = ref.found.mapNotNull { p -> index.notes[p]?.let { p to JudgeInput(it) } }
        val (choices, fatal) = reads.classifyInputs(inputs, cats)
        if (fatal != null) return fatal
        val classified = ref.found.mapNotNull { p -> choices[p]?.let { ClassifiedNote(p, it.category, it.confidence) } }
        val items = classified.map { c ->
            jobj("path" to c.path, "title" to VaultPaths.title(c.path), "category" to c.category, "confidence" to Math.round(c.confidence * 100) / 100.0)
        }
        val resultId = book.add(ResultBook.Entry.Classify(ClassifyResult(cats.toList(), classified)))
        val out = linkedMapOf<String, Any?>("result_id" to resultId, "items" to items)
        if (ref.missing.isNotEmpty()) out["not_found"] = ref.missing
        if (ref.badRefs.isNotEmpty()) out["unknown_result_ids"] = ref.badRefs
        return out
    }

    // —— 看 ——

    private suspend fun runLook(st: State, op: suspend () -> Unit): JObject {
        look(op)
        st.lookOps++
        return jobj("ok" to true)
    }

    private suspend fun executeLook(name: AgentToolName, args: JObject, st: State): JObject {
        when (name) {
            AgentToolName.HIGHLIGHT -> {
                val items = mutableListOf<HighlightItem>()
                val missing = mutableListOf<String>()
                for (item in args["items"].list ?: emptyList()) {
                    val raw = item["path"].str ?: continue
                    val p = NotePathResolver.resolve(raw, index)
                    if (p != null) items += HighlightItem(p, (item["level"].num ?: 1.0).coerceIn(0.0, 1.0)) else missing += raw
                }
                if (items.isEmpty()) return jobj("error" to "没有可点亮的笔记", "not_found" to missing)
                st.pendingFocus = null
                return runLook(st) { actions.highlight(items) }
            }
            AgentToolName.FOCUS_STAR -> {
                val p = args["path"].str?.let { NotePathResolver.resolve(it, index) } ?: return jobj("error" to "找不到这篇笔记")
                // 搜索结果飞不飞到面前由规则定（第 5 节），大模型不能绕过；用户点名的不受这道关。
                if (p in st.searchedPaths && p !in st.named) {
                    if (tuning.autoFocus != AgentTuning.AutoFocusPolicy.NEVER && p != st.ruleFocus) {
                        return jobj("skipped" to true, "note" to "这篇相关度不够领先，按规则只点亮、不飞到面前")
                    }
                    if (p == st.ruleFocus && (tuning.autoFocus == AgentTuning.AutoFocusPolicy.IMMEDIATELY || p == st.pendingFocus)) {
                        return jobj("skipped" to true, "note" to "应用会自动让它飞到面前，不必调用")
                    }
                }
                st.pendingFocus = null
                st.toward = listOf(p)
                return runLook(st) { actions.focusStar(p) }
            }
            AgentToolName.GATHER -> {
                val groups = mutableListOf<StarGroup>()
                val used = mutableSetOf<String>()
                // 引用归类结果：每个类一堆（按归类时的类名顺序），归「其他」的不进任何一堆、也不单独成堆。
                args["from_result"].str?.let { ref ->
                    val e = book.get(ref) as? ResultBook.Entry.Classify ?: return jobj("error" to "没有这个归类结果编号：$ref")
                    for (cat in e.result.categories) {
                        if (cat == JudgeTuning.OTHER_CATEGORY) continue
                        val paths = e.result.items.filter { it.category == cat }.map { it.path }
                            .filter { used.size < tuning.maxGather && used.add(it) }
                        if (paths.isNotEmpty()) groups += StarGroup(cat, paths)
                    }
                }
                for (g in args["groups"].list ?: emptyList()) {
                    val label = g["label"].str ?: ""
                    val paths = NotePathResolver.resolveAll(g["paths"].strings ?: emptyList(), index).first
                        .filter { used.size < tuning.maxGather && used.add(it) }
                    if (paths.isNotEmpty()) groups += StarGroup(label, paths)
                }
                if (groups.isEmpty()) return jobj("error" to "没有可聚拢的笔记")
                st.pendingFocus = null
                st.toward = groups.flatMap { it.paths }
                runLook(st) { actions.gather(groups) }
                val resultId = book.add(ResultBook.Entry.Gather(groups.toList()))
                return jobj(
                    "ok" to true, "result_id" to resultId,
                    "groups" to groups.map { g -> jobj("label" to g.label, "titles" to g.paths.map(VaultPaths::title)) },
                )
            }
            AgentToolName.RESTORE -> {
                st.pendingFocus = null
                val rawPaths = args["paths"].strings ?: emptyList()
                val groupName = args["group"].str?.trim()?.ifEmpty { null }
                // 不带参数 = 整片还原（等同面板「还原」）
                if (rawPaths.isEmpty() && groupName == null) return runLook(st) { actions.restore(StarRestoreScope.All) }
                // 带了参数：只放回面前的这些星；解析不出来时报错，不退回整片还原
                val snap = look { actions.snapshot() }
                val groups = mutableListOf<String>()
                if (groupName != null) {
                    val label = StarRestoreRules.matchGroup(groupName, snap.gathered.map { it.label })
                        ?: return jobj("error" to "面前没有叫「$groupName」的组", "groups" to snap.gathered.map { it.label })
                    groups += label
                }
                val (found, missing) = NotePathResolver.resolveAll(rawPaths, index)
                val wanted = StarRestoreRules.paths(found, groups, snap.gathered)
                if (wanted.none { it in snap.front }) {
                    val out = linkedMapOf<String, Any?>("error" to "这些星不在面前，没有要放回的", "groups" to snap.gathered.map { it.label })
                    if (missing.isNotEmpty()) out["not_found"] = missing
                    return out
                }
                val scope = StarRestoreScope.Some(found.filter { it in snap.front }, groups)
                val reply = LinkedHashMap(runLook(st) { actions.restore(scope) })
                if (missing.isNotEmpty()) reply["not_found"] = missing
                return reply
            }
            AgentToolName.SET_LAYOUT -> {
                val mode = StarLayoutMode.of(args["mode"].str) ?: return jobj("error" to "mode 只能是 folder / tag / time")
                return runLook(st) { actions.setLayout(mode) }
            }
            AgentToolName.OPEN_CARD -> {
                val p = args["path"].str?.let { NotePathResolver.resolve(it, index) } ?: return jobj("error" to "找不到这篇笔记")
                val size = CardSize.of(args["size"].str) ?: CardSize.CARD
                // 搜索结果的卡片同样按规则：要飞的那篇由应用飞过去并展开卡片，其余只点亮。
                if (p in st.searchedPaths && p !in st.named && tuning.autoFocus != AgentTuning.AutoFocusPolicy.NEVER) {
                    return jobj(
                        "skipped" to true,
                        "note" to if (p == st.ruleFocus) "应用会自动让它飞到面前并展开信息卡，不必调用" else "这篇相关度不够领先，按规则只点亮、不展开",
                    )
                }
                st.pendingFocus = null
                return runLook(st) { actions.openCard(p, size) }
            }
            else -> return jobj("error" to "不是看类工具")
        }
    }

    // —— 写 ——

    private suspend fun executeWrite(name: AgentToolName, args: JObject, st: State): JObject {
        when (name) {
            AgentToolName.SET_TAGS -> {
                val (explicit, missing) = NotePathResolver.resolveAll(args["paths"].strings ?: emptyList(), index)
                val paths = LinkedHashSet(explicit)
                // 引用聚拢 / 归类结果里的一堆：from_result + group。
                args["from_result"].str?.let { ref ->
                    val label = args["group"].str
                    paths += when (val e = book.get(ref)) {
                        is ResultBook.Entry.Gather -> e.groups.filter { label == null || it.label == label }.flatMap { it.paths }
                        is ResultBook.Entry.Classify -> e.result.items
                            .filter { it.category != JudgeTuning.OTHER_CATEGORY && (label == null || it.category == label) }.map { it.path }
                        is ResultBook.Entry.Search -> e.scores.filter { it.relevance >= tuning.relevance.threshold }.map { it.path }
                        is ResultBook.Entry.Read -> e.paths
                        is ResultBook.Entry.Canvas, null -> return jobj("error" to "没有这个结果编号：$ref")
                    }
                }
                val add = cleanTags(args["add"].strings ?: emptyList())
                val remove = cleanTags(args["remove"].strings ?: emptyList())
                if (paths.isEmpty() || (add.isEmpty() && remove.isEmpty())) return jobj("error" to "没有要改的笔记或标签")
                val change = TagChange(paths.toList(), add, remove, request)
                if (change.needsConfirmation) {
                    val ok = look { actions.confirm(WritePreview.Tags(change)) }
                    if (!ok) return jobj("cancelled" to true, "note" to "用户取消，没有改动")
                }
                if (!active()) return jobj("error" to "已停止，未写入")
                val result = actions.setTags(change)
                st.lookOps++
                if (result.skipped.isNotEmpty()) events.emit(AgentEvent.Notice("有几篇没能改"))
                val out = linkedMapOf<String, Any?>("changed" to result.changed)
                if (result.skipped.isNotEmpty()) out["skipped"] = result.skipped
                if (missing.isNotEmpty()) out["not_found"] = missing
                return out
            }
            AgentToolName.CREATE_NOTE_FROM -> {
                val (sources, missing) = NotePathResolver.resolveAll(args["sources"].strings ?: emptyList(), index)
                if (sources.isEmpty()) return jobj("error" to "找不到来源笔记", "not_found" to missing)
                val draft = NoteDraft.make(sources, args["title"].str ?: "未命名", args["content"].str ?: "", index)
                val ok = look { actions.confirm(WritePreview.NewNote(draft)) }
                if (!ok) return jobj("cancelled" to true, "note" to "用户取消，没有新建")
                if (!active()) return jobj("error" to "已停止，未写入")
                val path = actions.createNote(draft) ?: return jobj("error" to "写入失败")
                st.lookOps++
                st.toward = listOf(path)
                return jobj("path" to path)
            }
            AgentToolName.CREATE_CANVAS -> return canvas.createCanvas(args).also { if (!it.containsKey("error")) st.lookOps++ }
            AgentToolName.CANVAS_ADD, AgentToolName.CANVAS_CONNECT ->
                return canvas.editCanvas(name, args).also { if (!it.containsKey("error") && !it.containsKey("note")) st.lookOps++ }
            else -> return jobj("error" to "不是写类工具")
        }
    }

    companion object {
        private val PLAIN_ACKS = setOf("好", "好的", "完成", "已完成")

        internal fun isNonReflectionReply(reply: String): Boolean {
            if (reply.isEmpty()) return true
            val normalized = reply.trim().trimEnd('。', '！', '!', '.', ' ')
            if (normalized in PLAIN_ACKS) return true
            return "没听清" in reply || "听不懂" in reply
        }

        /** 星图实现抛出的异常 → 出错（「网络好像断了」那一档；不把异常文字带进事件）。 */
        internal fun actionError(e: Exception): AgentError = e as? AgentError ?: AgentError.Transport("星图")

        fun toolReply(id: String, content: JObject): JObject =
            jobj("role" to "tool", "tool_call_id" to id, "content" to AiJson.write(content - "_fatal"))

        /** 读类工具的网络失败要中止整次请求（「网络好像断了」），其余错误只回给大模型。 */
        fun fatal(reply: JObject): AgentError? = when (val s = reply["_fatal"].str) {
            null -> null
            "timeout" -> AgentError.Timeout
            else -> AgentError.Transport(s)
        }

        /** 用户点名的笔记：话里出现的标题（至少 2 个字），加上面前打开着的卡片与选中的星（用户说「这几张」「这颗」时指的就是它们）。 */
        fun namedNotes(utterance: String, snapshot: StarMapSnapshot, index: VaultIndex): Set<String> {
            val out = LinkedHashSet(snapshot.openCards)
            snapshot.selectedPath?.let(out::add)
            val text = utterance.lowercase()
            for ((path, note) in index.notes) if (note.title.codePointLength >= 2 && text.contains(note.title.lowercase())) out += path
            return out
        }

        fun cleanTags(tags: List<String>): List<String> {
            val out = LinkedHashSet<String>()
            for (t in tags) {
                val s = t.trim().trimStart('#').replace(" ", "-")
                if (s.isNotEmpty()) out += s
            }
            return out.toList()
        }
    }
}

/** 同一批里的搜索结果逐篇汇总，推送「这篇的相关度出来了」（光波跟着结果走）。 */
internal class SearchCollector(private val tuning: RelevanceTuning, private val events: AgentEventHub) {
    private val best = LinkedHashMap<String, Double>()

    fun add(s: ScoredNote) {
        val levels = synchronized(this) {
            best[s.path] = maxOf(best[s.path] ?: 0.0, s.relevance)
            RelevanceMapping.levels(best.map { ScoredNote(it.key, it.value) }, tuning)
        }
        events.emit(AgentEvent.Relevance(s.path, s.relevance, levels))
    }
}

internal data class ClassifiedNote(val path: String, val category: String, val confidence: Double)

internal data class ClassifyResult(
    /** 归类时的类名（含「其他」），gather 按这个顺序排堆。 */
    val categories: List<String>,
    val items: List<ClassifiedNote>,
)

/**
 * 「引用上一步结果」：读类工具与聚拢的结果按编号存起来，后面的 classify_notes / gather / set_tags 直接引用，
 * 大模型不必把几十个路径再写一遍（场景 ② 的耗时大头）。编号：S 搜索、R 读取、C 归类、G 聚拢、V 读画布。
 */
internal class ResultBook {
    sealed class Entry(val prefix: String) {
        class Search(val scores: List<ScoredNote>) : Entry("S")
        class Read(val paths: List<String>) : Entry("R")
        class Classify(val result: ClassifyResult) : Entry("C")
        class Gather(val groups: List<StarGroup>) : Entry("G")
        /** read_canvas 读过的画布（路径）。 */
        class Canvas(val path: String) : Entry("V")
    }

    private val counters = HashMap<String, Int>()
    private val entries = HashMap<String, Entry>()

    @Synchronized
    fun add(e: Entry): String {
        val n = (counters[e.prefix] ?: 0) + 1
        counters[e.prefix] = n
        val id = "${e.prefix}$n"
        entries[id] = e
        return id
    }

    @Synchronized
    fun get(id: String): Entry? = entries[id.trim().uppercase()]

    @Synchronized
    fun reset() {
        counters.clear()
        entries.clear()
    }
}
