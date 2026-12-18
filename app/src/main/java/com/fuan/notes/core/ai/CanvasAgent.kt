package com.fuan.notes.core.ai

import com.fuan.notes.core.canvas.CanvasDoc
import com.fuan.notes.core.canvas.CanvasItemKind
import com.fuan.notes.core.canvas.CanvasSizes
import com.fuan.notes.core.canvas.CanvasView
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

// 画布里的 AI（canvas-ai.md 第 2–5、7 节 C2；visionOS FuanCore `AI/CanvasAgent.swift`）：运行循环、工具执行、每次请求的上下文。
// 规则与星图相同（OpenAI 兼容函数调用、最多 6 步、读并行 / 看写逐个、可随时停止，见 [StarAgent]），
// 区别在工具集与「动的是当前画布」：所有改动经 [CanvasActions.write] 交给画布（带动效、记一步撤销）。

/** 画布要实现的操作。约定同 [StarMapActions]：「看」「写」类方法在动效播完后才返回；都可能在后台线程被调用。 */
interface CanvasActions {
    /** 每次请求开始时取一次：当前内容（内存里的）、选中、视图。 */
    suspend fun snapshot(): CanvasSnapshot
    /** 当前内容（AI 每一步改之前重新取，同一张画布可能在别的标签里被改）。 */
    suspend fun currentDoc(): CanvasDoc
    /** `read_canvas`：范围内的对象依次轻轻亮一下描边。 */
    suspend fun pulse(ids: List<String>)
    /** `canvas_focus`：视图平移缩放到这些对象，其余淡到约 40%。 */
    suspend fun focus(ids: List<String>)
    /** 写入 AI 的一次改动并播动效。这次请求第一次写时记下撤销起点（一次请求合成一步撤销）。失败返回 false。 */
    suspend fun write(change: CanvasChange): Boolean
    /** 一次请求结束：有改动时视图「适应」改过的对象，提示条「已整理 · 撤销」（这次请求写了笔记时「已写成笔记 · 撤销」）。 */
    suspend fun finish(request: Int, changed: List<String>)
    /** 改笔记的标签（同星图 setTags，用户明确说「给笔记打标签」时）。 */
    suspend fun setTags(change: TagChange): TagChangeResult
    /** 写类预览（去标签、新建笔记）的确认。取消或被中断返回 false。 */
    suspend fun confirm(preview: WritePreview): Boolean
    /** 写入新笔记并把它显示出来（同星图 `createNote`）；返回最终路径，失败返回 null。 */
    suspend fun createNote(draft: NoteDraft): String?
    /** 重命名当前画布（不包含 .canvas 后缀）。 */
    suspend fun renameCanvas(newTitle: String, request: Int): CanvasRenameResult =
        CanvasRenameResult.Failed("当前环境不支持重命名画布")
}

sealed interface CanvasRenameResult {
    data class Renamed(val oldPath: String, val newPath: String) : CanvasRenameResult
    data object Unchanged : CanvasRenameResult
    data class Failed(val message: String) : CanvasRenameResult
}

data class CanvasSnapshot(
    val path: String,
    val doc: CanvasDoc,
    /** 选中的对象（单选或选择模式里多选）；空 = 整张画布。 */
    val selection: Set<String> = emptySet(),
    /** 此刻的视图（`canvas_add` 的落点按它算；文件里存的视图可能是打开时的旧值）。 */
    val view: CanvasView? = null,
)

/** AI 对画布的一次改动：改完的整份文档 + 给动效用的说明。 */
data class CanvasChange(
    val kind: Kind,
    val request: Int,
    val doc: CanvasDoc,
    /** 移动了的对象（organize）。 */
    val moved: List<String> = emptyList(),
    /** 新加的对象（add）。 */
    val added: List<String> = emptyList(),
    /** 新长出来的分组框（organize）与撑大的框（add）。 */
    val frames: List<String> = emptyList(),
    /** 被替换掉的旧分组框（organize，先淡出）。 */
    val removedFrames: List<String> = emptyList(),
    /** 新加的连线（connect、place，从起点长向终点）。 */
    val edges: List<String> = emptyList(),
) {
    enum class Kind { ORGANIZE, ADD, CONNECT, PLACE }

    /** 本次改过的对象（完成时「适应」它们）。 */
    val touched: List<String> get() = moved + added + frames
}

/** 从画布灯箱发起「AI 读图」时的协同上下文：写画布前自动收起灯箱，纯问答则留在灯箱右侧展示。 */
data class CanvasLightboxPhotoContext(
    val imagePath: String,
    val nodeId: String?,
    val onWillModifyCanvas: suspend () -> Unit,
    val onTextAnswer: suspend (String) -> Unit,
)

/**
 * 画布 AI 的运行循环。一个画布标签一个实例；对话历史跨请求保留（「接着给每组连上关系」），[reset] 在关闭画布时清空。
 * 取消的做法同 [StarAgent]。
 */
