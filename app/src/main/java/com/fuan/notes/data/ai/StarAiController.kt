package com.fuan.notes.data.ai

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fuan.notes.core.ai.AgentEvent
import com.fuan.notes.core.ai.AgentEventHub
import com.fuan.notes.core.ai.AgentOutcome
import com.fuan.notes.core.ai.AgentPhase
import com.fuan.notes.core.ai.CanvasUndoJournal
import com.fuan.notes.core.ai.CanvasWrite
import com.fuan.notes.core.ai.JevJudge
import com.fuan.notes.core.ai.NoteDraft
import com.fuan.notes.core.ai.OpenAiChatModel
import com.fuan.notes.core.ai.SkillAuthorModel
import com.fuan.notes.core.ai.SkillScene
import com.fuan.notes.core.ai.SkillTraceCollector
import com.fuan.notes.core.ai.SkillTraceReport
import com.fuan.notes.core.ai.SpatialSkill
import com.fuan.notes.core.ai.SpatialSkillSandbox
import com.fuan.notes.core.ai.SpeechHotwords
import com.fuan.notes.core.ai.SpeechSession
import com.fuan.notes.core.ai.StarAgent
import com.fuan.notes.core.ai.StarMapActions
import com.fuan.notes.core.ai.StarQuickPrompts
import com.fuan.notes.core.ai.StarScript
import com.fuan.notes.core.ai.StarScriptPlayer
import com.fuan.notes.core.ai.TagChange
import com.fuan.notes.core.ai.TagChangeResult
import com.fuan.notes.core.ai.TagUndoJournal
import com.fuan.notes.core.ai.UtteranceEndpointer
import com.fuan.notes.core.ai.VoiceAgentRunner
import com.fuan.notes.data.VaultRepository
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 星图 AI 的 App 侧薄壳（visionOS `StarAIController`）：把麦克风、AI 配置、仓库索引接到 core 的 [VoiceAgentRunner] / [StarAgent]，
 * 给星图暴露 Compose 状态与几个方法。一个星图会话建一个，退出星图时 [exitStarMap]。
 *
 * 星图要做的：
 * 1. 实现 [StarMapActions]（`setTags` 里调 [applyTags] 再播「标签名浮出」，`createNote` 里调 [createNote] 再播「新星诞生」）；
 * 2. 左手面板「语音」按钮：[pressVoice]；标题按 [isBusy] 显示「语音 / 停止」；`!isAvailable` 置灰并提示「在设置 → AI 服务中配置」；
 *    [microphoneDenied] 时提示去系统设置打开麦克风；「撤销」按钮在 [canUndoTags] 时出现，点了调 [undoTags]；
 * 3. 引路光：订阅 [events]（`events.stream()`），喂给 `GuideLightMachine.handle`，每帧 `tick`；
 * 4. 退出星图：[exitStarMap]。
 */
