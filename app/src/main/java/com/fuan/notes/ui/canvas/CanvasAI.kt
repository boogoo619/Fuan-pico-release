package com.fuan.notes.ui.canvas

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.provider.Settings
import android.util.Log
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.AndroidUiDispatcher
import com.fuan.notes.core.ai.AgentEvent
import com.fuan.notes.core.ai.AgentEventHub
import com.fuan.notes.core.ai.AgentOutcome
import com.fuan.notes.core.ai.AgentPhase
import com.fuan.notes.core.ai.AiService
import com.fuan.notes.core.ai.CanvasActions
import com.fuan.notes.core.ai.CanvasAgent
import com.fuan.notes.core.ai.CanvasChange
import com.fuan.notes.core.ai.CanvasRenameResult
import com.fuan.notes.core.ai.CanvasSnapshot
import com.fuan.notes.core.ai.GuideLightCue
import com.fuan.notes.core.ai.GuideLightMachine
import com.fuan.notes.core.ai.GuideVec
import com.fuan.notes.core.ai.JevJudge
import com.fuan.notes.core.ai.NoteDraft
import com.fuan.notes.core.ai.OpenAiChatModel
import com.fuan.notes.core.ai.RenameUndoRecord
import com.fuan.notes.core.ai.SpeechHotwords
import com.fuan.notes.core.ai.SpeechSession
import com.fuan.notes.core.ai.TagChange
import com.fuan.notes.core.ai.TagChangeResult
import com.fuan.notes.core.ai.TagUndoJournal
import com.fuan.notes.core.ai.UtteranceEndpointer
import com.fuan.notes.core.ai.VoiceAgentRunner
import com.fuan.notes.core.ai.WritePreview
import com.fuan.notes.core.ai.sanitizeRenameTitle
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.core.canvas.CanvasDoc
import com.fuan.notes.core.canvas.CanvasItemKind
import com.fuan.notes.core.canvas.CanvasNode
import com.fuan.notes.core.canvas.CanvasRect
import com.fuan.notes.data.SoundPrefs
import com.fuan.notes.data.ai.AiServices
import com.fuan.notes.data.ai.CloudAiConsent
import com.fuan.notes.data.ai.MicrophoneCapture
import com.fuan.notes.data.ai.VaultVisionService
import com.fuan.notes.data.ai.VoicePrefs
import com.fuan.notes.ui.common.GuideClock
import com.fuan.notes.ui.common.GuideLightDriver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 留出丝带、底栏和内容间距，保证适应视口后能看清结果。 */
private const val GUIDE_BOTTOM_INSET = 200.0

// 画布里的 AI · App 侧（canvas-ai.md 第 2–5、7 节 C2；visionOS `Canvas/CanvasAI.swift`）：麦克风背后的语音与 Agent、
// [CanvasActions] 的实现（写入、动效、撤销起点）、引路光的状态机、编辑锁。一个画布页面一个，离开页面（切走、关标签）时 [dispose]：
// 中断请求，已经生效的改动保留，撤销仍可用。
// 动效用 Compose 的 animate，需要帧时钟：回主线程一律用 AndroidUiDispatcher.Main（带帧时钟），不能用 Dispatchers.Main。

private const val TAG = "FuanCanvasAI"

/** 画布 AI 动效的显示状态（只给界面读；内容早已写进文档，这里只决定「看起来在哪、多透明」）。 */
class CanvasAiAnim {
    /** 滑动的起点（画布坐标）：[slide] 从 0 到 1 时从这里滑到文档里的新位置。 */
    var from by mutableStateOf<Map<String, CanvasRect>>(emptyMap())
    var slide by mutableFloatStateOf(1f)
    /** 每个对象的透明度（淡入淡出）；没有的按 1。 */
    val alphas = mutableStateMapOf<String, Float>()
    /** 被替换的旧分组框（文档里已经没有或已挪走）：按旧样子画一层，淡出。 */
    var ghosts by mutableStateOf<List<CanvasNode>>(emptyList())
    var ghostAlpha by mutableFloatStateOf(0f)
    /** 新连线长到哪（0–1）；标注的透明度。 */
    val edgeGrow = mutableStateMapOf<String, Float>()
    val labelAlpha = mutableStateMapOf<String, Float>()
    /** read_canvas：依次亮描边。每个对象的亮度 0–1。 */
    val pulse = mutableStateMapOf<String, Float>()
    /** canvas_focus：这些之外的对象淡到约 40%；下一次请求或用户操作后恢复。 */
    var focus by mutableStateOf<Set<String>?>(null)

    fun alpha(id: String): Float = (alphas[id] ?: 1f) * (if (focus?.contains(id) == false) 0.4f else 1f)