class CanvasAgent(
    private val model: ChatModel,
    private val judge: NoteJudge,
    private val actions: CanvasActions,
    index: VaultIndex,
    private val tuning: AgentTuning = AgentTuning.STANDARD,
    val events: AgentEventHub = AgentEventHub(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val vision: VisionReader? = null,
) : VoiceAgent {
    private val lock = Any()
    @Volatile private var index: VaultIndex = index
    private var history: List<JObject> = emptyList()
    private var current: Pair<Job, CompletableDeferred<AgentRunResult>>? = null
    private var runId = 0
    private val book = ResultBook()

    fun updateIndex(index: VaultIndex) { this.index = index }

    val isRunning: Boolean get() = synchronized(lock) { current != null }

    val transcript: List<JObject> get() = synchronized(lock) { history }

    override suspend fun run(utterance: String): AgentOutcome =
        runWithPhotoContext(utterance, preReadImages = emptyMap(), lightboxContext = null)

    /** 在技能白名单沙箱下运行（记录逐步 Trace 并对未授权工具进行二次硬拦截）。 */
    suspend fun runWithSkill(
        utterance: String,
        allowedTools: Set<AgentToolName>?,
        trace: SkillTraceCollector?,
    ): AgentOutcome = runInternal(
        utterance = utterance,
        preReadImages = emptyMap(),
        lightboxContext = null,
        allowedTools = allowedTools,
        trace = trace,
    )

    suspend fun runWithPhotoContext(
        utterance: String,
        preReadImages: Map<String, VisionResult> = emptyMap(),
        lightboxContext: CanvasLightboxPhotoContext? = null,
    ): AgentOutcome = runInternal(utterance, preReadImages, lightboxContext, allowedTools = null, trace = null)

    private suspend fun runInternal(
        utterance: String,
        preReadImages: Map<String, VisionResult>,
        lightboxContext: CanvasLightboxPhotoContext?,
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
        val run = CanvasAgentRun(
            model = model,
            actions = actions,
            tuning = tuning,
            events = events,
            request = id,
            reads = AgentReads(index, judge, tuning, events, book, nowMillis),
            opScope = scope,
            visionSession = vision?.let { VisionReadSession(it) },
            preReadImages = preReadImages,
            lightboxContext = lightboxContext,
            allowedTools = allowedTools,
            trace = trace,
            nowMillis = nowMillis,
        )
        val job = scope.launch(start = CoroutineStart.ATOMIC) {
            val r = try {
                run.execute(text, hist)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                events.emit(AgentEvent.Phase(AgentPhase.FAILED))
                events.emit(AgentEvent.Finished(AgentOutcome.Failed(AgentError.Transport("画布"))))
                AgentRunResult(AgentOutcome.Failed(AgentError.Transport("画布")), emptyList())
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
        if (runId == id) current = null
        history = StarAgent.trimmed(history + r.newMessages, tuning.historyLimit)
    }

    override fun stop() {
        synchronized(lock) { current }?.first?.cancel()
    }

    private suspend fun stopAndWait() {
        val c = synchronized(lock) { current } ?: return
        c.first.cancel()
        withContext(NonCancellable) { c.second.await() }
        synchronized(lock) { if (current === c) current = null }
    }

    override suspend fun reset() {
        stopAndWait()
        synchronized(lock) { history = emptyList() }
        book.reset()
    }
}

/** 一次请求的执行。 */
internal class CanvasAgentRun(
    private val model: ChatModel,
    private val actions: CanvasActions,
    private val tuning: AgentTuning,
    private val events: AgentEventHub,
    private val request: Int,
    private val reads: AgentReads,
    private val opScope: CoroutineScope,
    private val visionSession: VisionReadSession? = null,
    private val preReadImages: Map<String, VisionResult> = emptyMap(),
    private val lightboxContext: CanvasLightboxPhotoContext? = null,
    private val allowedTools: Set<AgentToolName>? = null,
    private val trace: SkillTraceCollector? = null,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private val index: VaultIndex get() = reads.index
    private val book: ResultBook get() = reads.book

    class State {
        val messages = mutableListOf<JObject>()
        var steps = 0
        var snapshot = CanvasSnapshot("", CanvasDoc.EMPTY)
        var scope = CanvasScope.EMPTY
        val changed = mutableListOf<String>()
        var wrote = false
        var renamed = false
        var emptyRejected = false
        var lightboxNotifiedModify = false
        /** 这次请求里新建的笔记（同一张画布连写几篇时，同名接着加「 2」）。 */
        val createdNotes = LinkedHashSet<String>()
        /** 这次请求里已读取的图片结果（按仓库图片路径索引），供分类与 C4 合成复用。 */
        val imageReads = LinkedHashMap<String, VisionResult>()

        /** 这次请求里已写的笔记（同一张画布连写几篇时，同名要接着加「 2」），加上仓库里已有的。 */
        fun existingFiles(index: VaultIndex): Set<String> = index.files.keys + createdNotes
    }

    private suspend fun notifyWillModifyFromLightbox(st: State) {
        val ctx = lightboxContext ?: return
        if (st.lightboxNotifiedModify) return
        st.lightboxNotifiedModify = true
        ctx.onWillModifyCanvas()
    }

    private suspend fun <T> look(op: suspend () -> T): T = awaitCancellable(opScope, op)
    private suspend fun active(): Boolean = currentCoroutineContext().isActive

    private suspend fun finish(st: State, o: AgentOutcome): AgentRunResult {
        // 已经生效的改动保留：停止时也要「适应」和出「已整理 · 撤销」，所以不随这次请求一起被取消
        if (st.wrote || st.renamed) withContext(NonCancellable) { runCatching { actions.finish(request, st.changed.toList()) } }
        events.emit(AgentEvent.Phase(o.phase))
        // 范围超过 60 个：只整理了前 60 个（第 4 节边界）
        if (st.scope.overflow > 0 && st.wrote) events.emit(AgentEvent.Notice("先整理了一部分"))
        events.emit(AgentEvent.Finished(o))
        return AgentRunResult(o, st.messages.toList())
    }

    suspend fun execute(utterance: String, history: List<JObject>): AgentRunResult {
        val st = State()
        events.emit(AgentEvent.RequestStarted(request))
        try {
            st.snapshot = actions.snapshot()
        } catch (e: CancellationException) {
            return finish(st, AgentOutcome.Stopped)
        } catch (e: Exception) {
            return finish(st, AgentOutcome.Failed(AgentRun.actionError(e)))
        }
        st.scope = CanvasScope.make(st.snapshot.doc, st.snapshot.selection)
        preReadImages.forEach { (p, vr) -> st.imageReads[p] = vr }

        st.messages += jobj("role" to "user", "content" to CanvasPrompt.userMessage(utterance, st.snapshot, st.scope, preReadImages, lightboxContext))
        val tools = AgentToolSchemas.forCanvas(allowedTools)
        val systemText = buildString {
            append(CanvasPrompt.system(index))
            if (lightboxContext != null) {
                append("\n\n【灯箱协同补充】用户当前正在从灯箱查看图片「")
                append(VaultPaths.fileName(lightboxContext.imagePath))
                append("」（路径：").append(lightboxContext.imagePath)
                lightboxContext.nodeId?.let { append("，画布节点：node:").append(it) }
                append("）。若用户要求拆成便签、连线、分类整理、生成笔记等改画布操作，请直接调用对应画布工具执行；若用户只是询问图片内容、提取文字或翻译且不要求改画布，请不要调用写类工具，直接用简洁清晰的中文文本回答。")
            }
        }
        val system = jobj("role" to "system", "content" to systemText)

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
                val replyText = turn.content?.trim().orEmpty()
                if (!st.wrote && !st.renamed && lightboxContext != null && replyText.isNotEmpty() && replyText != "好" && replyText != "没听清") {
                    lightboxContext.onTextAnswer(replyText)
                    return finish(st, AgentOutcome.Completed(emptyList()))
                }
                if (st.steps == 0) return finish(st, AgentOutcome.DidNotHear)
                if (!st.wrote && !st.renamed && st.emptyRejected) return finish(st, AgentOutcome.NotFound)
                return finish(st, AgentOutcome.Completed(emptyList()))
            }
            val cost = if (tuning.stepCounting == AgentTuning.StepCounting.ROUNDS) 1 else turn.toolCalls.size
            if (st.steps + cost > tuning.maxSteps) {
                for (c in turn.toolCalls) st.messages += AgentRun.toolReply(c.id, jobj("error" to "已达到步数上限，未执行"))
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
                crashed = e
            }
            for (c in turn.toolCalls) st.messages += AgentRun.toolReply(c.id, replies[c.id] ?: jobj("error" to "已停止，未执行"))
            if (stopped || !active()) return finish(st, AgentOutcome.Stopped)
            crashed?.let { return finish(st, AgentOutcome.Failed(AgentRun.actionError(it))) }
            replies.values.firstNotNullOfOrNull { AgentRun.fatal(it) }?.let { return finish(st, AgentOutcome.Failed(it)) }
        }
    }

    // —— 一轮 ——

    private fun parseArgs(call: LlmToolCall): JObject? = AiJson.parseOrNull(call.arguments.ifEmpty { "{}" }).obj

    private fun isAllowed(name: AgentToolName): Boolean =
        name in AgentToolName.canvas && (allowedTools == null || name in allowedTools)

    private suspend fun executeRound(calls: List<LlmToolCall>, st: State, replies: MutableMap<String, JObject>) {
        var i = 0
        while (i < calls.size) {
            if (!active()) return
            val call = calls[i]
            val name = AgentToolName.of(call.name)
            if (name == null || !isAllowed(name)) {
                val msg = if (name == null || name !in AgentToolName.canvas) {
                    "画布里没有这个工具：${call.name}"
                } else {
                    "技能白名单未授权工具：${call.name}"
                }
                trace?.recordBlocked(call.name, msg)
                replies[call.id] = jobj("error" to msg)
                i++
                continue
            }
            if (name.kind == AgentToolKind.READ) {
                val batch = mutableListOf<Pair<LlmToolCall, AgentToolName>>()
                while (i < calls.size) {
                    val n = AgentToolName.of(calls[i].name)
                    if (n == null || n.kind != AgentToolKind.READ || !isAllowed(n)) break
                    batch += calls[i] to n
                    i++
                }
                executeReads(batch, st, replies)
                continue
            }
            i++
            val args = parseArgs(call)
            if (args == null) {
                replies[call.id] = jobj("error" to "参数不是合法的 JSON 对象")
                continue
            }
            events.emit(AgentEvent.ToolStarted(name))
            events.emit(AgentEvent.Phase(AgentPhase.forTool(name)))
            val t0 = nowMillis()
            val reply = execute(name, args, st)
            trace?.recordStep(
                toolName = name.raw,
                summary = summarizeCanvasTool(name, reply),
                durationMs = nowMillis() - t0,
                error = reply["error"].str,
            )
            replies[call.id] = reply
        }
    }

    private fun summarizeCanvasTool(name: AgentToolName, reply: JObject): String {
        reply["error"].str?.let { return "失败：$it" }
        return when (name) {
            AgentToolName.READ_CANVAS -> "读取画布 ${reply["nodes"].list?.size ?: 0} 个节点"
            AgentToolName.SEARCH_NOTES -> "搜索匹配 ${reply["results"].list?.size ?: 0} 篇"
            AgentToolName.READ_NOTES -> "读取 ${reply["notes"].list?.size ?: 0} 篇笔记"
            AgentToolName.CLASSIFY_NOTES -> "归类 ${reply["items"].list?.size ?: 0} 个对象"
            AgentToolName.CANVAS_ORGANIZE -> "CanvasLayout 成组重排"
            AgentToolName.CANVAS_ADD -> "向画布加入对象"
            AgentToolName.CANVAS_CONNECT -> "补充画布连线"
            else -> SpatialSkillSandbox.describeTool(name.raw).label
        }
    }

    // —— 读 ——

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
        parsed.firstOrNull()?.let { first ->
            val phase = if (parsed.any { it.second == AgentToolName.SEARCH_NOTES }) AgentPhase.SEARCHING else AgentPhase.forTool(first.second)
            events.emit(AgentEvent.Phase(phase))
        }
        val doc = actions.currentDoc()
        val snapshot = st.snapshot
        val scope = st.scope
        val collector = SearchCollector(tuning.relevance, events)
        val outputs = coroutineScope {
            parsed.map { (id, name, args) ->
                async {
                    val t0 = nowMillis()
                    val out = when (name) {
                        AgentToolName.SEARCH_NOTES -> {
                            val (reply, scores) = reads.search(args, collector)
                            if (!reply.containsKey("_fatal")) events.emit(AgentEvent.SearchFinished(scores))
                            Triple(id, reply, emptyList())
                        }
                        AgentToolName.READ_NOTES -> Triple(id, reads.readNotes(args), emptyList())
                        AgentToolName.READ_CANVAS -> readCanvas(args, doc, snapshot, scope).let { (r, shown) -> Triple(id, r, shown) }
                        AgentToolName.READ_IMAGE -> readImage(args, doc, st).let { (r, shown) -> Triple(id, r, shown) }
                        AgentToolName.CLASSIFY_NOTES -> Triple(id, classify(args, doc, scope, st), emptyList<String>())
                        else -> Triple(id, jobj("error" to "画布里不能用这个读类工具：${name.raw}"), emptyList<String>())
                    }
                    trace?.recordStep(
                        toolName = name.raw,
                        summary = summarizeCanvasTool(name, out.second),
                        durationMs = nowMillis() - t0,
                        error = out.second["error"].str,
                    )
                    out
                }
            }.awaitAll()
        }
        val pulse = ArrayList<String>()
        for ((id, reply, shown) in outputs) {
            replies[id] = reply
            pulse += shown
        }
        if (doc.visibleNodes.isEmpty()) {
            val emptyClassify = parsed.any { (id, name, args) ->
                name == AgentToolName.CLASSIFY_NOTES &&
                    replies[id]?.containsKey("error") == true &&
                    (args["paths"].strings ?: emptyList()).isEmpty() &&
                    (args["from_results"].strings ?: emptyList()).isEmpty()
            }
            if (emptyClassify) {
                st.emptyRejected = true
                events.emit(AgentEvent.Notice("这里还没有内容"))
            }
        }
        if (pulse.isNotEmpty() && active()) look { actions.pulse(pulse) }
    }

    /** `read_canvas`：缺省读这次请求的范围；返回读到的对象（动效里依次亮描边）。 */
    private fun readCanvas(args: JObject, doc: CanvasDoc, snapshot: CanvasSnapshot, scope: CanvasScope): Pair<JObject, List<String>> {
        val other = args["canvas"].str?.trim()
        if (!other.isNullOrEmpty() && CanvasRefs.resolveCanvas(other, listOf(snapshot.path)) == null) {
            return jobj("error" to "画布里只能读当前画布", "canvas" to snapshot.path) to emptyList()
        }
        val raw = args["scope"].str?.trim() ?: args["group"].str?.trim()?.let { "group:$it" } ?: ""
        var group: String? = null
        var only: Set<String>? = null
        when (raw.lowercase()) {
            "all", "全部" -> only = null
            "", "selection", "选中", "scope" -> {
                only = if (scope.isWholeCanvas) null else scope.all
                if (raw.lowercase() == "selection" && snapshot.selection.isEmpty()) only = null
            }
            else -> group = raw
        }
        val out = CanvasReader.describe(doc, snapshot.path, group, index, only = only)
        if (out.containsKey("error")) return out to emptyList()
        val o = LinkedHashMap(out)
        o["result_id"] = book.add(ResultBook.Entry.Canvas(snapshot.path))
        val ids = (o["nodes"].list ?: emptyList()).mapNotNull { it["id"].str }
        return o to ids
    }

    /** `read_image`：读取仓库路径或画布 `node:ID` 指向的图片（命中缓存或视觉模型精读），成功时点亮对应图片节点描边。 */
    private suspend fun readImage(args: JObject, doc: CanvasDoc, st: State): Pair<JObject, List<String>> {
        val rawPath = args["path"].str?.trim().orEmpty()
        val focus = args["focus"].str?.trim()?.takeIf { it.isNotEmpty() }
        if (rawPath.isEmpty()) return jobj("error" to "缺少图片路径 path") to emptyList()
        var matchedNodeId: String? = null
        val targetPath = if (rawPath.startsWith(AgentReads.NODE_PREFIX)) {
            val nodeId = rawPath.removePrefix(AgentReads.NODE_PREFIX).trim()
            val node = doc.node(nodeId)
            if (node == null || node.kind != CanvasItemKind.IMAGE || node.file.isNullOrBlank()) {
                return jobj("not_found" to true, "path" to rawPath, "error" to "画布上找不到该图片节点：$rawPath") to emptyList()
            }
            matchedNodeId = node.id
            node.file
        } else {
            val byId = doc.node(rawPath)?.takeIf { it.kind == CanvasItemKind.IMAGE && !it.file.isNullOrBlank() }
            if (byId != null) {
                matchedNodeId = byId.id
                byId.file!!
            } else {
                rawPath
            }
        }
        val session = visionSession ?: run {
            events.emit(AgentEvent.Notice("尚未配置视觉模型，请在设置 → AI 服务中配置"))
            return jobj(
                "not_configured" to true,
                "error" to "尚未配置视觉模型，请在设置 → AI 服务中配置视觉模型（或开启复用主大模型）。",
            ) to emptyList()
        }

        return when (val outcome = session.read(targetPath, focus)) {
            is VisionReadOutcome.Success -> {
                if (focus == null || !st.imageReads.containsKey(outcome.path)) {
                    st.imageReads[outcome.path] = outcome.result
                    st.imageReads[targetPath] = outcome.result
                }
                val pulseIds = doc.visibleNodes.filter { n ->
                    n.kind == CanvasItemKind.IMAGE && (
                        n.id == matchedNodeId ||
                            n.file == outcome.path ||
                            n.file == targetPath
                        )
                }.map { it.id }
                outcome.result.toToolReply(outcome.path, focus) to pulseIds
            }
            VisionReadOutcome.NotConfigured -> {
                events.emit(AgentEvent.Notice("尚未配置视觉模型，请在设置 → AI 服务中配置"))
                jobj(
                    "not_configured" to true,
                    "error" to "尚未配置视觉模型，请在设置 → AI 服务中配置视觉模型（或开启复用主大模型）。",
                ) to emptyList()
            }
            is VisionReadOutcome.LimitExceeded -> jobj(
                "limit_exceeded" to true,
                "error" to outcome.message,
            ) to emptyList()
            is VisionReadOutcome.NotFound -> jobj(
                "not_found" to true,
                "path" to rawPath,
                "error" to "找不到图片：$rawPath",
            ) to emptyList()
            is VisionReadOutcome.Failed -> jobj("error" to outcome.message) to emptyList()
        }
    }

    /**
     * 画布里的 classify_notes：可以归画布对象（便签、文本按文字，笔记卡按对应的笔记，启用视觉读取时图片按视觉结果归类），
     * 也可以归笔记路径。结果里画布对象的键是 `node:ID`，笔记是路径；没给任何输入时归这次请求范围内的全部对象。空便签（及未接入视觉时的图片）不归类。
     */
    private suspend fun classify(args: JObject, doc: CanvasDoc, scope: CanvasScope, st: State): JObject {
        val cats = (args["categories"].strings ?: emptyList()).map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
        if (cats.isEmpty()) return jobj("error" to "categories 不能为空")
        if (JudgeTuning.OTHER_CATEGORY !in cats) cats += JudgeTuning.OTHER_CATEGORY
        val inputs = ArrayList<Pair<String, JudgeInput>>()
        val labels = HashMap<String, String>()
        val missing = ArrayList<String>()
        val seen = HashSet<String>()
        val pendingImages = ArrayList<Pair<String, String>>()
        fun addNode(id: String) {
            val n = doc.node(id) ?: return
            val key = AgentReads.NODE_PREFIX + id
            if (!seen.add(key)) return
            when (n.kind) {
                CanvasItemKind.STICKY, CanvasItemKind.LABEL -> {
                    val t = (n.text ?: "").trim()
                    if (t.isEmpty()) return
                    val title = t.takeCodePoints(40)
                    inputs += key to JudgeInput(title, body = t)
                    labels[key] = title
                }
                CanvasItemKind.NOTE -> {
                    val note = n.file?.let { index.notes[it] } ?: return
                    inputs += key to JudgeInput(note)
                    labels[key] = note.title
                }
                CanvasItemKind.IMAGE -> {
                    if (visionSession == null) return
                    val imgPath = n.file?.takeIf { it.isNotBlank() } ?: return
                    pendingImages += key to imgPath
                }
                else -> return
            }
        }
        val items = args["items"].strings ?: emptyList()
        for (ref in items) {
            val id = CanvasRefs.node(ref, doc, index)
            if (id != null && doc.node(id)?.kind?.isContent == true) addNode(id) else missing += ref
        }
        // 引用 read_canvas 的结果编号（V1）= 这次请求范围内的对象（大模型常这样写）
        val fromResults = args["from_results"].strings ?: emptyList()
        val canvasRefs = fromResults.filter { book.get(it) is ResultBook.Entry.Canvas }
        if (canvasRefs.isNotEmpty()) for (id in scope.nodes) addNode(id)
        val pathArgs = if (canvasRefs.isEmpty()) args else args + ("from_results" to fromResults - canvasRefs.toSet())
        val hasPaths = !(pathArgs["paths"].strings ?: emptyList()).isEmpty() || !(pathArgs["from_results"].strings ?: emptyList()).isEmpty()
        var badRefs: List<String> = emptyList()
        if (hasPaths) {
            val ref = reads.referencedPaths(pathArgs, tuning.relevance.groupMin)
            missing += ref.missing
            badRefs = ref.badRefs
            for (p in ref.found) {
                if (!seen.add(p)) continue
                val note = index.notes[p] ?: continue
                inputs += p to JudgeInput(note)
                labels[p] = note.title
            }
        }
        if (inputs.isEmpty() && pendingImages.isEmpty() && items.isEmpty() && !hasPaths && canvasRefs.isEmpty()) {
            for (id in scope.nodes) addNode(id)
        }
        var unconfiguredImageSkipped = false
        if (pendingImages.isNotEmpty()) {
            if (visionSession == null) {
                unconfiguredImageSkipped = true
            } else {
                for ((key, imgPath) in pendingImages) {
                    val vr = st.imageReads[imgPath] ?: when (val outcome = visionSession.read(imgPath)) {
                        is VisionReadOutcome.Success -> {
                            st.imageReads[outcome.path] = outcome.result
                            st.imageReads[imgPath] = outcome.result
                            outcome.result
                        }
                        VisionReadOutcome.NotConfigured -> {
                            unconfiguredImageSkipped = true
                            null
                        }
                        else -> null
                    } ?: continue
                    val title = VaultPaths.fileName(imgPath)
                    val body = buildString {
                        if (vr.summary.isNotBlank()) appendLine(vr.summary)
                        if (vr.ocrText.isNotBlank()) appendLine(vr.ocrText)
                        if (vr.details.isNotBlank()) appendLine(vr.details)
                        if (vr.tags.isNotEmpty()) appendLine(vr.tags.joinToString(" ") { "#$it" })
                    }.trim().ifEmpty { vr.rawText }
                    if (body.isBlank()) continue
                    inputs += key to JudgeInput(title, body = body, tags = vr.tags)
                    labels[key] = title
                }
            }
        }
        if (unconfiguredImageSkipped) {
            events.emit(AgentEvent.Notice("尚未配置视觉模型，请在设置 → AI 服务中配置"))
        }
        if (inputs.isEmpty()) {
            val errMsg = if (unconfiguredImageSkipped) {
                "尚未配置视觉模型，无法读取图片内容，请在设置 → AI 服务中配置"
            } else {
                "没有要归类的对象（空便签或未读取到内容的图片无法归类）"
            }
            val out = linkedMapOf<String, Any?>("error" to errMsg)
            if (missing.isNotEmpty()) out["not_found"] = missing
            return out
        }
        val (choices, fatal) = reads.classifyInputs(inputs, cats)
        if (fatal != null) return fatal
        val classified = inputs.mapNotNull { (key, _) -> choices[key]?.let { ClassifiedNote(key, it.category, it.confidence) } }
        val out = linkedMapOf<String, Any?>(
            "result_id" to book.add(ResultBook.Entry.Classify(ClassifyResult(cats.toList(), classified))),
            "items" to classified.map { c ->
                jobj("ref" to c.path, "title" to (labels[c.path] ?: ""), "category" to c.category, "confidence" to Math.round(c.confidence * 100) / 100.0)
            },
        )
        if (missing.isNotEmpty()) out["not_found"] = missing
        if (badRefs.isNotEmpty()) out["unknown_result_ids"] = badRefs
        return out
    }

    // —— 看、写 ——

    private suspend fun execute(name: AgentToolName, args: JObject, st: State): JObject {
        val other = args["canvas"].str?.trim()
        if (!other.isNullOrEmpty() && CanvasRefs.resolveCanvas(other, listOf(st.snapshot.path)) == null) {
            return jobj("error" to "画布里只能改当前画布", "canvas" to st.snapshot.path)
        }
        return when (name) {
            AgentToolName.CANVAS_FOCUS -> focus(args, st)
            AgentToolName.CANVAS_ORGANIZE -> organize(args, st)
            AgentToolName.CANVAS_ADD -> add(args, st)
            AgentToolName.CANVAS_CONNECT -> connect(args, st)
            AgentToolName.CREATE_NOTE_FROM -> createNoteFrom(args, st)
            AgentToolName.SET_TAGS -> setTags(args, st)
            AgentToolName.RENAME_CANVAS -> renameCanvas(args, st)
            else -> jobj("error" to "画布里不能用这个工具")
        }
    }

    private fun resolveNodes(refs: List<String>, doc: CanvasDoc): Pair<List<String>, List<String>> {
        val ids = ArrayList<String>()
        val missing = ArrayList<String>()
        for (r in refs) {
            val id = CanvasRefs.node(r, doc, index)
            if (id != null) { if (id !in ids) ids += id } else missing += r
        }
        return ids to missing
    }

    private suspend fun focus(args: JObject, st: State): JObject {
        val doc = actions.currentDoc()
        if (doc.visibleNodes.isEmpty()) {
            st.emptyRejected = true
            events.emit(AgentEvent.Notice("这里还没有内容"))
            return jobj("error" to "画布上还没有内容")
        }
        val (ids, missing) = resolveNodes(args["items"].strings ?: emptyList(), doc)
        if (ids.isEmpty()) return jobj("error" to "画布上找不到这些对象", "not_found" to missing)
        notifyWillModifyFromLightbox(st)
        look { actions.focus(ids) }
        if (!active()) return jobj("error" to "已停止")
        val out = linkedMapOf<String, Any?>("ok" to true)
        if (missing.isNotEmpty()) out["not_found"] = missing
        return out
    }

    /** 写一次：失败或被停止时返回错误回复，成功返回 null。 */
    private suspend fun commit(change: CanvasChange, st: State): JObject? {
        if (!active()) return jobj("error" to "已停止，未改动")
        notifyWillModifyFromLightbox(st)
        // 写本身不可取消（半途停下撤销会对不上）；动效由画布自己收尾
        val ok = withContext(NonCancellable) { actions.write(change) }
        if (!ok) return jobj("error" to "写入失败")
        st.wrote = true
        for (id in change.touched) if (id !in st.changed) st.changed += id
        return null
    }

    private suspend fun organize(args: JObject, st: State): JObject {
        val doc = actions.currentDoc()
        // 范围：缺省为这次请求的范围（开始时取的，去掉期间已不在的）
        val raw = args["scope"].str?.trim() ?: ""
        val scope: CanvasScope = when (raw.lowercase()) {
            "", "selection", "scope", "选中" -> st.scope.copy(
                nodes = st.scope.nodes.filter { doc.node(it) != null },
                frames = st.scope.frames.filter { doc.node(it) != null },
            )
            "all", "全部" -> CanvasScope.make(doc, emptySet())
            else -> {
                val gid = CanvasRefs.group(raw, doc) ?: return jobj(
                    "error" to "这张画布上没有叫「$raw」的组",
                    "groups" to doc.visibleNodes.filter { it.kind == CanvasItemKind.GROUP }.map { it.label ?: "" },
                )
                CanvasScope.make(doc, setOf(gid))
            }
        }
        if (scope.isEmpty) {
            st.emptyRejected = true
            events.emit(AgentEvent.Notice("这里还没有内容"))
            return jobj("error" to "范围内没有对象，没有重排")
        }
        val groups = ArrayList<OrganizeGroup>()
        val missing = ArrayList<String>()
        args["from_result"].str?.let { ref ->
            val e = book.get(ref) as? ResultBook.Entry.Classify ?: return jobj("error" to "没有这个归类结果编号：$ref")
            for (cat in e.result.categories) {
                if (cat == JudgeTuning.OTHER_CATEGORY) continue
                val keys = e.result.items.filter { it.category == cat }.map { it.path }
                val (ids, miss) = resolveNodes(keys.map { if (it.startsWith(AgentReads.NODE_PREFIX)) it else "note:$it" }, doc)
                missing += miss
                if (ids.isNotEmpty()) groups += OrganizeGroup(cat, items = ids)
            }
        }
        for (g in args["groups"].list ?: emptyList()) {
            val (ids, miss) = resolveNodes(g["items"].strings ?: emptyList(), doc)
            missing += miss
            val content = ids.filter { doc.node(it)?.kind?.isContent == true }
            if (content.isNotEmpty()) groups += OrganizeGroup(g["label"].str ?: "分组", presetColor(g["color"].str), content)
        }
        if (groups.isEmpty()) {
            val out = linkedMapOf<String, Any?>("error" to "没有可以成组的对象")
            if (missing.isNotEmpty()) out["not_found"] = missing
            return out
        }
        val keep = args["keep_ungrouped"] as? Boolean ?: true
        val r = CanvasAIEdits.organize(doc, scope, groups, keep)
        val change = CanvasChange(
            CanvasChange.Kind.ORGANIZE, request, r.doc,
            moved = r.moved, frames = r.groups.map { it.second }, removedFrames = r.removedFrames,
        )
        commit(change, st)?.let { return it }
        val out = linkedMapOf<String, Any?>(
            "groups" to r.groups.map { (label, id) -> jobj("label" to label, "id" to id, "count" to r.doc.members(id).size) },
            "ungrouped" to r.ungrouped.size,
            "ungrouped_placement" to if (keep) "排在右侧一列" else "留在原位",
        )
        if (r.outOfScope.isNotEmpty()) out["out_of_scope"] = r.outOfScope.size
        if (r.removedEdges.isNotEmpty()) out["note"] = "替换旧分组框时去掉了 ${r.removedEdges.size} 根连到旧框的连线（可撤销）"
        if (scope.overflow > 0) out["partial"] = "范围超过 ${CanvasScope.LIMIT} 个对象，只排了前 ${CanvasScope.LIMIT} 个"
        if (missing.isNotEmpty()) out["not_found"] = missing
        return out
    }

    private suspend fun add(args: JObject, st: State): JObject {
        val original = actions.currentDoc()
        // 落点按此刻的视图算；写回时保持文件里原来的视图字段（视图不是 AI 改的）
        val doc = st.snapshot.view?.let(original::withView) ?: original
        val (parsed, missing) = parseCanvasItems(args["items"], index)
        val out = linkedMapOf<String, Any?>()
        if (missing.isNotEmpty()) out["not_found"] = missing
        if (parsed.isEmpty()) { out["error"] = "没有可加的对象"; return out }
        // 落进组的便签不写颜色时用组的颜色（第 7 节 ⑤）
        val items = parsed.map { s ->
            if (s.kind == CanvasItemSpec.Kind.STICKY && s.color == null && s.group != null) {
                val gid = CanvasRefs.group(s.group, doc)
                s.copy(color = gid?.let { doc.node(it)?.color })
            } else s
        }
        val framesBefore = doc.visibleNodes.filter { it.kind == CanvasItemKind.GROUP }.associate { it.id to it.frame }
        val r = CanvasAIEdits.add(doc, items, createMissingGroups = true)
        val next = CanvasAIUndo.keepingView(r.doc, original)
        val frames = next.visibleNodes.filter { it.kind == CanvasItemKind.GROUP && framesBefore[it.id] != it.frame }.map { it.id }
        out["added"] = r.ids.zip(r.groups).map { (id, g) ->
            val o = linkedMapOf<String, Any?>("id" to id)
            next.node(id)?.file?.let { o["title"] = VaultPaths.title(it) }
            o["group"] = g ?: "（组外，视图中心的空位）"
            o
        }
        if (r.already.isNotEmpty()) out["already_on_canvas"] = r.already.map(VaultPaths::title)
        if (r.unknownGroups.isNotEmpty()) out["unknown_groups"] = r.unknownGroups
        if (r.overflow.isNotEmpty()) out["group_full"] = r.overflow
        if (r.ids.isEmpty()) { out["note"] = "没有改动"; return out }
        commit(CanvasChange(CanvasChange.Kind.ADD, request, next, added = r.ids, frames = frames), st)?.let { return it }
        return out
    }

    private suspend fun connect(args: JObject, st: State): JObject {
        val doc = actions.currentDoc()
        val links = parseCanvasLinks(args["links"])
        if (links.isEmpty()) return jobj("error" to "没有连线")
        val r = CanvasAIEdits.connect(doc, links, index)
        val out = linkedMapOf<String, Any?>("added" to r.added.size)
        if (r.existing.isNotEmpty()) out["already_connected"] = r.existing.size
        if (r.unresolved.isNotEmpty()) out["unresolved"] = r.unresolved
        if (r.doc == doc) { out["note"] = "没有改动"; return out }
        commit(CanvasChange(CanvasChange.Kind.CONNECT, request, r.doc, edges = r.added), st)?.let { return it }
        return out
    }

    /**
     * `create_note_from`（canvas-ai.md 第 5、8 节 C4）：sources 是画布的分组或对象，分组按成员展开。
     * 不给 `content` 时只把展开后的材料交给大模型（笔记正文、便签文字、组内连线）；给了就出预览，确认后写笔记，
     * 再把新笔记的卡片放到来源右侧、连一根线（同一次请求的改动合成一步撤销，撤销不删笔记文件）。
     */
    private suspend fun createNoteFrom(args: JObject, st: State): JObject {
        val doc = actions.currentDoc()
        val source = CanvasNoteSource.resolve(args["sources"].strings ?: emptyList(), doc, st.snapshot.path, index)
        val out = linkedMapOf<String, Any?>()
        if (source.missing.isNotEmpty()) out["not_found"] = source.missing
        // 只有分组框（空组）时没有可写的材料；支持纯图片或图文混合来源
        if (source.notes.isEmpty() && source.texts.isEmpty() && source.images.isEmpty()) {
            if (doc.visibleNodes.isEmpty()) {
                st.emptyRejected = true
                events.emit(AgentEvent.Notice("这里还没有内容"))
            }
            out["error"] = "来源里没有可写的对象"
            val label = source.group?.let { doc.node(it)?.label }
            if (!label.isNullOrEmpty()) out["note"] = "组「$label」里还没有对象"
            return out
        }
        // 第一轮：只给材料，让大模型看清正文、图片解读与关系再写
        if ((args["content"].str ?: "").trim().isEmpty()) {
            if (!active()) return jobj("error" to "已停止")
            out.putAll(material(source, st))
            return out
        }
        val rawTitle = args["title"].str?.trim().orEmpty()
        val draft = NoteDraft.fromCanvas(
            source,
            title = rawTitle.ifEmpty { "未命名" },
            body = args["content"].str ?: "",
            existing = st.existingFiles(index),
        )
        notifyWillModifyFromLightbox(st)
        val ok = look { actions.confirm(WritePreview.NewNote(draft)) }
        if (!active()) return jobj("error" to "已停止，未写入")
        if (!ok) return jobj("cancelled" to true, "note" to "用户取消，没有新建")
        val written = withContext(NonCancellable) { actions.createNote(draft) } ?: return jobj("error" to "写入失败")
        st.createdNotes += draft.path
        out["path"] = written
        out["title"] = draft.title
        if (args["place_on_canvas"] as? Boolean == false) return out
        val canvas = actions.currentDoc()
        if (!active()) return jobj("error" to "已停止，笔记已写入、卡片没有放上画布")
        // 已经在画布上的笔记不重复加一张卡
        canvas.visibleNodes.firstOrNull { it.kind == CanvasItemKind.NOTE && it.file == draft.path }?.let { existing ->
            out["card"] = jobj("id" to existing.id, "note" to "这张笔记已经在画布上")
            return out
        }
        val placed = CanvasAIEdits.placeNote(draft.path, CanvasSizes.note, source, canvas)
        val change = CanvasChange(CanvasChange.Kind.PLACE, request, placed.doc, added = listOf(placed.node), edges = placed.edge?.let(::listOf) ?: emptyList())
        commit(change, st)?.let { return it }
        val card = linkedMapOf<String, Any?>("id" to placed.node)
        source.group?.let { g ->
            placed.doc.node(g)?.label?.let { card["group"] = it }
            card["edge"] = placed.edge != null
        }
        out["card"] = card
        return out
    }

    /** 给大模型的材料：每张笔记卡的路径、标题与正文（长的截断）、每张便签和文本的文字、图片（含已读取/缓存的摘要与 OCR）、组内连线及标注；带所属组名。 */
    private suspend fun material(source: CanvasNoteSource, st: State): Map<String, Any?> {
        val notes = source.notes.map { p ->
            val o = linkedMapOf<String, Any?>("path" to p, "title" to (index.notes[p]?.title ?: VaultPaths.title(p)))
            index.notes[p]?.let { o["content"] = NoteSearch.truncated(NoteSearch.body(it)) }
            source.groupOf[p]?.let { o["group"] = it }
            o
        }
        val out = linkedMapOf<String, Any?>("canvas" to source.canvas, "notes" to notes)
        if (source.texts.isNotEmpty()) out["texts"] = source.texts.map { (id, text) ->
            val o = linkedMapOf<String, Any?>("id" to id, "text" to text)
            source.groupOf[id]?.let { o["group"] = it }
            o
        }
        if (source.images.isNotEmpty()) {
            var unconfigured = false
            if (visionSession == null) {
                unconfigured = true
            } else {
                for ((_, imgPath) in source.images) {
                    if (!st.imageReads.containsKey(imgPath)) {
                        when (val outcome = visionSession.read(imgPath)) {
                            is VisionReadOutcome.Success -> {
                                st.imageReads[outcome.path] = outcome.result
                                st.imageReads[imgPath] = outcome.result
                            }
                            VisionReadOutcome.NotConfigured -> unconfigured = true
                            else -> Unit
                        }
                    }
                }
            }
            if (unconfigured) {
                events.emit(AgentEvent.Notice("尚未配置视觉模型，请在设置 → AI 服务中配置"))
            }
            out["images"] = source.images.map { (id, path) ->
                val o = linkedMapOf<String, Any?>("id" to id, "path" to path)
                source.groupOf[id]?.let { o["group"] = it }
                val vr = st.imageReads[path]
                if (vr != null) {
                    if (vr.summary.isNotBlank()) o["summary"] = vr.summary
                    if (vr.ocrText.isNotBlank()) o["ocr_text"] = vr.ocrText
                    if (vr.sceneType.isNotBlank()) o["scene_type"] = vr.sceneType
                    if (vr.tags.isNotEmpty()) o["tags"] = vr.tags
                    if (vr.details.isNotBlank()) o["details"] = vr.details
                }
                o
            }
            out["image_embed_hint"] = "在正文中引用画布图片请使用 ![[图片路径]] 保留原图溯源"
        }
        if (source.relationLines.isNotEmpty()) out["relations"] = source.relationLines
        return out
    }

    /** 同星图 set_tags；引用归类结果时只取笔记卡（便签、文本没有 frontmatter）。 */
    private suspend fun setTags(args: JObject, st: State): JObject {
        val (explicit, notFound) = NotePathResolver.resolveAll(args["paths"].strings ?: emptyList(), index)
        val paths = LinkedHashSet(explicit)
        args["from_result"].str?.let { ref ->
            val label = args["group"].str
            when (val e = book.get(ref)) {
                is ResultBook.Entry.Classify -> {
                    val doc = actions.currentDoc()
                    for (i in e.result.items) {
                        if (i.category == JudgeTuning.OTHER_CATEGORY || (label != null && i.category != label)) continue
                        val p = if (i.path.startsWith(AgentReads.NODE_PREFIX)) doc.node(i.path.removePrefix(AgentReads.NODE_PREFIX))?.file else i.path
                        if (p != null && index.notes[p] != null) paths += p
                    }
                }
                is ResultBook.Entry.Search -> paths += e.scores.filter { it.relevance >= tuning.relevance.threshold }.map { it.path }
                is ResultBook.Entry.Read -> paths += e.paths
                else -> return jobj("error" to "没有这个结果编号：$ref")
            }
        }
        val add = AgentRun.cleanTags(args["add"].strings ?: emptyList())
        val remove = AgentRun.cleanTags(args["remove"].strings ?: emptyList())
        if (paths.isEmpty() || (add.isEmpty() && remove.isEmpty())) return jobj("error" to "没有要改的笔记或标签")
        val change = TagChange(paths.toList(), add, remove, request)
        if (change.needsConfirmation) {
            notifyWillModifyFromLightbox(st)
            val ok = look { actions.confirm(WritePreview.Tags(change)) }
            if (!active()) return jobj("error" to "已停止，未写入")
            if (!ok) return jobj("cancelled" to true, "note" to "用户取消，没有改动")
        }
        if (!active()) return jobj("error" to "已停止，未写入")
        val result = actions.setTags(change)
        if (result.skipped.isNotEmpty()) events.emit(AgentEvent.Notice("有几篇没能改"))
        val out = linkedMapOf<String, Any?>("changed" to result.changed)
        if (result.skipped.isNotEmpty()) out["skipped"] = result.skipped
        if (notFound.isNotEmpty()) out["not_found"] = notFound
        return out
    }

    private suspend fun renameCanvas(args: JObject, st: State): JObject {
        val cleanTitle = sanitizeRenameTitle(args["title"].str.orEmpty(), ".canvas")
            ?: return jobj("error" to "画布名称无效，请给出合法的名称")
        if (!active()) return jobj("error" to "已停止，未改动")
        notifyWillModifyFromLightbox(st)
        return when (val result = withContext(NonCancellable) { actions.renameCanvas(cleanTitle, request) }) {
            is CanvasRenameResult.Renamed -> {
                st.renamed = true
                st.snapshot = st.snapshot.copy(path = result.newPath)
                jobj(
                    "ok" to true,
                    "old_path" to result.oldPath,
                    "new_path" to result.newPath,
                    "old_title" to CanvasRefs.title(result.oldPath),
                    "new_title" to CanvasRefs.title(result.newPath),
                )
            }
            CanvasRenameResult.Unchanged -> jobj(
                "ok" to true,
                "unchanged" to true,
                "path" to st.snapshot.path,
                "title" to CanvasRefs.title(st.snapshot.path),
                "note" to "画布已经是这个名字",
            )
            is CanvasRenameResult.Failed -> jobj("error" to result.message)
        }
    }
}

