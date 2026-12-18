package com.fuan.notes.ui.note

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.fuan.notes.core.ai.*
import com.fuan.notes.core.editor.EditState
import com.fuan.notes.core.editor.TextRebase
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.data.SoundPrefs
import com.fuan.notes.data.ai.AiServices
import com.fuan.notes.data.ai.CloudAiConsent
import com.fuan.notes.data.ai.MicrophoneCapture
import com.fuan.notes.data.ai.VaultVisionService
import com.fuan.notes.data.ai.VoicePrefs
import com.fuan.notes.ui.common.GuideClock
import com.fuan.notes.ui.common.GuideLightDriver
import com.fuan.notes.ui.page.PageState
import kotlinx.coroutines.*

/** 右侧纯展示面板里保留的结构化结果条目（问答或找笔记候选，最多 5 轮）。 */
internal data class NoteAiInspectorItem(
    val id: Long,
    val utterance: String,
    val result: NoteAiResult,
)

/** 最近一次非技能触发且成功执行的笔记 AI 记录，供「✨ 存为技能」一键提炼。 */
internal data class NoteSuccessfulRun(
    val utterance: String,
    val usedTools: List<String>,
    val summary: String,
)

internal fun appendInspectorItem(
    items: MutableList<NoteAiInspectorItem>,
    nextId: Long,
    utterance: String,
    result: NoteAiResult,
    maxCount: Int = 5,
): NoteAiInspectorItem {
    val item = NoteAiInspectorItem(nextId, utterance, result)
    items.add(item)
    while (items.size > maxCount) items.removeAt(0)
    return item
}

/** 唤出指令胶囊前冻结的正文选区快照（基于源文本 UTF-16 坐标，支持文本微调后按位移重定位）。 */
internal data class PinnedNoteSelection(
    val range: TextRange,
    val snapshotText: String,
) {
    fun resolveRange(currentText: String): TextRange? {
        val raw = if (currentText == snapshotText) {
            range
        } else {
            val s = TextRebase.rebase(snapshotText, currentText, range.start)
            val e = TextRebase.rebase(snapshotText, currentText, range.end)
            TextRange(s, e)
        }
        val s = raw.start.coerceIn(0, currentText.length)
        val e = raw.end.coerceIn(0, currentText.length)
        return if (s == e) null else TextRange(s, e)
    }

    fun resolveNoteRange(currentText: String): NoteRange? =
        resolveRange(currentText)?.let { NoteRange(minOf(it.start, it.end), maxOf(it.start, it.end)) }

    companion object {
        fun capture(value: TextFieldValue): PinnedNoteSelection? {
            val s = value.selection.start.coerceIn(0, value.text.length)
            val e = value.selection.end.coerceIn(0, value.text.length)
            if (s == e) return null
            return PinnedNoteSelection(TextRange(s, e), value.text)
        }
    }
}

internal fun noteCommandBarPlaceholder(pinned: PinnedNoteSelection?, currentText: String): String {
    val range = pinned?.resolveNoteRange(currentText) ?: return "输入笔记指令或提问…"
    val count = currentText.codePointCount(range.start, range.end)
    return "针对已选 ${count} 字输入指令…"
}

internal fun resolveNoteAiFocus(
    path: String,
    text: String,
    pinned: PinnedNoteSelection?,
    currentSelection: TextRange,
    editing: Boolean,
    visibleOffset: Int,
): Pair<PinnedNoteSelection?, NoteFocus> {
    val effectivePinned = pinned ?: PinnedNoteSelection.capture(TextFieldValue(text, currentSelection))
    val s = currentSelection.start.coerceIn(0, text.length)
    val e = currentSelection.end.coerceIn(0, text.length)
    val selection = effectivePinned?.resolveNoteRange(text)
        ?: NoteRange(minOf(s, e), maxOf(s, e)).takeIf { it.start != it.end }
    val caret = (selection?.end ?: maxOf(s, e)).takeIf { editing }
    return effectivePinned to NoteFocus(path, text, selection, caret, visibleOffset)
}