    fun clearMotion() {
        from = emptyMap()
        slide = 1f
        alphas.clear()
        ghosts = emptyList()
        ghostAlpha = 0f
        edgeGrow.clear()
        labelAlpha.clear()
        pulse.clear()
    }

    /** 显示用的外框：滑动中按起点和终点插值（缓入缓出已在 [slide] 里）。 */
    fun frame(id: String, target: CanvasRect): CanvasRect {
        val f = from[id] ?: return target
        val t = slide.toDouble()
        if (t >= 1.0) return target
        return CanvasRect(
            f.x + (target.x - f.x) * t, f.y + (target.y - f.y) * t,
            f.w + (target.w - f.w) * t, f.h + (target.h - f.h) * t,
        )
    }
}

/**
 * 一个画布页面的 AI。麦克风：[press]；引路光：[machine]（外壳在窗口级画）；编辑锁：听、识别、运行期间锁住文档（[com.fuan.notes.data.CanvasDocument.aiLocked]）。
 */
class CanvasAiController(private val state: CanvasState, private val context: Context) : CanvasActions, GuideLightDriver {
    val events = AgentEventHub()
    override val machine = GuideLightMachine()

    /** 麦克风在忙（听 / 识别 / 运行）。 */
    var isBusy by mutableStateOf(false)
        private set
    /** 正在录音等待停顿或点击发送。 */
    var isListening by mutableStateOf(false)
        private set
    var microphoneDenied by mutableStateOf(false)
        private set
    /** 系统「减弱动态效果」（动画时长缩放为 0）或调试开关 `debug.fuan.canvas.reduce 1`。 */
    override var reduceMotion: Boolean = reduceMotionSetting(context)

    /** 放过新笔记卡片的请求号：那次完成时提示条是「已写成笔记」，其余「已整理」（canvas-ai.md 第 8 节 C4）。 */
    private var noteWrittenInRequest: Int? = null
    private var lastWrittenRequest: Int? = null
    private var lastRename: RenameUndoRecord? = null
    private var selfRenaming = false

    /** 去标签 / C4 新建笔记确认请求（常规单页展示在右侧 Subwindow）。 */
    var confirmRequest by mutableStateOf<Pair<WritePreview, CompletableDeferred<Boolean>>?>(null)
        private set

    override val finishReach: GuideVec
        get() = if (confirmRequest != null) GuideVec(0.45f, 0.15f, 0f) else GuideVec(0f, 0.4f, 0f)

    val isAvailable: Boolean get() = AiServices.isReady
    val canRunText: Boolean get() = AiServices.config.isConfigured(AiService.LLM)
    val hasCanvasContent: Boolean get() = document.doc.nodes.isNotEmpty()
    var commandBarOpen by mutableStateOf(false)
    /** 右侧 AI 侧栏是否展开（空白引导态或 C4/去标签确认态）。 */
    var inspectorOpen by mutableStateOf(false)
    /** 底部「照片 AI 读图意图胶囊」目标（paths 与对应节点 nodeIds）。 */
    var photoIntentTarget by mutableStateOf<Pair<List<String>, List<String>>?>(null)
        private set

    data class CanvasSuccessfulRun(val utterance: String, val usedTools: List<String>, val summary: String)