// —— 提示 ——

object CanvasPrompt {
    fun system(index: VaultIndex): String {
        val folders = index.children("").first
        val tags = index.notes.values.flatMap { it.parsed.tags }.toSortedSet()
        return """
            |你是 浮案 画布里的助手。画布上有便签、文本、笔记卡、图片和分组框，用户用一句话让你整理它们。
            |你只能通过工具操作画布，不要输出解释、推理或寒暄；做完后只回复「好」。回复的文字不会显示给用户。
            |你只给结构（哪些成一组、组叫什么、谁和谁有关），具体位置由应用算，你不写任何坐标。
            |
            |规则：
            |1. 非空画布时，先 read_canvas 看范围内有什么（缺省就是这次请求的范围），再动手。如果是空白画布（0 个对象），可以直接用 search_notes 查找笔记并用 canvas_add 往画布添加笔记卡、便签或文本（不要对空白画布调 canvas_organize 或 canvas_focus）。
            |2. 「分一下类」：从内容里定出 2–6 个简短的类名，classify_notes(categories=类名)（不给 items 就是归类范围内的全部对象），再 canvas_organize(from_result=归类的 result_id)。用户给了类名（如「按出发前、现场、回来后重新排」）就用用户的，原样照写，不要改写或增加。
            |3. 「只把跟某某有关的拎出来成组，其余别动」：canvas_organize 时 keep_ungrouped=false。
            |4. 理关系（「这几组之间是什么关系，连起来」）：read_canvas 后用 canvas_connect 在分组框之间加带标注的连线，两端写 group:组名，标注 2–6 个字。
            |5. 补充或新建（「每组再补两个」「建几张便签放进某组」）：canvas_add 往画布加便签、文本或笔记卡；每个对象填已有 group 名就落进对应组，填画布上还没有的新 group 名会自动新建分组框，不填就放视图中心空位。
            |6. 用户点名「左边那堆」「装备那组」时，按 read_canvas 返回的组名和方位判断。
            |7. 不能删除对象或连线，不能改便签、文本的文字。画布上的「标签」用分组框的名字和颜色表示；只有用户明确说「给笔记打标签」时才用 set_tags。
            |8. 一般的流程是 读 → 归类 → 重排，最多 6 步。只有用户要「理关系」「连起来」时才连线；用户没要求就不要连线、不要补便签。
            |9. 「把这组写成一篇文章」「把这张画布写成总结」「把行动那组变成待办」：create_note_from(sources=[group:组名]) 先不写 content，看它返回的材料（笔记正文、便签文字、组内连线的标注），再带上 title 和 content 调一次。要待办清单时正文用 Markdown 待办「- [ ] 」。按整张画布写时 sources=["all"]，材料里每张笔记和便签带所属的组名，每组用 ## 做小节标题，组与组之间的连线标注写成小节之间的承接。正文末尾的来源双链由应用附加，content 里不要写。
            |10. 听不懂用户的话，或与画布无关时，不要调用任何工具，直接回复「没听清」。
            |11. 需要按文件夹、标签、最近修改天数、双链关联或无标签找笔记往画布里加时，直接给 search_notes 传对应筛选字段（folder / tag / updated_within_days / linked_to / untagged），不必硬凑 keywords。
            |12. 读图与图片处理：画布上有图片（read_canvas 返回 type="image"）时，若上下文【已读取的图片内容】已给出对应图片的摘要与 OCR，可直接基于它们处理（仅需追问局部细节或读取未预读图片时再调 read_image）；未预读时先用 read_image(path=图片路径或node:ID) 读取内容与 OCR 文字，若返回 not_configured=true 则停止调用并结束。读图后可根据用户意图：用 canvas_add 拆成要点便签并用 canvas_connect 连向原图（node:图片ID）；用 classify_notes 参与主题分堆并组织成组；或用 create_note_from 合成图文笔记（正文中用 ![[图片路径]] 保留原图溯源）。
            |13. 给画布起名或改名：用 rename_canvas(title=新名称)，title 不含 .canvas。用户没给具体名字、让你根据画布内容起名时，先调 read_canvas 看清内容再调用 rename_canvas；空白画布如果用户已明确说出名字，可以直接调用 rename_canvas；用户说「改回原名」时可按历史里的 old_title 再调 rename_canvas。
            |
            |仓库：共 ${index.noteCount} 篇笔记。
            |顶层文件夹：${if (folders.isEmpty()) "无" else folders.joinToString("、")}
            |全部标签：${if (tags.isEmpty()) "无" else tags.joinToString(" ")}
        """.trimMargin()
    }