class StarAiController(
    private val context: Context,
    private val actions: StarMapActions,
    private val repo: VaultRepository,
) {
    val events = AgentEventHub()
    // 兜底：剧本 / 一句话运行里星图实现抛出的异常只记日志，不让应用崩溃
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, e -> Log.e(TAG, "星图 AI 出错：${e.javaClass.simpleName}") },
    )
    private val journal = TagUndoJournal()
    /** 一次请求里 AI 对画布的写入（「已存为画布 / 已加入」小卡的「撤销」一起撤回）。 */
    private val canvasJournal = CanvasUndoJournal()

    /** 语音按钮在忙（听 / 识别 / 运行 / 剧本）：「语音」↔「停止」。 */
    var isBusy by mutableStateOf(false)
        private set
    /** 正在录音等待用户说完或点击发送。 */
    var isListening by mutableStateOf(false)
        private set
    /** 引路光此刻的阶段（调试、简单界面用；完整形态由 GuideLightMachine 给）。 */
    var phase by mutableStateOf(AgentPhase.IDLE)
        private set
    var audioLevel by mutableDoubleStateOf(0.0)
        private set
    /** 点了语音但没有麦克风权限。 */
    var microphoneDenied by mutableStateOf(false)
        private set
    /** 这次请求改过标签，可以撤销（下一次请求开始或退出星图时收起）。 */
    var canUndoTags by mutableStateOf(false)
        private set

    data class StarSuccessfulRun(val utterance: String, val usedTools: List<String>, val summary: String)

    var lastSuccessfulRun by mutableStateOf<StarSuccessfulRun?>(null)
        private set
    private var activeRunUtterance: String? = null
    private var activeRunIsSkill: Boolean = false
    private val activeRunTools = ArrayList<String>()
    private var activeReflectionSummary: String? = null

    /** 三项 AI 服务都配齐（读 [AiServices]，Compose 会跟着刷新）。 */
    val isAvailable: Boolean get() = AiServices.isReady

    private val agent: StarAgent
    private val runner: VoiceAgentRunner
    private var script: Job? = null
    private val onCanvasUndoneCallback: (String) -> Unit = { path -> canvasJournal.forget(path) }

    init {
        AiServices.init(context)
        VoicePrefs.init(context)
        val config = AiServices.config
        // 画布里的「撤销」撤掉了 AI 的那一步：小卡的「撤销」不再生效（同一步只能用一次，canvas-ai.md 第 6 节）
        repo.onAiCanvasUndone = onCanvasUndoneCallback
        agent = StarAgent(OpenAiChatModel(config), JevJudge(config), actions, repo.index, events = events)
        // 热词在建会话时取一次（与 visionOS 相同的已知项：会话里新建的笔记标题要到下次进星图才进热词）
        val hotwords = SpeechHotwords.from(repo.index)
        runner = VoiceAgentRunner(agent, events) {
            SpeechSession(config, hotwords, events, endpointing = UtteranceEndpointer.Tuning(mode = VoicePrefs.endMode))
        }
        scope.launch {
            events.stream().collect { e ->
                when (e) {
                    is AgentEvent.Busy -> {
                        isBusy = e.busy
                        isListening = e.busy && runner.state == VoiceAgentRunner.State.LISTENING
                    }
                    is AgentEvent.Phase -> {
                        phase = e.phase
                        isListening = !e.phase.isTerminal && runner.state == VoiceAgentRunner.State.LISTENING
                    }
                    is AgentEvent.AudioLevel -> audioLevel = e.level
                    is AgentEvent.RequestStarted -> {
                        canUndoTags = false
                        activeRunTools.clear()
                        activeReflectionSummary = null
                    }
                    is AgentEvent.ToolStarted -> {
                        activeRunTools += e.tool.raw
                    }
                    is AgentEvent.Reflection -> {
                        activeReflectionSummary = e.text
                    }
                    is AgentEvent.Finished -> {
                        val u = activeRunUtterance ?: if (!activeRunIsSkill && activeRunTools.isNotEmpty()) {
                            "星图探索（${activeRunTools.distinct().joinToString("、")}）"
                        } else null
                        if (!activeRunIsSkill && u != null && e.outcome is AgentOutcome.Completed && activeRunTools.isNotEmpty()) {
                            lastSuccessfulRun = StarSuccessfulRun(
                                utterance = u,
                                usedTools = activeRunTools.distinct(),
                                summary = activeReflectionSummary ?: "星图探索完成（${activeRunTools.distinct().size} 项工具）",
                            )
                        }
                        activeRunUtterance = null
                        activeRunIsSkill = false
                    }
                    else -> Unit
                }
            }
        }
    }

    /** 左手面板 / 随身面板的「语音」：空闲时开始听，说话中再点 = 发送提交，识别 / 运行中点 = 停止。 */
    fun pressVoice() {
        if (script?.isActive == true) {
            stop()
            return
        }
        when (runner.state) {
            VoiceAgentRunner.State.LISTENING -> {
                isListening = false
                runner.press({ MicrophoneCapture.open(context) }, {})
                return
            }
            VoiceAgentRunner.State.RECOGNIZING, VoiceAgentRunner.State.RUNNING -> {
                stop()
                return
            }
            VoiceAgentRunner.State.IDLE -> Unit
        }
        if (!isAvailable) return
        stopScript()
        microphoneDenied = !MicrophoneCapture.granted(context)
        if (microphoneDenied) {
            MicrophoneCapture.requestPermission(context)
            return
        }
        runner.press(audio = { MicrophoneCapture.open(context) }, stopAudio = {})
    }

    /** 固定使用发起操作的卡片路径，多卡并排时也能指定正确的来源。 */
    fun exploreRelated(path: String) {
        if (isAvailable && !isBusy) {
            run(StarQuickPrompts.exploreRelated(path), excludeOnboarding = true)
        }
    }

    fun inspireFollowUp(path: String) {
        if (isAvailable && !isBusy) {
            run(StarQuickPrompts.inspireFollowUp(path), excludeOnboarding = true)
        }
    }

    fun buildContextCanvas(path: String) {
        if (isAvailable && !isBusy) {
            run(StarQuickPrompts.buildContextCanvas(path), excludeOnboarding = true)
        }
    }

    fun summarizeRecentFocus() {
        if (!isAvailable || isBusy) return
        StarQuickPrompts.summarizeRecentFocus(repo.index)?.let { run(it, excludeOnboarding = true) }
    }

    fun findTodosAndPlans() {
        if (!isAvailable || isBusy) return
        StarQuickPrompts.findTodosAndPlans(repo.index)?.let { run(it, excludeOnboarding = true) }
    }

    fun discoverHiddenLinks(selectedPath: String? = null) {
        if (!isAvailable || isBusy) return
        StarQuickPrompts.discoverHiddenLinks(repo.index, selectedPath)?.let { run(it, excludeOnboarding = true) }
    }

    fun sparkCrossDomainIdea() {
        if (!isAvailable || isBusy) return
        StarQuickPrompts.sparkCrossDomainIdea(repo.index)?.let { run(it, excludeOnboarding = true) }
    }

    /** 与语音共用同一个星图会话。 */
    fun run(text: String, excludeOnboarding: Boolean = false) {
        stopScript()
        activeRunUtterance = text
        activeRunIsSkill = false
        scope.launch { runner.run(text, excludeOnboarding) }
    }

    /** 在星图控制台直接点选已保存的星图技能。 */
    fun launchSkill(skill: SpatialSkill) {
        if (!isAvailable || isBusy) return
        stopScript()
        activeRunUtterance = skill.body
        activeRunIsSkill = true
        val allowed = SpatialSkillSandbox.agentToolsFor(SkillScene.STAR_MAP, skill.sanitizedTools())
        runner.stop()
        scope.launch {
            events.emit(AgentEvent.Busy(true))
            try {
                events.emit(AgentEvent.Phase(AgentPhase.UNDERSTANDING))
                agent.runWithSkill(skill.body, allowedTools = allowed, trace = null, excludeOnboarding = true)
            } finally {
                events.emit(AgentEvent.Busy(false))
            }
        }
    }

    /** 从实验室「去星图试跑」发起接力试跑，执行完回传 Trace。 */
    suspend fun runSkillSuspend(skill: SpatialSkill, trace: SkillTraceCollector): SkillTraceReport {
        stopScript()
        activeRunUtterance = skill.body
        activeRunIsSkill = true
        val allowed = SpatialSkillSandbox.agentToolsFor(SkillScene.STAR_MAP, skill.sanitizedTools())
        runner.stop()
        events.emit(AgentEvent.Busy(true))
        val outcome = try {
            events.emit(AgentEvent.Phase(AgentPhase.UNDERSTANDING))
            agent.runWithSkill(skill.body, allowedTools = allowed, trace = trace, excludeOnboarding = true)
        } finally {
            events.emit(AgentEvent.Busy(false))
        }
        val summary = when (outcome) {
            is AgentOutcome.Completed -> "星图试跑完成（${trace.usedToolsSnapshot().size} 步工具调用）"
            AgentOutcome.NotFound -> "未找到相关笔记"
            AgentOutcome.Stopped -> "试跑已停止"
            AgentOutcome.DidNotHear -> "未执行有效指令"
            AgentOutcome.StepLimit -> "达到步数上限"
            is AgentOutcome.Failed -> "试跑出错"
        }
        return trace.buildReport(skill, "全空间星图", summary, succeeded = outcome is AgentOutcome.Completed)
    }

    /** 在星图内将刚跑顺的一轮对话后台提炼为星图技能并落盘，不打断沉浸体验。 */
    fun captureLastRunAsSkill(onDone: (Boolean, String) -> Unit) {
        val last = lastSuccessfulRun ?: run {
            onDone(false, "暂无可保存的 AI 操作记录")
            return
        }
        AiServices.init(context)
        val cfg = AiServices.config
        if (!cfg.isConfigured(com.fuan.notes.core.ai.AiService.LLM)) {
            onDone(false, "请先在设置中配置大模型")
            return
        }
        scope.launch {
            runCatching {
                val out = withContext(Dispatchers.IO) {
                    SkillAuthorModel(OpenAiChatModel(cfg)).captureFromInteraction(
                        scene = SkillScene.STAR_MAP,
                        utterance = last.utterance,
                        usedTools = last.usedTools,
                        outcomeSnippet = last.summary,
                        index = repo.index,
                    )
                }
                repo.saveSkill(out.skill)
            }.onSuccess { saved ->
                onDone(true, "已存为星图技能「${saved.name}」")
            }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) throw e
                onDone(false, e.message ?: "保存技能失败")
            }
        }
    }

    /** 停止 AI / 剧本（已完成的动画保留，未确认的预览卡由星图收起）。 */
    fun stop() {
        isListening = false
        stopScript()
        runner.stop()
        agent.stop()
    }

    /** 剧本模式（开发版）：按写好的步骤跑，不联网、不需要 AI 服务。 */
    fun runScript(kind: StarScript.Kind) {
        runner.stop()
        stopScript()
        val player = StarScriptPlayer(actions, events, repo.index)
        script = scope.launch { player.play(StarScript.make(kind)) }
    }

    private fun stopScript() {
        script?.cancel()
        script = null
    }

    // —— 给 StarMapActions 的实现用 ——

    /** 改标签：读写真文件（保持换行与 BOM、开着的文档同步），记进撤销记录。播「标签名浮出」由星图在这之后做。 */
    suspend fun applyTags(change: TagChange): TagChangeResult = withContext(Dispatchers.Main) {
        // 仓库只在主线程用（打开中的文档表不是线程安全的）；Agent 是在后台线程调星图的
        val r = journal.apply(change, repo::aiReadNote, repo::aiWriteNote)
        canUndoTags = journal.canUndo
        agent.updateIndex(repo.index)
        Log.i(TAG, "改标签：${r.changed.size} 篇，没能改 ${r.skipped.size} 篇")
        r
    }

    /** 面板「撤销」：撤回这次请求里的全部标签改动（期间被别处改过的那篇不撤）。 */
    suspend fun undoTags(): Pair<List<String>, List<String>> = withContext(Dispatchers.Main) {
        val r = journal.undo(repo::aiReadNote, repo::aiWriteNote)
        canUndoTags = false
        agent.updateIndex(repo.index)
        r
    }

    /** 写入合成的新笔记（路径、正文已在 [NoteDraft] 里算好）；失败返回 null。播「新星诞生」由星图做。 */
    suspend fun createNote(draft: NoteDraft): String? = withContext(Dispatchers.Main) {
        try {
            repo.aiCreateNote(draft.path, draft.content).also { agent.updateIndex(repo.index) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "新建笔记失败：${e.javaClass.simpleName}")
            null
        }
    }

    /** AI 写画布（新建或整份覆盖），记进这次请求的撤销记录；失败返回 false。 */
    suspend fun writeCanvas(w: CanvasWrite): Boolean = withContext(Dispatchers.Main) {
        try {
            canvasJournal.apply(w, repo::aiReadCanvas) { p, d -> repo.aiWriteCanvas(p, d, w.request) }
            agent.updateIndex(repo.index)
            Log.i(TAG, "AI 写画布：${w.path}（${w.data.size} 字节）")
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "AI 写画布失败：${w.path} ${e.javaClass.simpleName}")
            false
        }
    }

    /** 小卡「撤销」：新建的画布移进废纸篓，加入已有画布的那次改动逐字节写回；期间被别处改过的不撤。 */
    suspend fun undoCanvas(): CanvasUndoJournal.UndoResult = withContext(Dispatchers.Main) {
        val r = canvasJournal.undo(repo::aiReadCanvas, { p, d -> repo.aiWriteCanvas(p, d, null) }, repo::aiDeleteCanvas)
        agent.updateIndex(repo.index)
        Log.i(TAG, "撤销画布：$r")
        r
    }

    /** 仓库索引变了（别处改了文件）时调用，让 AI 看到最新的笔记。 */
    fun refreshIndex() = agent.updateIndex(repo.index)

    /** 退出星图：中断、清空对话与撤销记录。 */
    suspend fun exitStarMap() {
        isListening = false
        stopScript()
        runner.exit()
        journal.clear()
        canvasJournal.clear()
        if (repo.onAiCanvasUndone === onCanvasUndoneCallback) {
            repo.onAiCanvasUndone = {}
        }
        canUndoTags = false
        scope.cancel()
    }

    private companion object {
        const val TAG = "FuanAI"
    }
}