    var lastSuccessfulRun by mutableStateOf<CanvasSuccessfulRun?>(null)
        private set
    private var activeRunUtterance: String? = null
    private var activeRunIsSkill: Boolean = false
    private val activeRunTools = ArrayList<String>()

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, e -> Log.e(TAG, "画布 AI 出错：${e.javaClass.simpleName}") },
    )
    private val tags = TagUndoJournal()
    private var agent: CanvasAgent? = null
    private var runner: VoiceAgentRunner? = null
    private var builtWith: Any? = null
    private val sounds: SoundPool? = runCatching {
        SoundPool.Builder().setMaxStreams(2)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build()).build()
    }.getOrNull()
    private val soundIds = HashMap<GuideLightCue, Int>()

    private val document get() = state.document
    private val repo get() = state.repo

    init {
        AiServices.init(context)
        SoundPrefs.init(context)
        VoicePrefs.init(context)
        sounds?.let { p ->
            for ((cue, name) in listOf(GuideLightCue.APPEAR_SOUND to "guide-appear", GuideLightCue.DONE_SOUND to "guide-done")) {
                runCatching { context.assets.openFd("sounds/$name.wav").use { soundIds[cue] = p.load(it, 1) } }
            }
        }
        scope.launch {
            events.stream().collect { e ->
                when (e) {
                    is AgentEvent.RequestStarted -> {
                        activeRunTools.clear()
                    }
                    is AgentEvent.ToolStarted -> {
                        activeRunTools += e.tool.raw
                    }
                    is AgentEvent.Finished -> {
                        val u = activeRunUtterance ?: if (!activeRunIsSkill && activeRunTools.isNotEmpty()) {
                            "画布指令（${activeRunTools.distinct().joinToString("、")}）"
                        } else null
                        if (!activeRunIsSkill && u != null && e.outcome is AgentOutcome.Completed && activeRunTools.isNotEmpty()) {
                            lastSuccessfulRun = CanvasSuccessfulRun(
                                utterance = u,
                                usedTools = activeRunTools.distinct(),
                                summary = "已完成画布操作（${activeRunTools.distinct().size} 项工具）",
                            )
                        }
                        activeRunUtterance = null
                        activeRunIsSkill = false
                    }
                    else -> Unit
                }
                when (e) {
                    is AgentEvent.Phase -> Log.i(TAG, "阶段：${e.phase}")
                    is AgentEvent.ToolStarted -> Log.i(TAG, "工具：${e.tool.raw}")
                    is AgentEvent.Finished -> Log.i(TAG, "结束：${e.outcome.phase}")
                    else -> Unit
                }
                when (e) {
                    is AgentEvent.RequestStarted -> {
                        activeRunTools.clear()
                    }
                    is AgentEvent.ToolStarted -> {
                        activeRunTools += e.tool.raw
                    }
                    is AgentEvent.Finished -> {
                        val u = activeRunUtterance ?: if (!activeRunIsSkill && activeRunTools.isNotEmpty()) {
                            "画布指令（${activeRunTools.distinct().joinToString("、")}）"
                        } else null
                        if (!activeRunIsSkill && u != null && e.outcome is AgentOutcome.Completed && activeRunTools.isNotEmpty()) {
                            lastSuccessfulRun = CanvasSuccessfulRun(
                                utterance = u,
                                usedTools = activeRunTools.distinct(),
                                summary = "已完成画布操作（${activeRunTools.distinct().size} 项工具）",
                            )
                        }
                        activeRunUtterance = null
                        activeRunIsSkill = false
                    }
                    else -> Unit
                }
                when (e) {
                    is AgentEvent.Busy -> {
                        isBusy = e.busy
                        isListening = e.busy && runner?.state == VoiceAgentRunner.State.LISTENING
                        document.aiLocked = e.busy
                        if (e.busy) state.lockForAi()
                    }
                    is AgentEvent.Phase -> {
                        isListening = !e.phase.isTerminal && runner?.state == VoiceAgentRunner.State.LISTENING
                    }
                    is AgentEvent.RequestStarted -> state.anim.focus = null
                    else -> Unit
                }
                // 画布里不发搜索光波：光波的开始 / 结束不交给状态机（「搜索」只保留浅金配色和核心微尘）
                if (e is AgentEvent.SearchStarted || e is AgentEvent.SearchFinished) return@collect
                val cues = machine.handle(e, GuideClock.now())
                if (SoundPrefs.enabled) for (c in cues) soundIds[c]?.let { id -> sounds?.play(id, 0.6f, 0.6f, 1, 0, 1f) }
            }
        }
    }

    /** AI 服务的配置换过（设置里改了 key）时重建 Agent。 */
    private fun ensureAgent(): VoiceAgentRunner {
        val config = AiServices.config
        runner?.let { if (builtWith == config) return it }
        runner?.stop()
        val a = CanvasAgent(
            OpenAiChatModel(config),
            JevJudge(config),
            this,
            repo.index,
            events = events,
            vision = VaultVisionService.readerFor(repo),
        )
        val hotwords = SpeechHotwords.from(repo.index)
        val r = VoiceAgentRunner(a, events) {
            SpeechSession(config, hotwords, events, endpointing = UtteranceEndpointer.Tuning(mode = VoicePrefs.endMode))
        }
        agent = a
        runner = r
        builtWith = config
        return r
    }

    // —— 麦克风 ——

    /**
     * 底栏正中的麦克风（第 2 节）：没配齐 AI 服务时只提示去设置；正在编辑文字时先结束编辑；
     * 空闲时开始说话，说话中再点 = 发送提交，识别 / 运行中点 = 停止（已经生效的改动保留，可以撤销）。
     */
    fun press() {
        when (runner?.state) {
            VoiceAgentRunner.State.LISTENING -> {
                isListening = false
                runner?.press({ MicrophoneCapture.open(context) }, {})
                return
            }
            VoiceAgentRunner.State.RECOGNIZING, VoiceAgentRunner.State.RUNNING -> {
                stop()
                return
            }
            else -> Unit
        }
        if (!isAvailable) {
            state.page.notify("在设置 → AI 服务中配置", null, null)
            return
        }
        CloudAiConsent.runWithConsent(context) {
            if (disposed || !scope.isActive) return@runWithConsent
            state.finishEditing()
            state.panel = null
            val r = ensureAgent()
            agent?.updateIndex(repo.index)
            microphoneDenied = !MicrophoneCapture.granted(context)
            if (microphoneDenied && r.state == VoiceAgentRunner.State.IDLE) {
                MicrophoneCapture.requestPermission(context)
                state.page.notify("没有麦克风权限：在系统设置中打开", null, null)
                return@runWithConsent
            }
            r.press(audio = { MicrophoneCapture.open(context) }, stopAudio = {})
        }
    }

    /** 不经语音直接跑一句（自动化 `debug.fuan.canvas.say`）。 */
    fun run(text: String): Job? {
        if (!isAvailable) { Log.w(TAG, "AI 服务没配齐，没有运行"); return null }
        state.finishEditing()
        val r = ensureAgent()
        agent?.updateIndex(repo.index)
        return scope.launch { r.run(text) }
    }

    /** 单行「指令胶囊」或右侧快捷指令发送纯文本指令（仅需配置大模型 LLM）。 */
    fun runText(rawText: String): Job? {
        val text = rawText.trim()
        commandBarOpen = false
        if (text.isEmpty()) return null
        AiServices.init(context)
        if (!canRunText) {
            state.page.notify("请在设置 → AI 服务中配置大模型", null, null)
            return null
        }
        var job: Job? = null
        CloudAiConsent.runWithConsent(context) {
            if (disposed || !scope.isActive) return@runWithConsent
            state.finishEditing()
            state.panel = null
            val r = ensureAgent()
            agent?.updateIndex(repo.index)
            activeRunUtterance = text
            activeRunIsSkill = false
            job = scope.launch {
                events.emit(AgentEvent.Phase(AgentPhase.UNDERSTANDING))
                r.run(text)
            }
        }
        return job
    }

    /** 右栏快捷触发已保存的画布技能。 */
    fun launchSkill(skill: com.fuan.notes.core.ai.SpatialSkill): Job? {
        AiServices.init(context)
        if (!canRunText) {
            state.page.notify("请在设置 → AI 服务中配置大模型", null, null)
            return null
        }
        var job: Job? = null
        CloudAiConsent.runWithConsent(context) {
            if (disposed || !scope.isActive) return@runWithConsent
            state.finishEditing()
            state.panel = null
            ensureAgent()
            val a = agent ?: return@runWithConsent
            a.updateIndex(repo.index)
            activeRunUtterance = skill.body
            activeRunIsSkill = true
            val allowed = com.fuan.notes.core.ai.SpatialSkillSandbox.agentToolsFor(
                com.fuan.notes.core.ai.SkillScene.CANVAS,
                skill.sanitizedTools(),
            )
            runner?.stop()
            job = scope.launch {
                events.emit(AgentEvent.Busy(true))
                try {
                    events.emit(AgentEvent.Phase(AgentPhase.UNDERSTANDING))
                    a.runWithSkill(skill.body, allowedTools = allowed, trace = null)
                } finally {
                    events.emit(AgentEvent.Busy(false))
                }
            }
        }
        return job
    }

    /** 供独立「技能实验室」跨窗挂起试跑当前画布并返回真实 Tool Trace。 */
    suspend fun runSkill(
        skill: com.fuan.notes.core.ai.SpatialSkill,
        trace: com.fuan.notes.core.ai.SkillTraceCollector,
    ): com.fuan.notes.core.ai.SkillTraceReport {
        val targetTitle = com.fuan.notes.core.vault.VaultPaths.title(document.path).ifEmpty { "当前画布" }
        AiServices.init(context)
        if (!canRunText) {
            return trace.buildReport(skill, targetTitle, "尚未配置大模型", succeeded = false)
        }
        state.finishEditing()
        state.panel = null
        ensureAgent()
        val a = agent ?: return trace.buildReport(skill, targetTitle, "画布控制器未就绪", succeeded = false)
        a.updateIndex(repo.index)
        activeRunUtterance = skill.body
        activeRunIsSkill = true
        val allowed = com.fuan.notes.core.ai.SpatialSkillSandbox.agentToolsFor(
            com.fuan.notes.core.ai.SkillScene.CANVAS,
            skill.sanitizedTools(),
        )
        runner?.stop()
        events.emit(AgentEvent.Busy(true))
        val outcome = try {
            events.emit(AgentEvent.Phase(AgentPhase.UNDERSTANDING))
            a.runWithSkill(skill.body, allowedTools = allowed, trace = trace)
        } finally {
            events.emit(AgentEvent.Busy(false))
        }
        val summary = when (outcome) {
            is AgentOutcome.Completed -> "试跑完成（${trace.usedToolsSnapshot().size} 步工具调用）"
            AgentOutcome.NotFound -> "未找到可操作对象或画布为空"
            AgentOutcome.Stopped -> "试跑已停止"
            AgentOutcome.DidNotHear -> "未执行有效指令"
            AgentOutcome.StepLimit -> "达到步数上限"
            is AgentOutcome.Failed -> "试跑出错"
        }
        return trace.buildReport(skill, targetTitle, summary, succeeded = outcome is AgentOutcome.Completed)
    }

    fun openPhotoIntent(paths: List<String>, nodeIds: List<String> = emptyList()) {
        val validPaths = paths.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (validPaths.isEmpty()) return
        val resolvedNodes = if (nodeIds.isNotEmpty()) nodeIds else {
            document.doc.visibleNodes
                .filter { it.kind == CanvasItemKind.IMAGE && it.file in validPaths }
                .map { it.id }
        }
        photoIntentTarget = validPaths to resolvedNodes
    }

    fun dismissPhotoIntent() {
        photoIntentTarget = null
    }

    /** 照片「AI 读图」工作流：并发预读目标照片并走画布引路光，交 [CanvasAgent] 按用户真实意图处理。 */
    suspend fun runPhotoIntentAndRoute(
        paths: List<String>,
        nodeIds: List<String> = emptyList(),
        userIntent: String,
        onOpenSettings: () -> Unit,
        preReadMap: Map<String, com.fuan.notes.core.ai.VisionResult> = emptyMap(),
        lightboxContext: com.fuan.notes.core.ai.CanvasLightboxPhotoContext? = null,
    ): AgentOutcome? {
        val validPaths = paths.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val intent = userIntent.trim()
        if (validPaths.isEmpty() || intent.isEmpty()) return null
        AiServices.init(context)
        val config = AiServices.config
        val missing = buildList {
            if (!config.isConfigured(AiService.LLM)) add("大模型")
            if (!config.isVisionReady) add("视觉模型")
        }
        if (missing.isNotEmpty()) {
            state.page.notify("请在设置 → AI 服务中配置${missing.joinToString("和")}", "去设置", onOpenSettings)
            return null
        }
        photoIntentTarget = null
        commandBarOpen = false
        state.finishEditing()
        state.panel = null
        if (nodeIds.isNotEmpty()) {
            state.selection = if (nodeIds.size == 1) CanvasSelection.Node(nodeIds.single()) else CanvasSelection.Nodes(nodeIds.toSet())
        }
        val r = ensureAgent()
        val a = agent ?: return null
        a.updateIndex(repo.index)
        events.emit(AgentEvent.Phase(AgentPhase.READING))
        val merged = LinkedHashMap(preReadMap)
        val toRead = validPaths.filter { it !in merged }
        if (toRead.isNotEmpty()) {
            val session = com.fuan.notes.core.ai.VisionReadSession(VaultVisionService.readerFor(repo))
            val outcomes = session.preReadAll(toRead, focus = intent)
            for ((_, out) in outcomes) {
                if (out is com.fuan.notes.core.ai.VisionReadOutcome.Success) {
                    merged[out.path] = out.result
                }
            }
        }
        events.emit(AgentEvent.Phase(AgentPhase.UNDERSTANDING))
        return a.runWithPhotoContext(
            utterance = intent,
            preReadImages = merged,
            lightboxContext = lightboxContext,
        )
    }

    fun runPhotoIntent(
        paths: List<String>,
        nodeIds: List<String> = emptyList(),
        userIntent: String,
        onOpenSettings: () -> Unit,
    ): Job? {
        val validPaths = paths.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (validPaths.isEmpty() || userIntent.trim().isEmpty()) return null
        var job: Job? = null
        CloudAiConsent.runWithConsent(context) {
            if (disposed || !scope.isActive) return@runWithConsent
            job = scope.launch {
                runPhotoIntentAndRoute(paths = validPaths, nodeIds = nodeIds, userIntent = userIntent, onOpenSettings = onOpenSettings)
            }
        }
        return job
    }

    fun stop() {
        isListening = false
        runner?.stop()
        agent?.stop()
    }

    /** 页面离开（切走、关标签）：中断请求、放开编辑锁；已经生效的改动保留，撤销仍可用。 */
    private var disposed = false

    fun dispose() {
        if (disposed) return
        disposed = true
        isListening = false
        runner?.stop()
        agent?.stop()
        val r = runner
        // 退出要挂起（等 Agent 收尾），不随页面的作用域一起取消
        CoroutineScope(Dispatchers.Main).launch { runCatching { r?.exit() } }
        confirmRequest?.second?.complete(false)
        inspectorOpen = false
        commandBarOpen = false
        photoIntentTarget = null
        lastWrittenRequest = null
        lastRename = null
        selfRenaming = false
        document.aiLocked = false
        state.anim.clearMotion()
        state.anim.focus = null
        scope.cancel()
        runCatching { sounds?.release() }
    }

    // —— CanvasActions（Agent 在后台线程调；画布状态只在主线程碰）——

    override suspend fun snapshot(): CanvasSnapshot = withContext(AndroidUiDispatcher.Main) {
        CanvasSnapshot(document.path, document.doc, state.selectedNodeIds, state.view)
    }

    override suspend fun currentDoc(): CanvasDoc = withContext(AndroidUiDispatcher.Main) { document.doc }

    override suspend fun pulse(ids: List<String>) = withContext(AndroidUiDispatcher.Main) {
        val anim = state.anim
        val order = ids.distinct()
        if (order.isEmpty()) return@withContext
        // 约 1 秒亮完：每个亮起、0.35 秒内退下，按顺序错开
        val total = 1.0f
        val each = 0.35f
        val step = if (order.size > 1) (total - each) / (order.size - 1) else 0f
        animate(0f, total, animationSpec = tween((total * 1000).toInt(), easing = LinearEasing)) { t, _ ->
            for ((i, id) in order.withIndex()) {
                val k = (t - i * step) / each
                anim.pulse[id] = if (k <= 0f || k >= 1f) 0f else kotlin.math.sin(k * Math.PI).toFloat()
            }
        }
        anim.pulse.clear()
    }

    override suspend fun focus(ids: List<String>) = withContext(AndroidUiDispatcher.Main) {
        val doc = document.doc
        val bounds = ids.mapNotNull { doc.node(it)?.frame }.reduceOrNull(CanvasRect::union) ?: return@withContext
        state.anim.focus = ids.toSet()
        state.fitTo(bounds, GUIDE_BOTTOM_INSET)
        delay(450)
    }

    override suspend fun write(change: CanvasChange): Boolean = withContext(AndroidUiDispatcher.Main) {
        try {
            if (confirmRequest == null && inspectorOpen) inspectorOpen = false
            val doc = document
            // 这次请求第一次写：内容有没存的改动先存盘，再记下请求前文件的原始字节（撤销时原样写回）
            val before = if (doc.aiStartsNewStep(change.request)) repo.canvasBytesBeforeAi(doc) else null
            val old = doc.doc
            prepare(change, old)
            lastWrittenRequest = change.request
            if (change.kind == CanvasChange.Kind.PLACE) noteWrittenInRequest = change.request
            doc.aiWrite(change.doc, change.request, before)
            Log.i(TAG, "AI 写画布：${change.kind}，移动 ${change.moved.size}、新加 ${change.added.size}、框 ${change.frames.size}、连线 ${change.edges.size}")
            play(change)
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            state.anim.clearMotion()
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "AI 写画布失败：${e.javaClass.simpleName}")
            state.anim.clearMotion()
            false
        }
    }

    override suspend fun renameCanvas(newTitle: String, request: Int): CanvasRenameResult = withContext(AndroidUiDispatcher.Main) {
        if (confirmRequest == null && inspectorOpen) inspectorOpen = false
        val currentPath = document.path
        val suffix = repo.renameSuffix(currentPath).ifEmpty { ".canvas" }
        val cleanTitle = sanitizeRenameTitle(newTitle, suffix)
            ?: return@withContext CanvasRenameResult.Failed("名称无效，未能重命名画布")
        val newFileName = cleanTitle + suffix
        if (newFileName == VaultPaths.fileName(currentPath)) {
            return@withContext CanvasRenameResult.Unchanged
        }
        selfRenaming = true
        try {
            val renamedPath = repo.rename(currentPath, newFileName)
            val prev = lastRename
            val originPath = if (prev != null && prev.request == request && prev.newPath == currentPath) {
                prev.oldPath
            } else {
                currentPath
            }
            lastRename = if (originPath == renamedPath) null else RenameUndoRecord(originPath, renamedPath, request)
            agent?.updateIndex(repo.index)
            Log.i(TAG, "AI 重命名画布：$currentPath -> $renamedPath")
            CanvasRenameResult.Renamed(currentPath, renamedPath)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "AI 重命名画布失败：${e.message}")
            CanvasRenameResult.Failed(e.message ?: "重命名画布失败")
        } finally {
            selfRenaming = false
        }
    }

    override suspend fun finish(request: Int, changed: List<String>) = withContext(AndroidUiDispatcher.Main) {
        state.anim.clearMotion()
        val doc = document.doc
        val bounds = changed.mapNotNull { doc.node(it)?.frame }.reduceOrNull(CanvasRect::union)
        // 改过的对象有一部分不在视野里才动视图，留出引路光的高度
        if (bounds != null && !state.visibleRect.contains(bounds)) state.fitTo(bounds, GUIDE_BOTTOM_INSET)
        val hasDocWrite = lastWrittenRequest == request
        val renameRec = lastRename?.takeIf { it.request == request && document.path == it.newPath }
        val baseTitle = if (noteWrittenInRequest == request) "已写成笔记" else "已整理"
        val title = when {
            hasDocWrite && renameRec != null -> "${baseTitle}并重命名为「${VaultPaths.title(renameRec.newPath)}」"
            renameRec != null -> "已重命名为「${VaultPaths.title(renameRec.newPath)}」"
            else -> baseTitle
        }
        state.page.notify(title, "撤销") {
            when {
                hasDocWrite && document.aiStepOnTop -> state.undo()
                !hasDocWrite && renameRec != null && lastRename == renameRec && document.path == renameRec.newPath ->
                    undoRename(renameRec)
                else -> state.page.notify("画布已被修改，没有撤销", null, null)
            }
        }
    }

    fun onAiDocStepUndone() {
        val rec = lastRename ?: return
        if (rec.request == lastWrittenRequest && document.path == rec.newPath) {
            undoRename(rec, silent = true)
        }
    }

    fun onDocumentRenamed(oldPath: String, newPath: String) {
        agent?.updateIndex(repo.index)
        if (!selfRenaming) {
            val rec = lastRename
            if (rec != null && (rec.newPath == oldPath || rec.newPath.startsWith("$oldPath/"))) {
                lastRename = null
            }
        }
    }

    private fun undoRename(record: RenameUndoRecord, silent: Boolean = false) {
        scope.launch {
            if (lastRename != record || document.path != record.newPath) {
                if (!silent) state.page.notify("画布已被修改，没有撤销", null, null)
                return@launch
            }
            selfRenaming = true
            try {
                val restored = repo.rename(record.newPath, VaultPaths.fileName(record.oldPath))
                if (lastRename == record) lastRename = null
                agent?.updateIndex(repo.index)
                if (!silent) {
                    state.page.notify("已恢复原名「${VaultPaths.title(restored)}」", null, null)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                state.page.notify(e.message ?: "撤销重命名失败", null, null)
            } finally {
                selfRenaming = false
            }
        }
    }

    override suspend fun setTags(change: TagChange): TagChangeResult = withContext(AndroidUiDispatcher.Main) {
        val r = tags.apply(change, repo::aiReadNote, repo::aiWriteNote)
        agent?.updateIndex(repo.index)
        r
    }

    override suspend fun confirm(preview: WritePreview): Boolean = withContext(AndroidUiDispatcher.Main) {
        val d = CompletableDeferred<Boolean>()
        confirmRequest = preview to d
        inspectorOpen = true
        events.emit(AgentEvent.Phase(AgentPhase.DONE))
        try {
            d.await()
        } finally {
            confirmRequest = null
            inspectorOpen = false
        }
    }

    /** 写入新笔记（canvas-ai.md 第 8 节 C4）；失败或同名已存在时返回 null。 */
    override suspend fun createNote(draft: NoteDraft): String? = withContext(AndroidUiDispatcher.Main) {
        try {
            repo.aiCreateNote(draft.path, draft.content).also {
                agent?.updateIndex(repo.index)
                Log.i(TAG, "写新笔记：${draft.path}（来源 ${draft.sources.size} 篇）")
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "写新笔记失败：${e.javaClass.simpleName}")
            null
        }
    }

    fun answerConfirm(ok: Boolean) { confirmRequest?.second?.complete(ok) }

    /** 供技能工坊第 4 步底栏「撤销刚才改动」一键调用。 */
    fun undoLastTrial(): Boolean {
        if (document.aiStepOnTop) {
            state.undo()
            return true
        }
        val renameRec = lastRename?.takeIf { document.path == it.newPath }
        if (renameRec != null) {
            undoRename(renameRec)
            return true
        }
        return false
    }

    // —— 动效（第 3 节「画布上配合的动效」）——

    /** 写进文档之前：把要动的东西先摆在「改之前」的样子，免得新内容闪一下。 */
    private fun prepare(change: CanvasChange, old: CanvasDoc) {
        val anim = state.anim
        anim.clearMotion()
        when (change.kind) {
            CanvasChange.Kind.ORGANIZE -> {
                anim.from = change.moved.mapNotNull { id -> old.node(id)?.let { id to it.frame } }.toMap()
                anim.slide = 0f
                // 旧框（被去掉的、同名沿用但挪了位置的）按旧样子画一层淡出；新框先藏起来
                anim.ghosts = (change.removedFrames + change.frames).mapNotNull { old.node(it) }
                anim.ghostAlpha = if (reduceMotion) 0f else 1f
                for (id in change.frames) anim.alphas[id] = 0f
            }
            CanvasChange.Kind.ADD -> {
                for (id in change.added) anim.alphas[id] = 0f
                anim.from = change.frames.mapNotNull { id -> old.node(id)?.let { id to it.frame } }.toMap()
                anim.slide = 0f
            }
            CanvasChange.Kind.CONNECT -> {
                if (!reduceMotion) for (id in change.edges) { anim.edgeGrow[id] = 0f; anim.labelAlpha[id] = 0f }
            }
            // 新笔记的卡片在落点淡入，同时连线从来源长出（canvas-ai.md 第 3 节）
            CanvasChange.Kind.PLACE -> {
                for (id in change.added) anim.alphas[id] = 0f
                if (!reduceMotion) for (id in change.edges) { anim.edgeGrow[id] = 0f; anim.labelAlpha[id] = 0f }
            }
        }
    }

    private suspend fun play(change: CanvasChange) {
        val anim = state.anim
        when (change.kind) {
            CanvasChange.Kind.ORGANIZE -> if (reduceMotion) {
                // 减弱动态效果：不滑动，被移动的对象淡出、换位置、淡入
                fade(change.moved, 1f, 0f, 150)
                anim.slide = 1f
                for (id in change.frames) anim.alphas[id] = 0f
                coroutineScope {
                    launch { fade(change.moved, 0f, 1f, 250) }
                    launch { fade(change.frames, 0f, 1f, 250) }
                }
            } else {
                // 旧框淡出 0.25 秒 → 对象滑到新位置 0.6 秒（缓入缓出）→ 新框淡入、组名浮现 0.3 秒
                animate(1f, 0f, animationSpec = tween(250)) { v, _ -> anim.ghostAlpha = v }
                anim.ghosts = emptyList()
                animate(0f, 1f, animationSpec = tween(600, easing = FastOutSlowInEasing)) { v, _ -> anim.slide = v }
                fade(change.frames, 0f, 1f, 300)
            }
            CanvasChange.Kind.ADD -> coroutineScope {
                // 新对象在落点淡入；落进的组的框同时撑大
                launch { fade(change.added, 0f, 1f, 300) }
                if (reduceMotion) anim.slide = 1f
                else launch { animate(0f, 1f, animationSpec = tween(300, easing = FastOutSlowInEasing)) { v, _ -> anim.slide = v } }
            }
            CanvasChange.Kind.CONNECT -> if (!reduceMotion) {
                // 连线从起点长向终点（约 0.4 秒），标注随后淡入
                animate(0f, 1f, animationSpec = tween(400, easing = FastOutSlowInEasing)) { v, _ -> for (id in change.edges) anim.edgeGrow[id] = v }
                animate(0f, 1f, animationSpec = tween(200)) { v, _ -> for (id in change.edges) anim.labelAlpha[id] = v }
            }
            CanvasChange.Kind.PLACE -> coroutineScope {
                // 卡片在落点淡入（约 0.45 秒），连线同时从来源长出（约 0.4 秒）
                launch { fade(change.added, 0f, 1f, if (reduceMotion) 300 else 450) }
                if (!reduceMotion && change.edges.isNotEmpty()) {
                    launch {
                        animate(0f, 1f, animationSpec = tween(400, easing = FastOutSlowInEasing)) { v, _ -> for (id in change.edges) anim.edgeGrow[id] = v }
                        animate(0f, 1f, animationSpec = tween(200)) { v, _ -> for (id in change.edges) anim.labelAlpha[id] = v }
                    }
                }
            }
        }
        anim.clearMotion()
    }

    private suspend fun fade(ids: List<String>, from: Float, to: Float, ms: Int) {
        if (ids.isEmpty()) return
        animate(from, to, animationSpec = tween(ms)) { v, _ -> for (id in ids) state.anim.alphas[id] = v }
    }

    companion object {
        fun reduceMotionSetting(context: Context): Boolean = runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
}