    fun userMessage(
        utterance: String,
        snapshot: CanvasSnapshot,
        scope: CanvasScope,
        preReadImages: Map<String, VisionResult> = emptyMap(),
        lightboxContext: CanvasLightboxPhotoContext? = null,
    ): String {
        val doc = snapshot.doc
        val lines = mutableListOf("【画布现状】", "画布：${CanvasRefs.title(snapshot.path)}（${snapshot.path}）")
        val selected = doc.visibleNodes.filter { it.id in snapshot.selection }.map { it.id }
        lines += "选中的对象：" + if (selected.isEmpty()) "无" else selected.joinToString("、") { "node:$it" }
        lines += when {
            doc.visibleNodes.isEmpty() -> "这次的范围：当前为空白画布（0 个对象），可以用 search_notes 查找笔记并用 canvas_add 添加笔记卡、便签或文本，或用 rename_canvas 修改画布名称"
            scope.isWholeCanvas -> "这次的范围：整张画布（${scope.nodes.size} 个对象）"
            else -> "这次的范围：选中的 ${scope.nodes.size} 个对象" + if (scope.frames.isEmpty()) "" else "（含 ${scope.frames.size} 个分组框）"
        }
        if (scope.overflow > 0) lines += "范围超过 ${CanvasScope.LIMIT} 个对象，只处理前 ${CanvasScope.LIMIT} 个"
        val groups = doc.visibleNodes.filter { it.kind == CanvasItemKind.GROUP }
        lines += "分组：" + if (groups.isEmpty()) "无" else groups.joinToString("；") { "「${it.label ?: ""}」${doc.members(it.id).size} 个" }
        lines += "对象总数：${doc.visibleNodes.count { it.kind?.isContent == true }}"
        if (preReadImages.isNotEmpty()) {
            lines += ""
            lines += "【已读取的图片内容】"
            preReadImages.forEach { (path, vr) ->
                val matchedIds = doc.visibleNodes.filter { it.kind == CanvasItemKind.IMAGE && it.file == path }.joinToString(", ") { "node:${it.id}" }
                val idSuffix = if (matchedIds.isNotEmpty()) "（画布节点：$matchedIds）" else ""
                lines += "- $path$idSuffix：" + AiJson.write(vr.toToolReply(path))
            }
        }
        if (lightboxContext != null) {
            lines += ""
            lines += "【当前灯箱查看图片】${lightboxContext.imagePath}" + (lightboxContext.nodeId?.let { "（node:$it）" } ?: "")
        }
        lines += ""
        lines += "【用户说】$utterance"
        return lines.joinToString("\n")
    }
}