internal class NoteAiController(
    private val page: PageState,
    private val editor: EditorController,
) : GuideLightDriver {
    private enum class LastAiUndoKind { PATCH, RENAME }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val requests = NoteAiRequests()
    private val journal = NoteAiJournal()
    private val history = ArrayDeque<Pair<String, String>>()
    private var candidates = emptyList<NoteCandidate>()
    private var runner: VoiceAgentRunner? = null
    private var eventJob: Job? = null
    private var citationJob: Job? = null
    private var citationHighlightJob: Job? = null
    private var createJob: Job? = null
    private var undoRenameJob: Job? = null
    private var lastRename: RenameUndoRecord? = null
    private var lastUndoKind: LastAiUndoKind? = null
    private var selfRenaming = false
    private var runningExpectedPath: String? = null
    private var nextInspectorId = 1L
    private var work by mutableStateOf(VoiceAgentRunner.State.IDLE)

    val events = AgentEventHub()
    override val machine = GuideLightMachine()
    override var reduceMotion: Boolean = page.context?.let(::reduceMotionSetting) ?: false
    override var finishReach: GuideVec by mutableStateOf(GuideVec(0f, 0.4f, 0f))
        private set

    private val soundIds = HashMap<GuideLightCue, Int>()
    private val sounds: SoundPool? = page.context?.let { ctx ->
        var createdPool: SoundPool? = null
        runCatching {
            SoundPrefs.init(ctx)
            SoundPool.Builder().setMaxStreams(2)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build())
                .build()
                .also { pool ->
                    createdPool = pool
                    for ((cue, name) in listOf(GuideLightCue.APPEAR_SOUND to "guide-appear", GuideLightCue.DONE_SOUND to "guide-done")) {
                        runCatching { ctx.assets.openFd("sounds/$name.wav").use { soundIds[cue] = pool.load(it, 1) } }
                    }
                }
        }.onFailure {
            runCatching { createdPool?.release() }
        }.getOrNull()
    }

    /** 右侧纯展示面板是否展开。 */
    var inspectorOpen by mutableStateOf(false)
    /** 底部单行文字「指令胶囊」是否展开。 */
    var commandBarOpen by mutableStateOf(false)
        private set
    /** 最近一次在当前笔记拍摄并插入的图片路径（供错过 8 秒提示条后继续使用）。 */
    var recentCapturedImages by mutableStateOf<List<String>>(emptyList())
    /** 正在打开的底部「照片 AI 读图意图胶囊」目标图片路径。 */
    var photoIntentTarget by mutableStateOf<List<String>?>(null)
    /** 唤出指令胶囊时冻结的编辑器选区快照（避免失焦丢失上下文与高亮）。 */
    var pinnedSelection by mutableStateOf<PinnedNoteSelection?>(null)
        private set
    /** 取消胶囊并回填选区后递增，驱动编辑框在下一帧恢复焦点。 */
    internal var restoreEditorFocusNonce by mutableIntStateOf(0)
        private set
    /** 原位浮条：是否展开对比删除线原文。 */
    var showDiffOriginal by mutableStateOf(false)
    /** 当前聚焦的改动序号（0-based）。 */
    var activeChangeIndex by mutableIntStateOf(0)
        private set
    /** 拟修改的标签草稿（含移除标签时在属性区原位展示红/绿胶囊）。 */
    var pendingTagDiff by mutableStateOf<Pair<List<String>, List<String>>?>(null)
        private set
    /** 点击同篇笔记出处后短暂高亮定位的位置。 */
    var citationHighlightOffset by mutableStateOf<Int?>(null)
        private set

    val inspectorItems = mutableStateListOf<NoteAiInspectorItem>()
    var selectedInspectorId by mutableStateOf<Long?>(null)
    val selectedInspectorItem: NoteAiInspectorItem?
        get() = inspectorItems.firstOrNull { it.id == selectedInspectorId } ?: inspectorItems.lastOrNull()

    var draft by mutableStateOf<NoteAiJournal.Draft?>(null)
        private set
    var canUndo by mutableStateOf(false)
        private set
    var pendingNewNote by mutableStateOf<NoteDraft?>(null)
        private set
    var createdNotePath by mutableStateOf<String?>(null)
        private set
    var creatingNewNote by mutableStateOf(false)
        private set
    var lastSuccessfulRun by mutableStateOf<NoteSuccessfulRun?>(null)
        private set

    val busy get() = work != VoiceAgentRunner.State.IDLE
    val listening get() = work == VoiceAgentRunner.State.LISTENING
    val changeNumber get() = activeChangeIndex + 1
    val patch get() = draft?.patch?.takeIf { it.source == editor.doc.text }
    val hasInspectorContent get() = pendingNewNote != null || inspectorItems.isNotEmpty()

    private val observer: (String) -> Unit = { text -> journal.documentChanged(text); refresh() }

    init {
        editor.doc.textObservers.add(observer)
    }

    fun openCommandBar() {
        if (commandBarOpen) return
        editor.syncFromDocument()
        pinnedSelection = PinnedNoteSelection.capture(editor.value)
        commandBarOpen = true
    }

    fun dismissCommandBar(restoreFocus: Boolean = true) {
        if (!commandBarOpen) return
        val saved = pinnedSelection
        commandBarOpen = false
        pinnedSelection = null
        if (restoreFocus) {
            saved?.resolveRange(editor.value.text)?.let { restored ->
                editor.value = editor.value.copy(selection = restored)
            }
            restoreEditorFocusNonce++
        }
    }

    fun toggleCommandBar() {
        if (commandBarOpen) dismissCommandBar(restoreFocus = true) else openCommandBar()
    }

    fun clearPinnedSelection() {
        pinnedSelection = null
    }

    fun commandBarPlaceholder(): String = noteCommandBarPlaceholder(pinnedSelection, editor.value.text)

    fun press(context: Context) {
        val savedPinned = pinnedSelection
        dismissCommandBar(restoreFocus = false)
        when (runner?.state) {
            VoiceAgentRunner.State.LISTENING -> {
                runner?.press({ MicrophoneCapture.open(context) }, {})
                return
            }
            VoiceAgentRunner.State.RECOGNIZING, VoiceAgentRunner.State.RUNNING -> {
                stop()
                return
            }
            else -> Unit
        }
        CloudAiConsent.runWithConsent(context) {
            if (!scope.isActive || page.editor !== editor) return@runWithConsent
            AiServices.init(context)
            VoicePrefs.init(context)
            SoundPrefs.init(context)
            val config = AiServices.config
            if (!config.isConfigured(AiService.LLM) || !config.isConfigured(AiService.SPEECH)) {
                page.notify("请在设置 → AI 服务中配置大模型和语音识别", null, null)
                return@runWithConsent
            }
            if (!MicrophoneCapture.granted(context)) {
                MicrophoneCapture.requestPermission(context)
                page.notify("需要麦克风权限才能录音", null, null)
                return@runWithConsent
            }
            val voice = start(OpenAiChatModel(config), pinnedSelection = savedPinned) { ev ->
                SpeechSession(config, SpeechHotwords.from(page.repo.index), ev, endpointing = UtteranceEndpointer.Tuning(mode = VoicePrefs.endMode))
            }
            photoIntentTarget = null
            voice.press({ MicrophoneCapture.open(context) }, {})
        }
    }

    /** 通过独立单行「指令胶囊」直接发送纯文本指令（仅需配置大模型 LLM）。 */
    fun runText(context: Context, rawText: String) {
        val text = rawText.trim()
        val saved = pinnedSelection
        commandBarOpen = false
        pinnedSelection = null
        if (text.isEmpty()) {
            return
        }
        CloudAiConsent.runWithConsent(context) {
            if (!scope.isActive || page.editor !== editor) return@runWithConsent
            AiServices.init(context)
            VoicePrefs.init(context)
            SoundPrefs.init(context)
            val config = AiServices.config
            if (!config.isConfigured(AiService.LLM)) {
                page.notify("请在设置 → AI 服务中配置大模型", null, null)
                return@runWithConsent
            }
            val voice = start(OpenAiChatModel(config), pinnedSelection = saved) { ev ->
                SpeechSession(config, SpeechHotwords.from(page.repo.index), ev, endpointing = UtteranceEndpointer.Tuning(mode = VoicePrefs.endMode))
            }
            scope.launch {
                events.emit(AgentEvent.Phase(AgentPhase.UNDERSTANDING))
                voice.run(text)
            }
        }
    }

    /** 右栏一键触发已保存的笔记技能。 */
    fun launchSkill(context: Context, skill: SpatialSkill) {
        val savedPinned = pinnedSelection
        dismissCommandBar(restoreFocus = false)
        CloudAiConsent.runWithConsent(context) {
            if (!scope.isActive || page.editor !== editor) return@runWithConsent
            AiServices.init(context)
            VoicePrefs.init(context)
            SoundPrefs.init(context)
            val config = AiServices.config
            if (!config.isConfigured(AiService.LLM)) {
                page.notify("请在设置 → AI 服务中配置大模型", null, null)
                return@runWithConsent
            }
            val collector = SkillTraceCollector(skill.sanitizedTools().toSet())
            val voice = start(
                model = OpenAiChatModel(config),
                pinnedSelection = savedPinned,
                allowedTools = skill.sanitizedTools().toSet(),
                trace = collector,
                isSkillRun = true,
            ) { ev ->
                SpeechSession(config, SpeechHotwords.from(page.repo.index), ev, endpointing = UtteranceEndpointer.Tuning(mode = VoicePrefs.endMode))
            }
            scope.launch {
                events.emit(AgentEvent.Phase(AgentPhase.UNDERSTANDING))
                voice.run(skill.body)
            }
        }
    }

    /** 供独立「技能实验室」跨窗挂起试跑当前笔记并返回真实 Tool Trace。 */
    suspend fun runSkill(context: Context, skill: SpatialSkill, trace: SkillTraceCollector): SkillTraceReport {
        val targetTitle = VaultPaths.title(editor.doc.path).ifEmpty { "当前笔记" }
        AiServices.init(context)
        VoicePrefs.init(context)
        SoundPrefs.init(context)
        val config = AiServices.config
        if (!config.isConfigured(AiService.LLM)) {
            return trace.buildReport(skill, targetTitle, "尚未配置大模型", succeeded = false)
        }
        val voice = start(
            model = OpenAiChatModel(config),
            pinnedSelection = pinnedSelection,
            allowedTools = skill.sanitizedTools().toSet(),
            trace = trace,
            isSkillRun = true,
        ) { ev ->
            SpeechSession(config, SpeechHotwords.from(page.repo.index), ev, endpointing = UtteranceEndpointer.Tuning(mode = VoicePrefs.endMode))
        }
        events.emit(AgentEvent.Phase(AgentPhase.UNDERSTANDING))
        val outcome = voice.runAndReturn(skill.body)
        val summary = when (outcome) {
            is AgentOutcome.Completed -> "试跑完成（${trace.usedToolsSnapshot().size} 步工具调用）"
            AgentOutcome.NotFound -> "未产生改动或被白名单拦截"
            AgentOutcome.Stopped -> "试跑已停止"
            AgentOutcome.DidNotHear -> "未执行有效指令"
            AgentOutcome.StepLimit -> "达到步数上限"
            is AgentOutcome.Failed -> "试跑出错"
        }
        return trace.buildReport(skill, targetTitle, summary, succeeded = outcome is AgentOutcome.Completed)
    }

    fun openPhotoIntent(paths: List<String>) {
        val clean = paths.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (clean.isEmpty()) return
        dismissCommandBar(restoreFocus = false)
        photoIntentTarget = clean
    }

    fun dismissPhotoIntent() {
        photoIntentTarget = null
    }

    /** 插入从灯箱导出的文字或图文到当前笔记，并附带单步撤销提示。 */
    fun insertPhotoMarkdownWithUndo(markdown: String, editing: Boolean) {
        val clean = markdown.trim()
        if (clean.isEmpty()) return
        editor.syncFromDocument()
        if (editing) {
            editor.insert("\n$clean\n")
        } else {
            editor.apply { st ->
                val trimmed = st.text.trimEnd('\r', '\n')
                val updated = if (trimmed.isEmpty()) clean else "$trimmed\n\n$clean"
                EditState(updated, updated.length, updated.length)
            }
        }
        scope.launch { page.repo.save(editor.doc) }
        page.notify("已插入当前笔记", "撤销") { editor.undo() }
    }

    /**
     * 照片「AI 读图」工作流（拍后提示条 / AI 侧栏入口 / 从笔记点开灯箱共用）：
     * 先并发预读目标照片并走窗口级引路光，再把用户真实意图连同预读结果交 [NoteAiModel] 执行。
     */
    suspend fun runPhotoIntentAndRoute(
        context: Context,
        paths: List<String>,
        userIntent: String,
        onOpenSettings: () -> Unit,
        preReadMap: Map<String, VisionResult> = emptyMap(),
        fromLightbox: Boolean = false,
        onCloseLightbox: () -> Unit = {},
    ): com.fuan.notes.ui.photo.PhotoHostRouteResult {
        val validPaths = paths.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val intent = userIntent.trim()
        if (validPaths.isEmpty() || intent.isEmpty()) {
            return com.fuan.notes.ui.photo.PhotoHostRouteResult.Error("请先说明想如何处理照片")
        }
        AiServices.init(context)
        VoicePrefs.init(context)
        SoundPrefs.init(context)
        val config = AiServices.config
        val missing = buildList {
            if (!config.isConfigured(AiService.LLM)) add("大模型")
            if (!config.isVisionReady) add("视觉模型")
        }
        if (missing.isNotEmpty()) {
            page.notify("请在设置 → AI 服务中配置${missing.joinToString("和")}", "去设置", onOpenSettings)
            return com.fuan.notes.ui.photo.PhotoHostRouteResult.Error("请在设置 → AI 服务中配置${missing.joinToString("和")}")
        }

        val saved = pinnedSelection
        commandBarOpen = false
        photoIntentTarget = null
        val voice = start(
            model = OpenAiChatModel(config),
            pinnedSelection = saved,
            recentImages = if (fromLightbox) emptyList() else recentCapturedImages,
            preReadSupplier = {
                val merged = LinkedHashMap(preReadMap)
                val toRead = validPaths.filter { it !in merged }
                if (toRead.isNotEmpty()) {
                    events.emit(AgentEvent.Phase(AgentPhase.READING))
                    val session = VisionReadSession(VaultVisionService.readerFor(page.repo))
                    val outcomes = session.preReadAll(toRead, focus = intent)
                    for ((_, out) in outcomes) {
                        if (out is VisionReadOutcome.Success) {
                            merged[out.path] = out.result
                        }
                    }
                }
                merged
            },
            lightboxImage = if (fromLightbox) validPaths.firstOrNull() else null,
            fromLightbox = fromLightbox,
            onBeforeHostUi = onCloseLightbox,
        ) { ev ->
            SpeechSession(config, SpeechHotwords.from(page.repo.index), ev, endpointing = UtteranceEndpointer.Tuning(mode = VoicePrefs.endMode))
        }
        var capturedAnswer: com.fuan.notes.ui.photo.PhotoHostRouteResult? = null
        lateinit var listener: Job
        listener = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            events.stream().collect { ev ->
                if (ev is AgentEvent.Finished && ev.outcome is AgentOutcome.Failed) {
                    capturedAnswer = com.fuan.notes.ui.photo.PhotoHostRouteResult.Error(errorText((ev.outcome as AgentOutcome.Failed).error))
                }
            }
        }
        try {
            events.emit(AgentEvent.Phase(AgentPhase.UNDERSTANDING))
            val outcome = voice.runAndReturn(intent)
            return when {
                capturedAnswer != null -> capturedAnswer!!
                fromLightbox && outcome is AgentOutcome.Completed && lastLightboxAnswer != null -> {
                    val ans = lastLightboxAnswer!!
                    lastLightboxAnswer = null
                    com.fuan.notes.ui.photo.PhotoHostRouteResult.AnswerInLightbox(ans.conclusion, ans.points)
                }
                outcome is AgentOutcome.Completed -> com.fuan.notes.ui.photo.PhotoHostRouteResult.HandledInHost
                outcome is AgentOutcome.NotFound -> com.fuan.notes.ui.photo.PhotoHostRouteResult.FallbackToVision
                else -> com.fuan.notes.ui.photo.PhotoHostRouteResult.FallbackToVision
            }
        } finally {
            listener.cancel()
        }
    }

    fun runPhotoIntent(
        context: Context,
        paths: List<String>,
        userIntent: String,
        onOpenSettings: () -> Unit,
    ) {
        CloudAiConsent.runWithConsent(context) {
            if (!scope.isActive || page.editor !== editor) return@runWithConsent
            scope.launch {
                runPhotoIntentAndRoute(
                    context = context,
                    paths = paths,
                    userIntent = userIntent,
                    onOpenSettings = onOpenSettings,
                )
            }
        }
    }

    private var lastLightboxAnswer: NoteAiResult.Answer? = null

    private fun start(
        model: ChatModel,
        pinnedSelection: PinnedNoteSelection? = null,
        recentImages: List<String> = this.recentCapturedImages,
        preReadSupplier: (suspend () -> Map<String, VisionResult>)? = null,
        lightboxImage: String? = null,
        fromLightbox: Boolean = false,
        onBeforeHostUi: () -> Unit = {},
        allowedTools: Set<String>? = null,
        trace: SkillTraceCollector? = null,
        isSkillRun: Boolean = false,
        speech: (AgentEventHub) -> SpeechSession,
    ): VoiceAgentRunner {
        stop()
        lastLightboxAnswer = null
        editor.syncFromDocument()
        val state = editor.state
        val path = editor.doc.path
        runningExpectedPath = path
        val (resolvedPinned, captured) = resolveNoteAiFocus(
            path = path,
            text = state.text,
            pinned = pinnedSelection,
            currentSelection = editor.value.selection,
            editing = page.editing,
            visibleOffset = editor.visibleSourceOffset(),
        )
        this.pinnedSelection = resolvedPinned
        val snapshotDraft = draft
        val index = page.repo.index
        val id = requests.begin()
        val visionSession = VisionReadSession(VaultVisionService.readerFor(page.repo))
        val chat = NoteAiModel(
            model = model,
            index = index,
            readImage = { imgPath, imgFocus -> visionSession.readToolReply(imgPath, imgFocus) },
        ) { p -> page.repo.openedNote(p)?.text ?: page.repo.readNoteForAi(p) }
        fun active() = requests.accepts(id) && page.editor === editor && (selfRenaming || editor.doc.path == runningExpectedPath)
        val agent = object : VoiceAgent {
            override suspend fun run(utterance: String): AgentOutcome {
                if (!active()) return AgentOutcome.Stopped
                work = VoiceAgentRunner.State.RUNNING
                return try {
                    val cmdOutcome = handleCommand(utterance, snapshotDraft?.id)
                    if (cmdOutcome != null) {
                        if (cmdOutcome is AgentOutcome.Completed) {
                            events.emit(AgentEvent.Phase(AgentPhase.DONE))
                            events.emit(AgentEvent.Finished(cmdOutcome))
                        }
                        cmdOutcome
                    } else {
                        val preRead = preReadSupplier?.invoke().orEmpty()
                        if (!active()) return AgentOutcome.Stopped
                        val effectiveTrace = trace ?: SkillTraceCollector(SpatialSkillSandbox.legalToolsFor(SkillScene.NOTE).toSet())
                        val (answer, memory) = chat.run(
                            utterance,
                            captured,
                            history.toList(),
                            candidates,
                            snapshotDraft?.patch,
                            onPhase = { phase -> if (active()) events.emit(AgentEvent.Phase(phase)) },
                            recentImages = recentImages,
                            preReadImages = preRead,
                            lightboxImage = lightboxImage,
                            allowedTools = allowedTools,
                            trace = effectiveTrace,
                        )
                        currentCoroutineContext().ensureActive()
                        if (!active()) return AgentOutcome.Stopped
                        history.addLast(utterance to memory)
                        while (history.size > 5) history.removeFirst()
                        var outcome: AgentOutcome = AgentOutcome.Completed(emptyList())
                        when (answer) {
                            is NoteAiResult.Edit -> {
                                if (fromLightbox) onBeforeHostUi()
                                finishReach = GuideVec(0f, 0.4f, 0f)
                                pendingNewNote = null
                                createdNotePath = null
                                pendingTagDiff = null
                                showDiffOriginal = false
                                inspectorOpen = false
                                journal.stage(answer, editor.doc.text, snapshotDraft?.id)
                                refresh()
                                activeChangeIndex = 0
                                draft?.let { pending ->
                                    editor.jumpTo = pending.conflictAt ?: pending.patch?.changes?.firstOrNull()?.start
                                }
                                if (draft == null) {
                                    outcome = AgentOutcome.NotFound
                                    emitNoticePhase(AgentPhase.NOT_FOUND, answer.summary, outcome)
                                } else {
                                    events.emit(AgentEvent.Phase(AgentPhase.DONE))
                                    events.emit(AgentEvent.Finished(outcome))
                                }
                            }
                            is NoteAiResult.Tags -> {
                                if (fromLightbox) onBeforeHostUi()
                                pendingNewNote = null
                                createdNotePath = null
                                when (val tagResult = tagPatch(editor.doc.text, answer.add, answer.remove)) {
                                    TagPatchResult.Unrecognized -> {
                                        outcome = AgentOutcome.NotFound
                                        emitNoticePhase(AgentPhase.NOT_FOUND, "当前笔记属性格式较复杂，暂无法自动改标签", outcome)
                                    }
                                    TagPatchResult.Unchanged -> {
                                        outcome = AgentOutcome.NotFound
                                        emitNoticePhase(AgentPhase.NOT_FOUND, "标签无变化", outcome)
                                    }
                                    is TagPatchResult.Changed -> {
                                        val edit = NoteAiResult.Edit(answer.summary, "标签", tagResult.patch)
                                        journal.stage(edit, editor.doc.text, revisionOf = null)
                                        if (answer.remove.isEmpty()) {
                                            pendingTagDiff = null
                                            if (!hasInspectorContent) inspectorOpen = false
                                            finishReach = GuideVec(0f, 0.4f, 0f)
                                            val stagedId = journal.draft?.id
                                            if (stagedId != null) {
                                                val labelText = answer.summary.ifBlank { "已添加标签" }
                                                handleWrite(
                                                    journal.apply(stagedId, editor.doc.text, ::write),
                                                    labelText,
                                                    allowUndoAction = true,
                                                )
                                            } else {
                                                refresh()
                                            }
                                            events.emit(AgentEvent.Phase(AgentPhase.DONE))
                                            events.emit(AgentEvent.Finished(outcome))
                                        } else {
                                            finishReach = GuideVec(0f, 0.4f, 0f)
                                            pendingTagDiff = answer.add to answer.remove
                                            showDiffOriginal = false
                                            inspectorOpen = false
                                            refresh()
                                            activeChangeIndex = 0
                                            editor.jumpTo = 0
                                            events.emit(AgentEvent.Phase(AgentPhase.DONE))
                                            events.emit(AgentEvent.Finished(outcome))
                                        }
                                    }
                                }
                            }
                            is NoteAiResult.CreateNote -> {
                                if (fromLightbox) onBeforeHostUi()
                                finishReach = GuideVec(0.45f, 0.15f, 0f)
                                createdNotePath = null
                                pendingNewNote = NoteDraft.fromNote(
                                    title = answer.title,
                                    body = answer.content,
                                    folder = answer.folder,
                                    sources = answer.sources,
                                    currentPath = editor.doc.path,
                                    index = page.repo.index,
                                )
                                inspectorOpen = true
                                events.emit(AgentEvent.Phase(AgentPhase.DONE))
                                events.emit(AgentEvent.Finished(outcome))
                            }
                            is NoteAiResult.Rename -> {
                                if (fromLightbox) onBeforeHostUi()
                                finishReach = GuideVec(0f, 0.4f, 0f)
                                pendingNewNote = null
                                createdNotePath = null
                                val currentPath = editor.doc.path
                                val suffix = page.repo.renameSuffix(currentPath).ifEmpty { ".md" }
                                val newTitle = sanitizeRenameTitle(answer.title, suffix)
                                if (newTitle == null) {
                                    outcome = AgentOutcome.NotFound
                                    emitNoticePhase(AgentPhase.NOT_FOUND, "名称无效，未能重命名", outcome)
                                } else {
                                    val newFileName = newTitle + suffix
                                    if (newFileName == VaultPaths.fileName(currentPath)) {
                                        outcome = AgentOutcome.NotFound
                                        emitNoticePhase(AgentPhase.NOT_FOUND, "名称无变化", outcome)
                                    } else {
                                        val plannedNewPath = VaultPaths.join(VaultPaths.parent(currentPath), newFileName)
                                        selfRenaming = true
                                        runningExpectedPath = plannedNewPath
                                        try {
                                            val renamedPath = page.repo.rename(currentPath, newFileName)
                                            runningExpectedPath = renamedPath
                                            val record = RenameUndoRecord(currentPath, renamedPath)
                                            lastRename = record
                                            lastUndoKind = LastAiUndoKind.RENAME
                                            refresh()
                                            page.notify("已重命名为「${VaultPaths.title(renamedPath)}」", "撤销") {
                                                undoRename(record)
                                            }
                                            events.emit(AgentEvent.Phase(AgentPhase.DONE))
                                            events.emit(AgentEvent.Finished(outcome))
                                        } catch (e: CancellationException) {
                                            runningExpectedPath = currentPath
                                            throw e
                                        } catch (e: Exception) {
                                            runningExpectedPath = currentPath
                                            outcome = AgentOutcome.NotFound
                                            emitNoticePhase(AgentPhase.NOT_FOUND, e.message ?: "重命名失败", outcome)
                                        } finally {
                                            selfRenaming = false
                                        }
                                    }
                                }
                            }
                            is NoteAiResult.Search -> {
                                if (fromLightbox) onBeforeHostUi()
                                finishReach = GuideVec(0.45f, 0.15f, 0f)
                                pendingNewNote = null
                                createdNotePath = null
                                candidates = answer.candidates
                                val item = appendInspectorItem(inspectorItems, nextInspectorId++, utterance, answer)
                                selectedInspectorId = item.id
                                inspectorOpen = true
                                events.emit(AgentEvent.Phase(AgentPhase.DONE))
                                events.emit(AgentEvent.Finished(outcome))
                            }
                            is NoteAiResult.Open -> {
                                if (fromLightbox) onBeforeHostUi()
                                finishReach = GuideVec(0f, 0.4f, 0f)
                                pendingNewNote = null
                                createdNotePath = null
                                openCandidate(answer.candidate)
                                events.emit(AgentEvent.Phase(AgentPhase.DONE))
                                events.emit(AgentEvent.Finished(outcome))
                            }
                            is NoteAiResult.Notice -> {
                                outcome = AgentOutcome.NotFound
                                emitNoticePhase(AgentPhase.NOT_FOUND, answer.text, outcome)
                            }
                            is NoteAiResult.Answer -> {
                                if (fromLightbox) {
                                    lastLightboxAnswer = answer
                                    events.emit(AgentEvent.Phase(AgentPhase.DONE))
                                    events.emit(AgentEvent.Finished(outcome))
                                } else {
                                    finishReach = GuideVec(0.45f, 0.15f, 0f)
                                    pendingNewNote = null
                                    createdNotePath = null
                                    val item = appendInspectorItem(inspectorItems, nextInspectorId++, utterance, answer)
                                    selectedInspectorId = item.id
                                    inspectorOpen = true
                                    events.emit(AgentEvent.Phase(AgentPhase.DONE))
                                    events.emit(AgentEvent.Finished(outcome))
                                }
                            }
                        }
                        if (!isSkillRun && outcome is AgentOutcome.Completed && answer !is NoteAiResult.Notice) {
                            val used = effectiveTrace.usedToolsSnapshot().ifEmpty {
                                when (answer) {
                                    is NoteAiResult.Edit -> listOf("read_notes", "edit")
                                    is NoteAiResult.Tags -> listOf("tags")
                                    is NoteAiResult.CreateNote -> listOf("read_notes", "create_note")
                                    is NoteAiResult.Rename -> listOf("rename")
                                    is NoteAiResult.Search -> listOf("search_notes")
                                    else -> listOf("read_notes")
                                }
                            }
                            val snip = when (answer) {
                                is NoteAiResult.Answer -> answer.conclusion
                                is NoteAiResult.Edit -> answer.summary
                                is NoteAiResult.Tags -> answer.summary
                                is NoteAiResult.CreateNote -> answer.summary
                                is NoteAiResult.Rename -> answer.summary
                                is NoteAiResult.Search -> "找到 ${answer.candidates.size} 篇候选"
                                else -> ""
                            }
                            lastSuccessfulRun = NoteSuccessfulRun(utterance, used, snip)
                        }
                        outcome
                    }
                } catch (error: AgentError) {
                    if (active()) emitNoticePhase(AgentPhase.FAILED, errorText(error), AgentOutcome.Failed(error))
                    AgentOutcome.Failed(error)
                } finally {
                    if (active()) this@NoteAiController.pinnedSelection = null
                }
            }

            override fun stop() { requests.stop() }
            override suspend fun reset() = stop()
        }
        val voice = VoiceAgentRunner(agent, events, scope) { speech(events) }
        runner = voice
        eventJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            events.stream().collect { event ->
                if (!active()) return@collect
                when (event) {
                    is AgentEvent.Busy -> work = voice.state
                    is AgentEvent.Phase -> work = voice.state
                    is AgentEvent.VoiceCancelled -> {
                        events.emit(AgentEvent.Notice("已取消"))
                    }
                    is AgentEvent.Finished -> when (val outcome = event.outcome) {
                        AgentOutcome.Stopped -> work = voice.state
                        else -> Unit
                    }
                    else -> Unit
                }
                if (work == VoiceAgentRunner.State.IDLE && !commandBarOpen) {
                    this@NoteAiController.pinnedSelection = null
                }
                val cues = machine.handle(event, GuideClock.now())
                if (SoundPrefs.enabled) {
                    for (cue in cues) soundIds[cue]?.let { sid -> sounds?.play(sid, 0.6f, 0.6f, 1, 0, 1f) }
                }
            }
        }
        return voice
    }

    private fun emitNoticePhase(phase: AgentPhase, text: String, outcome: AgentOutcome) {
        events.emit(AgentEvent.Phase(phase))
        events.emit(AgentEvent.Notice(text))
        events.emit(AgentEvent.Finished(outcome))
    }

    private suspend fun handleCommand(text: String, draftId: Long?): AgentOutcome? {
        val command = text.trim().trimEnd('。', '！', '!', '，', '？', '?')
        val ordinal = Regex("^(?:打开|选|选中)?第([一二三123])(?:篇|个|条)(?:笔记)?$").matchEntire(command)?.groupValues?.get(1)
        if (ordinal != null) {
            val index = "一二三".indexOf(ordinal).takeIf { it >= 0 } ?: (ordinal.toInt() - 1)
            candidates.getOrNull(index)?.let {
                openCandidate(it)
                return AgentOutcome.Completed(emptyList())
            }
            emitNoticePhase(AgentPhase.NOT_FOUND, "没有该位置的候选笔记", AgentOutcome.NotFound)
            return AgentOutcome.NotFound
        }
        return when {
            command in setOf("改回原名", "恢复原名", "撤销重命名", "撤销改名") -> {
                if (undoRenameNow()) AgentOutcome.Completed(emptyList())
                else {
                    events.emit(AgentEvent.Phase(AgentPhase.NOT_FOUND))
                    events.emit(AgentEvent.Finished(AgentOutcome.NotFound))
                    AgentOutcome.NotFound
                }
            }
            command in setOf("创建", "确认创建", "创建笔记", "保存新笔记", "新建笔记") -> {
                if (pendingNewNote != null) {
                    confirmCreateNote(fromVoice = true)
                    AgentOutcome.Completed(emptyList())
                } else {
                    emitNoticePhase(AgentPhase.NOT_FOUND, "没有待创建的新笔记", AgentOutcome.NotFound)
                    AgentOutcome.NotFound
                }
            }
            command in setOf("取消创建", "不要建了") -> {
                if (pendingNewNote != null) {
                    discardNewNote(fromVoice = true)
                    AgentOutcome.Completed(emptyList())
                } else {
                    emitNoticePhase(AgentPhase.NOT_FOUND, "没有待创建的新笔记", AgentOutcome.NotFound)
                    AgentOutcome.NotFound
                }
            }
            pendingNewNote != null && draftId == null && command in setOf("应用", "就用这个", "就用这个吧", "应用修改", "应用草稿", "确认应用") -> {
                confirmCreateNote(fromVoice = true)
                AgentOutcome.Completed(emptyList())
            }
            pendingNewNote != null && command in setOf("放弃", "放弃草稿", "取消") -> {
                discardNewNote(fromVoice = true)
                AgentOutcome.Completed(emptyList())
            }
            createdNotePath != null && command in setOf("打开", "打开新笔记", "去看看") -> {
                openCreatedNote()
                AgentOutcome.Completed(emptyList())
            }
            command in setOf("应用", "就用这个", "就用这个吧", "应用修改", "应用草稿", "确认应用") -> {
                if (draftId != null) {
                    apply(draftId, fromVoice = true)
                    AgentOutcome.Completed(emptyList())
                } else {
                    emitNoticePhase(AgentPhase.NOT_FOUND, if (canUndo) "已应用" else "没有待应用的草稿", AgentOutcome.NotFound)
                    AgentOutcome.NotFound
                }
            }
            command in setOf("放弃", "放弃草稿", "取消修改", "不要改了") ||
                (draftId != null && command in setOf("改回去", "撤销修改")) -> {
                discard(fromVoice = true)
                AgentOutcome.Completed(emptyList())
            }
            command in setOf("撤销", "改回去", "撤销修改", "撤销 AI 修改", "撤销AI修改", "撤销本次修改", "把刚才的润色改回去", "把刚才的修改改回去") -> {
                if (lastUndoKind == LastAiUndoKind.RENAME && lastRename != null) {
                    if (undoRenameNow()) AgentOutcome.Completed(emptyList())
                    else {
                        events.emit(AgentEvent.Phase(AgentPhase.NOT_FOUND))
                        events.emit(AgentEvent.Finished(AgentOutcome.NotFound))
                        AgentOutcome.NotFound
                    }
                } else {
                    undo(fromVoice = true)
                    AgentOutcome.Completed(emptyList())
                }
            }
            else -> null
        }
    }

    fun apply(id: Long, fromVoice: Boolean = false) {
        if (!fromVoice) stop()
        handleWrite(journal.apply(id, editor.doc.text, ::write), "已应用修改", allowUndoAction = true)
    }

    fun undo(fromVoice: Boolean = false) {
        if (!fromVoice) stop()
        if (lastUndoKind == LastAiUndoKind.RENAME && lastRename != null) {
            undoRename(lastRename, fromVoice = fromVoice)
            return
        }
        handleWrite(journal.undo(editor.doc.text, ::write), "已撤销本次修改", allowUndoAction = false)
    }

    /** 供技能工坊第 4 步底栏「撤销刚才改动」一键调用。 */
    fun undoLastTrial(): Boolean = when {
        draft != null -> { discard(); true }
        pendingNewNote != null -> { discardNewNote(); true }
        canUndo -> { undo(); true }
        else -> false
    }

    fun undoRename(expected: RenameUndoRecord? = null, fromVoice: Boolean = false) {
        if (!fromVoice) stop()
        undoRenameJob?.cancel()
        undoRenameJob = scope.launch {
            undoRenameNow(expected)
        }
    }

    private suspend fun undoRenameNow(expected: RenameUndoRecord? = null): Boolean {
        val rec = expected ?: lastRename
        if (rec == null || rec != lastRename) {
            page.notify("没有可撤销的重命名", null, null)
            return false
        }
        if (editor.doc.path != rec.newPath) {
            lastRename = null
            if (lastUndoKind == LastAiUndoKind.RENAME) {
                lastUndoKind = if (journal.hasApplied) LastAiUndoKind.PATCH else null
            }
            refresh()
            page.notify("名称已被修改，无法撤销", null, null)
            return false
        }
        val targetName = VaultPaths.fileName(rec.oldPath)
        val prevRunningPath = runningExpectedPath
        selfRenaming = true
        if (prevRunningPath != null) runningExpectedPath = rec.oldPath
        return try {
            val restored = page.repo.rename(rec.newPath, targetName)
            if (runningExpectedPath != null) runningExpectedPath = restored
            lastRename = null
            if (lastUndoKind == LastAiUndoKind.RENAME) {
                lastUndoKind = if (journal.hasApplied) LastAiUndoKind.PATCH else null
            }
            refresh()
            page.notify("已恢复原名「${VaultPaths.title(restored)}」", null, null)
            true
        } catch (e: CancellationException) {
            if (prevRunningPath != null) runningExpectedPath = prevRunningPath
            throw e
        } catch (e: Exception) {
            if (prevRunningPath != null) runningExpectedPath = prevRunningPath
            page.notify(e.message ?: "撤销重命名失败", null, null)
            false
        } finally {
            selfRenaming = false
        }
    }

    fun onDocumentRenamed(oldPath: String, newPath: String) {
        candidates = candidates.map { it.copy(path = remapVaultPath(it.path, oldPath, newPath)) }
        createdNotePath = createdNotePath?.let { remapVaultPath(it, oldPath, newPath) }
        for (i in inspectorItems.indices) {
            val item = inspectorItems[i]
            val updatedResult = when (val r = item.result) {
                is NoteAiResult.Answer -> {
                    val mapped = r.citations.map { c -> c.copy(path = remapVaultPath(c.path, oldPath, newPath)) }
                    if (mapped == r.citations) r else r.copy(citations = mapped)
                }
                is NoteAiResult.Search -> {
                    val mapped = r.candidates.map { c -> c.copy(path = remapVaultPath(c.path, oldPath, newPath)) }
                    if (mapped == r.candidates) r else r.copy(candidates = mapped)
                }
                else -> r
            }
            if (updatedResult !== item.result) {
                inspectorItems[i] = item.copy(result = updatedResult)
            }
        }
        if (!selfRenaming) {
            stop()
            val rec = lastRename
            if (rec != null && (rec.newPath == oldPath || rec.newPath.startsWith("$oldPath/"))) {
                lastRename = null
                if (lastUndoKind == LastAiUndoKind.RENAME) {
                    lastUndoKind = if (journal.hasApplied) LastAiUndoKind.PATCH else null
                }
                refresh()
            }
        }
    }

    private fun write(patch: NotePatch) {
        editor.syncFromDocument()
        editor.apply { before -> EditState(patch.result, patch.mapOffset(before.start), patch.mapOffset(before.end)) }
        page.repo.flushAll()
    }

    private fun handleWrite(value: NoteAiJournal.Write, done: String, allowUndoAction: Boolean) {
        pendingTagDiff = null
        showDiffOriginal = false
        activeChangeIndex = 0
        editor.activeChangeBounds = null
        if (value == NoteAiJournal.Write.Done) {
            if (allowUndoAction) {
                lastUndoKind = LastAiUndoKind.PATCH
            } else if (lastUndoKind == LastAiUndoKind.PATCH) {
                lastUndoKind = if (lastRename != null) LastAiUndoKind.RENAME else null
            }
        }
        refresh()
        when (value) {
            NoteAiJournal.Write.Done -> {
                if (allowUndoAction) page.notify(done, "撤销") { undo() }
                else page.notify(done, null, null)
            }
            NoteAiJournal.Write.Missing -> page.notify("没有可处理的 AI 修改", null, null)
            is NoteAiJournal.Write.Conflict -> {
                editor.jumpTo = value.at
                page.notify("目标原文已改动，请查看冲突位置并基于现文重新预览", null, null)
            }
        }
    }

    fun discard(fromVoice: Boolean = false, silent: Boolean = false) {
        if (!fromVoice) stop()
        journal.discard()
        pendingTagDiff = null
        showDiffOriginal = false
        activeChangeIndex = 0
        editor.activeChangeBounds = null
        refresh()
        if (!silent) page.notify("已放弃草稿", null, null)
    }

    fun confirmCreateNote(fromVoice: Boolean = false) {
        if (!fromVoice) stop()
        val draftNote = pendingNewNote ?: run {
            page.notify("没有待创建的新笔记", null, null)
            return
        }
        if (creatingNewNote) return
        creatingNewNote = true
        createJob?.cancel()
        createJob = scope.launch {
            try {
                val targetPath = if (page.repo.index.files.keys.any { it.equals(draftNote.path, ignoreCase = true) }) {
                    uniqueNotePath(VaultPaths.parent(draftNote.path), VaultPaths.title(draftNote.path), page.repo.index)
                } else {
                    draftNote.path
                }
                val created = page.repo.aiCreateNote(targetPath, draftNote.content)
                pendingNewNote = null
                createdNotePath = created
                if (inspectorItems.isEmpty()) inspectorOpen = false
                page.notify("已新建「${VaultPaths.title(created)}」", "打开") {
                    openNote(created)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                page.notify(e.message ?: "新建笔记失败", null, null)
            } finally {
                creatingNewNote = false
                createJob = null
            }
        }
    }

    fun discardNewNote(fromVoice: Boolean = false) {
        if (!fromVoice) stop()
        createJob?.cancel()
        createJob = null
        creatingNewNote = false
        pendingNewNote = null
        if (inspectorItems.isEmpty()) inspectorOpen = false
        page.notify("已放弃新建笔记", null, null)
    }

    fun openCreatedNote() {
        val path = createdNotePath ?: return
        createdNotePath = null
        openNote(path)
    }

    private fun openNote(path: String) {
        if (!page.repo.index.notes.containsKey(path)) {
            page.notify("新笔记已不可用", null, null)
            return
        }
        page.open(path)
    }

    fun selectChange(index: Int) {
        val changes = patch?.changes ?: return
        if (changes.isEmpty()) return
        val clamped = index.coerceIn(0, changes.lastIndex)
        activeChangeIndex = clamped
        editor.jumpTo = changes[clamped].start
    }

    fun prevChange() {
        val changes = patch?.changes ?: return
        if (changes.isEmpty()) return
        activeChangeIndex = (activeChangeIndex - 1 + changes.size) % changes.size
        editor.jumpTo = changes[activeChangeIndex].start
    }

    fun nextChange() {
        val changes = patch?.changes ?: return
        if (changes.isEmpty()) return
        activeChangeIndex = (activeChangeIndex + 1) % changes.size
        editor.jumpTo = changes[activeChangeIndex].start
    }

    fun jumpToActiveChange() {
        val d = draft ?: return
        val target = d.conflictAt ?: patch?.changes?.getOrNull(activeChangeIndex)?.start ?: return
        editor.jumpTo = target
    }

    fun openCandidate(candidate: NoteCandidate) {
        if (!page.repo.index.notes.containsKey(candidate.path)) {
            page.notify("候选笔记已不可用", null, null)
            return
        }
        page.open(candidate.path)
    }

    fun openCitation(citation: NoteCitation) {
        citationJob?.cancel()
        citationJob = scope.launch {
            val source = page.repo.openedNote(citation.path)?.text ?: page.repo.readNoteForAi(citation.path)
            val offset = source?.let(citation::locate)
            if (offset == null) {
                page.notify("出处已改动，无法定位原文", null, null)
                return@launch
            }
            if (citation.path == editor.doc.path) {
                // 同篇笔记内点击出处：只滚动左窗正文并短暂轻亮，右侧面板保持开启以便对照。
                editor.jumpTo = offset
                highlightCitation(offset)
            } else {
                page.open(citation.path, sourceOffset = { citation.locate(it) })
            }
        }
    }

    private fun highlightCitation(offset: Int) {
        citationHighlightJob?.cancel()
        citationHighlightOffset = offset
        citationHighlightJob = scope.launch {
            delay(2400)
            citationHighlightOffset = null
        }
    }

    private fun refresh() {
        draft = journal.draft
        canUndo = journal.hasApplied || lastRename != null
        val count = patch?.changes?.size ?: 0
        if (count == 0) activeChangeIndex = 0
        else if (activeChangeIndex >= count) activeChangeIndex = count - 1
    }

    fun stop() {
        pinnedSelection = null
        runningExpectedPath = null
        requests.stop()
        citationJob?.cancel()
        citationJob = null
        eventJob?.cancel()
        eventJob = null
        runner?.stop()
        runner = null
        work = VoiceAgentRunner.State.IDLE
    }

    fun dispose() {
        stop()
        citationHighlightJob?.cancel()
        citationHighlightJob = null
        createJob?.cancel()
        createJob = null
        undoRenameJob?.cancel()
        undoRenameJob = null
        lastRename = null
        lastUndoKind = null
        creatingNewNote = false
        pendingNewNote = null
        createdNotePath = null
        pendingTagDiff = null
        inspectorOpen = false
        commandBarOpen = false
        photoIntentTarget = null
        recentCapturedImages = emptyList()
        editor.doc.textObservers.remove(observer)
        runCatching { sounds?.release() }
        scope.cancel()
    }

    private fun errorText(error: AgentError) = when (error) {
        AgentError.Timeout -> "请求超时，请再试一次"
        AgentError.NotConfigured -> "请在设置 → AI 服务中完成配置"
        is AgentError.BadResponse -> "${error.what}，请重试或明确指定段落"
        is AgentError.Transport -> if (error.kind == "麦克风") "麦克风不可用" else "网络请求失败，请检查连接"
        is AgentError.Http -> "AI 服务返回错误 ${error.status}，请再试一次"
    }

    private companion object {
        fun reduceMotionSetting(context: Context): Boolean = runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
}
