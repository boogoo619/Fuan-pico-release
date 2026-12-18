package com.fuan.notes.ui.skills

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fuan.notes.app.Fuan
import com.fuan.notes.core.ai.AgentEvent
import com.fuan.notes.core.ai.AgentPhase
import com.fuan.notes.core.ai.AiService
import com.fuan.notes.core.ai.DesensitizeResult
import com.fuan.notes.core.ai.GuideLightMachine
import com.fuan.notes.core.ai.OpenAiChatModel
import com.fuan.notes.core.ai.SkillAuthorModel
import com.fuan.notes.core.ai.SkillPrivacyScanner
import com.fuan.notes.core.ai.SkillScene
import com.fuan.notes.core.ai.SkillTraceCollector
import com.fuan.notes.core.ai.SkillTraceReport
import com.fuan.notes.core.ai.SpatialSkill
import com.fuan.notes.core.ai.SpatialSkillCodec
import com.fuan.notes.core.ai.SpatialSkillSandbox
import com.fuan.notes.core.settings.NoteDisplayState
import com.fuan.notes.data.VaultRepository
import com.fuan.notes.data.ai.AiServices
import com.fuan.notes.data.ai.CloudAiConsent
import com.fuan.notes.data.ai.PlaygroundStep
import com.fuan.notes.data.ai.PlaygroundTargetHandle
import com.fuan.notes.data.ai.SkillPlaygroundCoordinator
import com.fuan.notes.ui.canvas.PickerWindow
import com.fuan.notes.ui.common.CenterMicIsland
import com.fuan.notes.ui.common.CenteredThreeIslands
import com.fuan.notes.ui.common.CloudAiConsentOverlay
import com.fuan.notes.ui.common.FloatingToolbarAugment
import com.fuan.notes.ui.common.FloatingToolbarIsland
import com.fuan.notes.ui.common.FloatingToolbarTokens
import com.fuan.notes.ui.common.FuanIcons
import com.fuan.notes.ui.common.FuanToastHost
import com.fuan.notes.ui.common.FuanToastHostState
import com.fuan.notes.ui.common.GuideClock
import com.fuan.notes.ui.common.GuideSilkState
import com.fuan.notes.ui.common.GuideSilkView
import com.fuan.notes.ui.common.InlineVoiceController
import com.fuan.notes.ui.common.SpatialBackHandler
import com.fuan.notes.ui.common.rememberReduceMotion
import com.fuan.notes.ui.note.NotePalette
import com.fuan.notes.ui.note.WindowChromePalette
import com.fuan.notes.ui.shell.ShellMetrics
import com.fuan.notes.ui.starfield.StarFieldLauncher
import com.fuan.notes.ui.starfield.StarIcons
import com.fuan.notes.ui.theme.FuanColors
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.ChipsDefaults
import com.pico.spatial.ui.design.CircularProgressIndicator
import com.pico.spatial.ui.design.HorizontalDivider
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.IconButtonDefaults
import com.pico.spatial.ui.design.ListItem
import com.pico.spatial.ui.design.LocalDisableAlpha
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.ScrollIndicator
import com.pico.spatial.ui.design.SegmentControl
import com.pico.spatial.ui.design.SegmentItem
import com.pico.spatial.ui.design.Switch
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TitleAlignment
import com.pico.spatial.ui.design.TitleBar
import com.pico.spatial.ui.design.ToggleableChip
import com.pico.spatial.ui.design.VerticalDivider
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.Article
import com.pico.spatial.ui.design.icons.outlined.Delete
import com.pico.spatial.ui.design.icons.outlined.Ellipsis
import com.pico.spatial.ui.design.icons.outlined.Plus
import com.pico.spatial.ui.design.menu.Menu
import com.pico.spatial.ui.design.menu.MenuItem
import com.pico.spatial.ui.foundation.geometry.DpOffset3D
import com.pico.spatial.ui.foundation.geometry.NormalizedPoint3D
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.vibrantEffect
import com.pico.spatial.ui.foundation.window.Augment
import com.pico.spatial.ui.foundation.window.AugmentContentAlignment
import com.pico.spatial.ui.platform.Material
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 独立空间「AI 技能工坊（5 步向导重设计）」窗口：
 * - 窗外顶部 `Augment` 承载 5 步进度导航与「我的技能」切换入口；
 * - 窗外底部复用三岛 [FloatingToolbarAugment]（返回/撤销、中央语音麦克风、主推进动作）；
 * - 窗内遵循官方 [TitleBar] 规范与五步单焦点流：1 选场景 → 2 写想法 → 3 审阅与勾选工具 → 4 试跑与调优 → 5 保存与分享。
 */
@Composable
fun SkillPlaygroundWindow() {
    val repo = Fuan.repository
    val context = LocalContext.current
    val navigator = LocalSpatialNavigator.current
    val scope = rememberCoroutineScope()
    val reduceMotion = rememberReduceMotion()

    // 进入全空间星图/相机时自动最小化本窗口，退出后恢复原位（承接星图接力试跑回看）
    DisposableEffect(navigator) {
        var minimized = false
        val job = scope.launch {
            snapshotFlow { Fuan.fullSpaceStageOpen }.collect { open ->
                if (open && !minimized) {
                    repeat(10) {
                        if (minimized || !Fuan.fullSpaceStageOpen) return@repeat
                        minimized = navigator.minimizeWindowContainer()
                        if (minimized) Fuan.minimizedWindows++ else delay(200)
                    }
                } else if (!open && minimized) {
                    navigator.restoreWindowContainer()
                    minimized = false
                    Fuan.minimizedWindows = (Fuan.minimizedWindows - 1).coerceAtLeast(0)
                }
            }
        }
        onDispose {
            job.cancel()
            if (minimized) Fuan.minimizedWindows = (Fuan.minimizedWindows - 1).coerceAtLeast(0)
        }
    }

    if (repo == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("正在加载仓库…", color = PicoTheme.colorScheme.labelSecondary)
        }
        return
    }

    val displayState = remember(repo.settings) { NoteDisplayState.from(repo.settings) }
    val notePalette = remember(displayState.theme) { NotePalette.forTheme(displayState.theme) }
    val palette = WindowChromePalette.of(displayState.theme)
    val barPalette = palette.forAugmentBar()
    val toastState = remember(scope) { FuanToastHostState(scope) }

    val step = SkillPlaygroundCoordinator.currentStep
    val draft = SkillPlaygroundCoordinator.draft
    val ideaPrompt = SkillPlaygroundCoordinator.ideaPrompt
    val lastTrace = SkillPlaygroundCoordinator.lastTrace
    val matchedTarget = SkillPlaygroundCoordinator.resolveTarget(draft.scene)
    val availableTargets = SkillPlaygroundCoordinator.targetsFor(draft.scene)

    var isRawMode by remember { mutableStateOf(false) }
    var rawText by remember(draft, isRawMode) { mutableStateOf(SpatialSkillCodec.encode(draft)) }
    var rawError by remember { mutableStateOf<String?>(null) }
    var reviewFeedback by remember { mutableStateOf("") }
    var trialFeedback by remember { mutableStateOf("") }

    var showExportSheet by remember { mutableStateOf(false) }
    var showImportSheet by remember { mutableStateOf(false) }
    var exportTargetSkill by remember { mutableStateOf<SpatialSkill?>(null) }
    var deleteTargetSkill by remember { mutableStateOf<SpatialSkill?>(null) }
    var libraryFilter by remember { mutableStateOf(SkillFilter.ALL) }

    var authorBusy by remember { mutableStateOf(false) }
    var trialBusy by remember { mutableStateOf(false) }

    val guideMachine = remember { GuideLightMachine() }
    val guideSilkState = remember(guideMachine) { GuideSilkState() }
    LaunchedEffect(guideMachine, authorBusy, trialBusy, reduceMotion) {
        while (true) {
            withFrameNanos {
                val now = GuideClock.now()
                guideMachine.tick(now)
                guideSilkState.update(guideMachine, now, reduceMotion, null)
            }
        }
    }

    fun executeTrial(skillToRun: SpatialSkill = SkillPlaygroundCoordinator.draft) {
        if (authorBusy || trialBusy) return
        AiServices.init(context)
        val cfg = AiServices.config
        if (!cfg.isConfigured(AiService.LLM)) {
            toastState.show("请在设置 → AI 服务中配置大模型")
            return
        }
        if (skillToRun.scene == SkillScene.STAR_MAP) {
            CloudAiConsent.runWithConsent(context) {
                scope.launch {
                    SkillPlaygroundCoordinator.scheduleStarTrial(skillToRun)
                    val opened = StarFieldLauncher.open(navigator, select = null, from = Fuan.SKILL_PLAYGROUND_WINDOW)
                    if (!opened) {
                        SkillPlaygroundCoordinator.cancelStarTrial()
                        toastState.show(StarFieldLauncher.lastError ?: "暂时无法进入星图试跑")
                    }
                }
            }
            return
        }
        val target = SkillPlaygroundCoordinator.resolveTarget(skillToRun.scene)
        if (target == null) {
            toastState.show("请先在主窗打开一篇${skillToRun.scene.label}")
            return
        }
        CloudAiConsent.runWithConsent(context) {
            trialBusy = true
            val startNow = GuideClock.now()
            guideMachine.handle(AgentEvent.Phase(AgentPhase.SEARCHING), startNow)
            guideMachine.handle(AgentEvent.Notice("正在「${target.title}」上试跑"), startNow)
            scope.launch {
                val collector = SkillTraceCollector(skillToRun.sanitizedTools().toSet())
                runCatching {
                    target.runSkill(skillToRun, collector)
                }.onSuccess { report ->
                    SkillPlaygroundCoordinator.updateTrace(report, target.windowKey)
                    guideMachine.handle(
                        AgentEvent.Phase(if (report.succeeded) AgentPhase.DONE else AgentPhase.FAILED),
                        GuideClock.now(),
                    )
                    toastState.show(report.outcomeSummary)
                }.onFailure { e ->
                    if (e is CancellationException) throw e
                    val report = collector.buildReport(
                        skillToRun,
                        target.title,
                        e.message ?: "试跑出错",
                        succeeded = false,
                    )
                    SkillPlaygroundCoordinator.updateTrace(report, target.windowKey)
                    guideMachine.handle(AgentEvent.Phase(AgentPhase.FAILED), GuideClock.now())
                    toastState.show(report.outcomeSummary)
                }
                trialBusy = false
            }
        }
    }

    fun runAuthor(
        promptText: String,
        createNewFromIdea: Boolean = false,
        autoRerunAfter: Boolean = false,
        moveToReviewAfter: Boolean = false,
        isCapture: Boolean = false,
        captureTools: List<String> = emptyList(),
        captureOutcome: String = "",
    ) {
        val clean = promptText.trim()
        if (clean.isEmpty()) {
            toastState.show("请先写下你的想法或修改意见")
            return
        }
        AiServices.init(context)
        val cfg = AiServices.config
        if (!cfg.isConfigured(AiService.LLM)) {
            toastState.show("请在设置 → AI 服务中配置大模型")
            return
        }
        CloudAiConsent.runWithConsent(context) {
            authorBusy = true
            val startNow = GuideClock.now()
            guideMachine.handle(AgentEvent.Phase(AgentPhase.WRITING), startNow)
            guideMachine.handle(AgentEvent.Notice(if (isCapture) "正在提炼技能" else "正在生成技能方案"), startNow)
            scope.launch {
                runCatching {
                    val model = SkillAuthorModel(OpenAiChatModel(cfg))
                    val cur = SkillPlaygroundCoordinator.draft
                    val existing = when {
                        isCapture || createNewFromIdea -> null
                        cur.path != null || SkillPlaygroundCoordinator.previousDraft != null || lastTrace != null -> cur
                        else -> cur
                    }
                    withContext(Dispatchers.IO) {
                        if (isCapture) {
                            model.captureFromInteraction(cur.scene, clean, captureTools, captureOutcome, repo.index)
                        } else {
                            model.generateOrRefine(
                                request = clean,
                                current = existing,
                                scene = cur.scene,
                                lastTrace = lastTrace,
                                index = repo.index,
                            )
                        }
                    }
                }.onSuccess { out ->
                    SkillPlaygroundCoordinator.updateDraft(out.skill, out.changeSummary)
                    isRawMode = false
                    rawError = null
                    reviewFeedback = ""
                    trialFeedback = ""
                    guideMachine.handle(AgentEvent.Phase(AgentPhase.DONE), GuideClock.now())
                    if (moveToReviewAfter) {
                        SkillPlaygroundCoordinator.navigateTo(PlaygroundStep.REVIEW)
                    }
                    if (autoRerunAfter) {
                        authorBusy = false
                        executeTrial(out.skill)
                        return@onSuccess
                    } else {
                        toastState.show(out.changeSummary)
                    }
                }.onFailure { e ->
                    if (e is CancellationException) throw e
                    guideMachine.handle(AgentEvent.Phase(AgentPhase.FAILED), GuideClock.now())
                    toastState.show(e.message ?: "生成方案失败，请重试")
                }
                authorBusy = false
            }
        }
    }

    // 处理从日常对话结果「✨ 存为技能」传入的提炼请求
    LaunchedEffect(Unit) {
        val pending = SkillPlaygroundCoordinator.consumePendingCapture()
        if (pending != null) {
            runAuthor(
                promptText = pending.utterance,
                isCapture = true,
                captureTools = pending.usedTools,
                captureOutcome = pending.outcomeSnippet,
            )
        }
    }

    val voice = remember(repo) {
        InlineVoiceController(
            repo = repo,
            context = context,
            scope = scope,
            onUtterance = { spoken ->
                when (SkillPlaygroundCoordinator.currentStep) {
                    PlaygroundStep.DESCRIBE -> {
                        val currentIdea = SkillPlaygroundCoordinator.ideaPrompt
                        val merged = if (currentIdea.isBlank()) spoken else "${currentIdea.trimEnd()} $spoken"
                        SkillPlaygroundCoordinator.updateIdea(merged)
                        guideMachine.handle(AgentEvent.Phase(AgentPhase.STOPPED), GuideClock.now())
                    }
                    PlaygroundStep.REVIEW -> {
                        runAuthor(spoken)
                    }
                    PlaygroundStep.TRIAL -> {
                        runAuthor(spoken, autoRerunAfter = true)
                    }
                    else -> {
                        guideMachine.handle(AgentEvent.Phase(AgentPhase.STOPPED), GuideClock.now())
                    }
                }
            },
            onNotice = { msg -> toastState.show(msg) },
        )
    }
    LaunchedEffect(step) {
        if (step !in setOf(PlaygroundStep.DESCRIBE, PlaygroundStep.REVIEW, PlaygroundStep.TRIAL) && voice.active) {
            voice.stop()
        }
    }
    LaunchedEffect(voice.listening, voice.recognizing, authorBusy, trialBusy) {
        if (voice.listening) {
            guideMachine.handle(AgentEvent.Phase(AgentPhase.LISTENING), GuideClock.now())
        } else if (voice.recognizing) {
            guideMachine.handle(AgentEvent.Phase(AgentPhase.UNDERSTANDING), GuideClock.now())
        } else if (!authorBusy && !trialBusy && (guideMachine.phase == AgentPhase.LISTENING || guideMachine.phase == AgentPhase.UNDERSTANDING)) {
            guideMachine.handle(AgentEvent.Phase(AgentPhase.STOPPED), GuideClock.now())
        }
    }
    LaunchedEffect(voice.audioLevel, voice.listening) {
        if (voice.listening) {
            guideMachine.handle(AgentEvent.AudioLevel(voice.audioLevel.toDouble()), GuideClock.now())
        }
    }
    DisposableEffect(voice) {
        onDispose { voice.dispose() }
    }

    fun handleBackAction() {
        when {
            showImportSheet -> showImportSheet = false
            showExportSheet -> showExportSheet = false
            deleteTargetSkill != null -> deleteTargetSkill = null
            step == PlaygroundStep.LIBRARY -> SkillPlaygroundCoordinator.toggleLibrary()
            step == PlaygroundStep.CHOOSE_SCENE -> navigator.closeWindowContainer()
            step == PlaygroundStep.DESCRIBE -> SkillPlaygroundCoordinator.navigateTo(PlaygroundStep.CHOOSE_SCENE)
            step == PlaygroundStep.REVIEW -> SkillPlaygroundCoordinator.navigateTo(PlaygroundStep.DESCRIBE)
            step == PlaygroundStep.TRIAL -> SkillPlaygroundCoordinator.navigateTo(PlaygroundStep.REVIEW)
            step == PlaygroundStep.SAVE -> SkillPlaygroundCoordinator.navigateTo(PlaygroundStep.TRIAL)
        }
    }

    SpatialBackHandler { handleBackAction() }

    // 1. 窗外顶部外挂 Augment：5 步进度导航 + 「我的技能」开关
    TopWizardAugment(
        currentStep = step,
        barPalette = barPalette,
        enabled = !authorBusy && !trialBusy,
        onSelectStep = { targetStep ->
            if (isRawMode && rawError != null) {
                toastState.show(rawError!!)
            } else {
                SkillPlaygroundCoordinator.navigateTo(targetStep)
            }
        },
        onToggleLibrary = { SkillPlaygroundCoordinator.toggleLibrary() },
    )

    // 2. 窗外底部外挂 FloatingToolbarAugment（与主窗底栏完全一致的三岛胶囊规范）
    BottomWizardToolbarAugment(
        step = step,
        draft = draft,
        ideaPrompt = ideaPrompt,
        rawError = if (isRawMode) rawError else null,
        authorBusy = authorBusy,
        trialBusy = trialBusy,
        canRunTrial = draft.scene == SkillScene.STAR_MAP || matchedTarget != null,
        canUndoTrial = SkillPlaygroundCoordinator.canUndoLastTrial,
        voice = voice,
        barPalette = barPalette,
        onBack = { handleBackAction() },
        onMicPress = {
            if (authorBusy || trialBusy) return@BottomWizardToolbarAugment
            CloudAiConsent.runWithConsent(context) { voice.press() }
        },
        onNextFromScene = { SkillPlaygroundCoordinator.navigateTo(PlaygroundStep.DESCRIBE) },
        onGenerateFromIdea = {
            runAuthor(ideaPrompt, createNewFromIdea = true, moveToReviewAfter = true)
        },
        onGoToTrial = {
            if (isRawMode && rawError != null) {
                toastState.show(rawError!!)
            } else {
                SkillPlaygroundCoordinator.navigateTo(PlaygroundStep.TRIAL)
            }
        },
        onRunTrial = { executeTrial() },
        onUndoTrial = {
            if (SkillPlaygroundCoordinator.undoLastTrial()) {
                toastState.show("已撤销刚才试跑产生的改动")
            } else {
                toastState.show("当前没有可撤销的试跑改动")
            }
        },
        onApproveToSave = { SkillPlaygroundCoordinator.navigateTo(PlaygroundStep.SAVE) },
        onSaveSkill = {
            scope.launch {
                val saved = repo.saveSkill(draft)
                SkillPlaygroundCoordinator.markSaved(saved)
                toastState.show("已保存「${saved.name}」到浮案")
            }
        },
        onNewFromLibrary = { SkillPlaygroundCoordinator.prepareNew() },
    )

    // 3. 纯净主窗内容区（严格保留规范 TitleBar + 单步聚焦正文）
    val windowShape = RoundedCornerShape(ShellMetrics.WindowRadius)
    val windowBg = notePalette.background ?: Color.Transparent
    val isPaper = notePalette.background != null

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .clip(windowShape)
            .background(windowBg, windowShape)
            .then(if (isPaper) Modifier.vibrantEffect(Vibrant.None) else Modifier),
    ) {
        val windowW = maxWidth
        Column(Modifier.fillMaxSize()) {
            StudioTitleBar(
                step = step,
                skillName = draft.name,
                scene = draft.scene,
                isRawMode = isRawMode,
                trialBusy = trialBusy,
                lastTrace = lastTrace,
                palette = palette,
                onLeadingClick = { handleBackAction() },
                onImportClick = { showImportSheet = true },
                onToggleRawMode = {
                    val nextRaw = !isRawMode
                    if (nextRaw) {
                        rawText = SpatialSkillCodec.encode(draft)
                        rawError = null
                        isRawMode = true
                    } else if (rawError == null) {
                        isRawMode = false
                    } else {
                        toastState.show(rawError!!)
                    }
                },
            )
            HorizontalDivider()

            // 主内容区底部留 44.dp 安全区，防止最后一行被骑跨的底栏岛遮挡
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(start = 28.dp, end = 28.dp, top = 20.dp, bottom = 44.dp),
            ) {
                when (step) {
                    PlaygroundStep.CHOOSE_SCENE -> ChooseSceneStepView(
                        selected = draft.scene,
                        palette = palette,
                        onSelectScene = { scene ->
                            val cur = SkillPlaygroundCoordinator.draft
                            if (cur.scene != scene) {
                                if (cur.path == null && SkillPlaygroundCoordinator.previousDraft == null) {
                                    SkillPlaygroundCoordinator.prepareNew(scene)
                                    SkillPlaygroundCoordinator.navigateTo(PlaygroundStep.CHOOSE_SCENE)
                                } else {
                                    val nextTools = SpatialSkillSandbox.sanitize(scene, cur.tools).allowed
                                    SkillPlaygroundCoordinator.updateDraft(cur.copy(scene = scene, tools = nextTools))
                                }
                            }
                        },
                    )
                    PlaygroundStep.DESCRIBE -> DescribeIdeaStepView(
                        scene = draft.scene,
                        ideaPrompt = ideaPrompt,
                        onIdeaChange = { SkillPlaygroundCoordinator.updateIdea(it) },
                        listening = voice.listening,
                        authorBusy = authorBusy,
                        palette = palette,
                    )
                    PlaygroundStep.REVIEW -> ReviewAndToolsStepView(
                        draft = draft,
                        isRawMode = isRawMode,
                        rawText = rawText,
                        rawError = rawError,
                        feedback = reviewFeedback,
                        authorBusy = authorBusy,
                        palette = palette,
                        onNameChange = { nextName ->
                            SkillPlaygroundCoordinator.updateDraft(draft.copy(name = nextName))
                        },
                        onToggleTool = { toolName ->
                            val cur = draft.sanitizedTools().toMutableList()
                            if (toolName in cur) {
                                if (cur.size <= 1) {
                                    toastState.show("请至少保留一项可用工具")
                                    return@ReviewAndToolsStepView
                                }
                                cur.remove(toolName)
                            } else {
                                cur.add(toolName)
                            }
                            SkillPlaygroundCoordinator.updateDraft(draft.copy(tools = cur))
                        },
                        onRawTextChange = { text ->
                            rawText = text
                            val parsed = SpatialSkillCodec.parse(text, fallbackId = draft.id, path = draft.path)
                            if (parsed == null) {
                                rawError = "格式暂不完整（需保留顶部 --- 配置与执行正文）"
                            } else {
                                rawError = null
                                SkillPlaygroundCoordinator.updateDraft(
                                    parsed.skill.copy(id = draft.id, path = draft.path, builtIn = false),
                                )
                            }
                        },
                        onFeedbackChange = { reviewFeedback = it },
                        onApplyFeedback = { runAuthor(reviewFeedback) },
                    )
                    PlaygroundStep.TRIAL -> TrialAndRefineStepView(
                        draft = draft,
                        matchedTarget = matchedTarget,
                        availableTargets = availableTargets,
                        lastTrace = lastTrace,
                        feedback = trialFeedback,
                        authorBusy = authorBusy,
                        trialBusy = trialBusy,
                        palette = palette,
                        onSelectTarget = { key -> SkillPlaygroundCoordinator.selectTarget(key) },
                        onEnableBlockedAndRerun = { blocked ->
                            val merged = (draft.sanitizedTools() + blocked).distinct()
                            val updated = draft.copy(tools = merged)
                            SkillPlaygroundCoordinator.updateDraft(updated, "已开启所需工具")
                            executeTrial(updated)
                        },
                        onFeedbackChange = { trialFeedback = it },
                        onRefineAndRerun = { runAuthor(trialFeedback, autoRerunAfter = true) },
                    )
                    PlaygroundStep.SAVE -> SaveAndShareStepView(
                        draft = draft,
                        repo = repo,
                        palette = palette,
                        onNameChange = { nextName ->
                            SkillPlaygroundCoordinator.updateDraft(draft.copy(name = nextName))
                        },
                        onPinnedChange = { pinned ->
                            SkillPlaygroundCoordinator.updateDraft(draft.copy(pinned = pinned))
                        },
                        onToast = { toastState.show(it) },
                    )
                    PlaygroundStep.LIBRARY -> MySkillsLibraryView(
                        repo = repo,
                        filter = libraryFilter,
                        onFilterChange = { libraryFilter = it },
                        palette = palette,
                        onTuneSkill = { SkillPlaygroundCoordinator.prepareEdit(it) },
                        onCopyBuiltIn = { SkillPlaygroundCoordinator.prepareCopyOf(it) },
                        onShareSkill = {
                            exportTargetSkill = it
                            showExportSheet = true
                        },
                        onDeleteSkill = { deleteTargetSkill = it },
                    )
                }
            }
        }

        // 底栏中央丝带引路光
        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 36.dp)) {
            GuideSilkView(
                state = guideSilkState,
                theme = displayState.canvasTheme,
                semanticsLabel = "技能工坊引路光",
            )
        }

        FuanToastHost(state = toastState, windowWidth = windowW)
        CloudAiConsentOverlay()

        if (showExportSheet) {
            SkillExportSheet(
                skill = exportTargetSkill ?: draft,
                repo = repo,
                palette = palette,
                onDismiss = {
                    showExportSheet = false
                    exportTargetSkill = null
                },
                onToast = { toastState.show(it) },
            )
        }
        if (showImportSheet) {
            SkillImportSheet(
                repo = repo,
                palette = palette,
                onImported = { imported ->
                    showImportSheet = false
                    SkillPlaygroundCoordinator.prepareEdit(imported)
                    toastState.show("已导入「${imported.name}」，可先调整或试跑")
                },
                onDismiss = { showImportSheet = false },
            )
        }
        deleteTargetSkill?.let { target ->
            DeleteSkillDialog(
                skill = target,
                onConfirm = {
                    deleteTargetSkill = null
                    scope.launch {
                        repo.deleteSkill(target.id)
                        toastState.show("已删除「${target.name}」")
                    }
                },
                onDismiss = { deleteTargetSkill = null },
            )
        }
    }
}

// =========================================================================
// 窗外顶部外挂 Augment（5 步进度条 + 「我的技能」入口）
// =========================================================================

@Composable
private fun TopWizardAugment(
    currentStep: PlaygroundStep,
    barPalette: WindowChromePalette,
    enabled: Boolean,
    onSelectStep: (PlaygroundStep) -> Unit,
    onToggleLibrary: () -> Unit,
) {
    Augment(
        anchor = NormalizedPoint3D(0.5f, 0f, 1f),
        alignment = AugmentContentAlignment.BottomCenter,
        offset = DpOffset3D(0.dp, (-8).dp, 0.dp),
        enableMaterialBackground = false,
        cornerRadius = 0.dp,
        focusable = false,
    ) {
        val barShape = CircleShape
        val paper = barPalette.barSurface
        CompositionLocalProvider(LocalDisableAlpha provides 1f) {
            Row(
                Modifier
                    .height(60.dp)
                    .clip(barShape)
                    .backgroundMaterial(style = Material.Regular)
                    .then(
                        if (paper != null) {
                            Modifier
                                .background(paper, barShape)
                                .border(1.dp, barPalette.barBorder, barShape)
                                .vibrantEffect(Vibrant.None)
                        } else {
                            Modifier
                        },
                    )
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val isLibrary = currentStep == PlaygroundStep.LIBRARY
                PlaygroundStep.wizardSteps.forEach { step ->
                    val selected = !isLibrary && step == currentStep
                    val completed = !isLibrary && step.number < currentStep.number
                    val fill = if (selected) FuanColors.PrimaryActionFill else Color.Transparent
                    val fg = when {
                        selected -> FuanColors.OnPrimaryAction
                        completed -> barPalette.primary
                        else -> barPalette.secondary
                    }
                    val badgeBg = when {
                        selected -> Color.White.copy(alpha = 0.24f)
                        completed -> FuanColors.success(barPalette.isDark).copy(alpha = 0.16f)
                        else -> barPalette.controlFill
                    }
                    val badgeFg = when {
                        selected -> FuanColors.OnPrimaryAction
                        completed -> FuanColors.success(barPalette.isDark)
                        else -> barPalette.secondary
                    }
                    Row(
                        Modifier
                            .height(44.dp)
                            .clip(CircleShape)
                            .background(fill, CircleShape)
                            .then(if (selected || completed) Modifier.vibrantEffect(Vibrant.None) else Modifier)
                            .spatialHoverEffect()
                            .clickable(enabled = enabled, role = Role.Tab) { onSelectStep(step) }
                            .padding(horizontal = 12.dp)
                            .semantics { contentDescription = "第${step.number}步 ${step.shortLabel}" },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(badgeBg, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (completed) "✓" else step.number.toString(),
                                style = PicoTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = badgeFg,
                            )
                        }
                        Text(
                            step.shortLabel,
                            style = PicoTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = fg,
                            maxLines = 1,
                        )
                    }
                }

                VerticalDivider(Modifier.height(24.dp).padding(horizontal = 4.dp))

                val libBg = if (isLibrary) FuanColors.PrimaryActionFill else barPalette.controlFill
                val libFg = if (isLibrary) FuanColors.OnPrimaryAction else barPalette.primary
                Button(
                    onClick = onToggleLibrary,
                    enabled = enabled,
                    size = ButtonDefaults.Regular,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = libBg, contentColor = libFg),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    modifier = Modifier
                        .height(44.dp)
                        .then(if (isLibrary) Modifier.vibrantEffect(Vibrant.None) else Modifier)
                        .semantics { contentDescription = "我的技能" },
                ) {
                    Text("我的技能", maxLines = 1)
                }
            }
        }
    }
}

// =========================================================================
// 窗外底部外挂 FloatingToolbarAugment（严格复用 FloatingToolbar.kt）
// =========================================================================

@Composable
private fun BottomWizardToolbarAugment(
    step: PlaygroundStep,
    draft: SpatialSkill,
    ideaPrompt: String,
    rawError: String?,
    authorBusy: Boolean,
    trialBusy: Boolean,
    canRunTrial: Boolean,
    canUndoTrial: Boolean,
    voice: InlineVoiceController,
    barPalette: WindowChromePalette,
    onBack: () -> Unit,
    onMicPress: () -> Unit,
    onNextFromScene: () -> Unit,
    onGenerateFromIdea: () -> Unit,
    onGoToTrial: () -> Unit,
    onRunTrial: () -> Unit,
    onUndoTrial: () -> Unit,
    onApproveToSave: () -> Unit,
    onSaveSkill: () -> Unit,
    onNewFromLibrary: () -> Unit,
) {
    val showMic = step == PlaygroundStep.DESCRIBE || step == PlaygroundStep.REVIEW || step == PlaygroundStep.TRIAL
    val busy = authorBusy || trialBusy

    val leftIsland: (@Composable () -> Unit)? = when (step) {
        PlaygroundStep.CHOOSE_SCENE, PlaygroundStep.LIBRARY -> null
        PlaygroundStep.TRIAL -> {
            {
                FloatingToolbarIsland(barPalette) {
                    BarActionButton(
                        title = "退回编辑",
                        palette = barPalette,
                        enabled = !busy,
                        onClick = onBack,
                    )
                    if (canUndoTrial) {
                        BarActionButton(
                            title = "撤销刚才改动",
                            icon = FuanIcons.Undo,
                            palette = barPalette,
                            enabled = !busy,
                            onClick = onUndoTrial,
                        )
                    }
                }
            }
        }
        else -> {
            {
                FloatingToolbarIsland(barPalette) {
                    BarActionButton(
                        title = "上一步",
                        icon = FuanIcons.Back,
                        palette = barPalette,
                        enabled = !busy,
                        onClick = onBack,
                    )
                }
            }
        }
    }

    val rightIsland: @Composable () -> Unit = {
        FloatingToolbarIsland(barPalette) {
            when (step) {
                PlaygroundStep.CHOOSE_SCENE -> {
                    BarActionButton(
                        title = "下一步：描述「${draft.scene.label}」想法",
                        palette = barPalette,
                        primary = true,
                        onClick = onNextFromScene,
                    )
                }
                PlaygroundStep.DESCRIBE -> {
                    BarActionButton(
                        title = if (authorBusy) "生成中…" else "生成技能方案",
                        icon = FuanIcons.Sparkles,
                        loading = authorBusy,
                        palette = barPalette,
                        primary = true,
                        enabled = !authorBusy && ideaPrompt.isNotBlank(),
                        onClick = onGenerateFromIdea,
                    )
                }
                PlaygroundStep.REVIEW -> {
                    BarActionButton(
                        title = "下一步：试跑验证",
                        palette = barPalette,
                        primary = true,
                        enabled = !busy && rawError == null && draft.body.isNotBlank(),
                        onClick = onGoToTrial,
                    )
                }
                PlaygroundStep.TRIAL -> {
                    val isStar = draft.scene == SkillScene.STAR_MAP
                    BarActionButton(
                        title = when {
                            trialBusy -> "试跑中…"
                            isStar -> "进入星图试跑"
                            else -> "重跑"
                        },
                        loading = trialBusy,
                        palette = barPalette,
                        enabled = !busy && canRunTrial,
                        onClick = onRunTrial,
                    )
                    BarActionButton(
                        title = "满意，去保存",
                        palette = barPalette,
                        primary = true,
                        enabled = !busy,
                        onClick = onApproveToSave,
                    )
                }
                PlaygroundStep.SAVE -> {
                    BarActionButton(
                        title = "保存到浮案",
                        icon = FuanIcons.Check,
                        palette = barPalette,
                        primary = true,
                        enabled = draft.name.isNotBlank() && draft.body.isNotBlank(),
                        onClick = onSaveSkill,
                    )
                }
                PlaygroundStep.LIBRARY -> {
                    BarActionButton(
                        title = "新建 AI 技能",
                        icon = PicoIcons.Outlined.Plus,
                        palette = barPalette,
                        primary = true,
                        onClick = onNewFromLibrary,
                    )
                }
            }
        }
    }

    FloatingToolbarAugment {
        if (showMic) {
            CenteredThreeIslands(
                left = leftIsland,
                center = {
                    CenterMicIsland(barPalette) {
                        val micBg = when {
                            voice.listening -> PicoTheme.colorScheme.interaction
                            voice.recognizing || authorBusy -> FuanColors.DangerControl
                            else -> barPalette.micIdleContainer
                        }
                        val micFg = if (voice.listening || voice.recognizing || authorBusy) {
                            PicoTheme.colorScheme.labelPrimaryLight
                        } else {
                            barPalette.micIdleContent
                        }
                        IconButton(
                            onClick = onMicPress,
                            enabled = !trialBusy && !authorBusy,
                            size = IconButtonDefaults.iconButtonSize(FloatingToolbarTokens.ActionHeight),
                            shape = CircleShape,
                            colors = IconButtonDefaults.iconButtonColors(containerColor = micBg, contentColor = micFg),
                            modifier = Modifier.semantics {
                                contentDescription = if (voice.listening) "发送语音" else "语音输入"
                            },
                        ) {
                            Icon(
                                when {
                                    voice.listening -> StarIcons.Send
                                    voice.recognizing -> StarIcons.Close
                                    else -> StarIcons.Mic
                                },
                                contentDescription = null,
                                modifier = Modifier.size(FloatingToolbarTokens.MicIconSize),
                                tint = micFg,
                            )
                        }
                    }
                },
                right = rightIsland,
            )
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(FloatingToolbarTokens.IslandGap),
            ) {
                leftIsland?.invoke()
                rightIsland()
            }
        }
    }
}

@Composable
private fun BarActionButton(
    title: String,
    palette: WindowChromePalette,
    icon: ImageVector? = null,
    primary: Boolean = false,
    enabled: Boolean = true,
    loading: Boolean = false,
    onClick: () -> Unit,
) {
    val container = if (primary) FuanColors.PrimaryActionFill else Color.Transparent
    val fg = when {
        !enabled -> if (primary) FuanColors.OnPrimaryAction.copy(alpha = 0.5f) else palette.disabled
        primary -> FuanColors.OnPrimaryAction
        else -> palette.primary
    }
    Button(
        onClick = onClick,
        enabled = enabled,
        size = ButtonDefaults.Regular,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = fg),
        contentPadding = PaddingValues(horizontal = if (primary) 20.dp else 16.dp),
        modifier = Modifier
            .height(FloatingToolbarTokens.ActionHeight)
            .then(if (primary) Modifier.vibrantEffect(Vibrant.None) else Modifier)
            .semantics { contentDescription = title },
    ) {
        if (loading) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
        } else if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(FloatingToolbarTokens.LabelIconSize), tint = fg)
            Spacer(Modifier.width(FloatingToolbarTokens.LabelIconGap))
        }
        Text(title, color = fg, maxLines = 1)
    }
}

// =========================================================================
// 窗内规范 TitleBar（对齐 PICO TitleBar 与 SettingsRightHeader）
// =========================================================================

@Composable
private fun StudioTitleBar(
    step: PlaygroundStep,
    skillName: String,
    scene: SkillScene,
    isRawMode: Boolean,
    trialBusy: Boolean,
    lastTrace: SkillTraceReport?,
    palette: WindowChromePalette,
    onLeadingClick: () -> Unit,
    onImportClick: () -> Unit,
    onToggleRawMode: () -> Unit,
) {
    val titleText = when (step) {
        PlaygroundStep.CHOOSE_SCENE -> "创建 AI 技能"
        PlaygroundStep.DESCRIBE -> "描述想让 AI 做什么"
        PlaygroundStep.REVIEW -> "审阅并调整技能"
        PlaygroundStep.TRIAL -> "试跑：${skillName.ifBlank { "未命名技能" }}"
        PlaygroundStep.SAVE -> "保存与分享技能"
        PlaygroundStep.LIBRARY -> "我的 AI 技能"
    }
    TitleBar(
        modifier = Modifier.fillMaxWidth().heightIn(min = 76.dp),
        titleAlignment = TitleAlignment.Center,
        leadingActions = {
            IconButton(
                onClick = onLeadingClick,
                size = IconButtonDefaults.Small,
                modifier = Modifier.semantics {
                    contentDescription = if (step == PlaygroundStep.CHOOSE_SCENE) "关闭技能工坊" else "返回上一步"
                },
            ) {
                Icon(
                    if (step == PlaygroundStep.CHOOSE_SCENE) FuanIcons.Close else FuanIcons.Back,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
        },
        title = {
            Text(titleText, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        trailingActions = {
            when (step) {
                PlaygroundStep.CHOOSE_SCENE, PlaygroundStep.LIBRARY -> {
                    Button(
                        onClick = onImportClick,
                        size = ButtonDefaults.Small,
                        modifier = Modifier.semantics { contentDescription = "导入技能" },
                    ) { Text("导入技能", maxLines = 1) }
                }
                PlaygroundStep.DESCRIBE -> {
                    StatusBadgePill(
                        text = "当前场景：${scene.label}",
                        textColor = FuanColors.aiAccent(palette.isDark),
                        bgColor = FuanColors.aiTint(palette.isDark),
                        borderColor = FuanColors.aiBorder(palette.isDark),
                    )
                }
                PlaygroundStep.REVIEW -> {
                    Button(
                        onClick = onToggleRawMode,
                        size = ButtonDefaults.Small,
                        modifier = Modifier.semantics { contentDescription = if (isRawMode) "返回标准视图" else "切换为原文编辑" },
                    ) { Text(if (isRawMode) "返回标准视图" else "切换为原文编辑", maxLines = 1) }
                }
                PlaygroundStep.TRIAL -> {
                    when {
                        trialBusy -> StatusBadgePill(
                            text = "试跑中…",
                            textColor = FuanColors.aiAccent(palette.isDark),
                            bgColor = FuanColors.aiTint(palette.isDark),
                        )
                        lastTrace != null && lastTrace.succeeded -> StatusBadgePill(
                            text = "试跑完成",
                            textColor = FuanColors.success(palette.isDark),
                            bgColor = FuanColors.success(palette.isDark).copy(alpha = 0.14f),
                        )
                        lastTrace != null -> StatusBadgePill(
                            text = "需要调整",
                            textColor = FuanColors.warning(palette.isDark),
                            bgColor = FuanColors.warning(palette.isDark).copy(alpha = 0.14f),
                        )
                    }
                }
                PlaygroundStep.SAVE -> {
                    if (lastTrace?.succeeded == true) {
                        StatusBadgePill(
                            text = "已试跑验证",
                            textColor = FuanColors.success(palette.isDark),
                            bgColor = FuanColors.success(palette.isDark).copy(alpha = 0.14f),
                        )
                    }
                }
            }
        },
    )
}

// =========================================================================
// 第 1 步：选场景
// =========================================================================

@Composable
private fun ChooseSceneStepView(
    selected: SkillScene,
    palette: WindowChromePalette,
    onSelectScene: (SkillScene) -> Unit,
) {
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            "你想在哪类空间里使用这个技能？",
            style = PicoTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = palette.primary,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "每个技能专注于一处日常使用场景，点击选择即可进入下一步",
            style = PicoTheme.typography.bodyMedium,
            color = palette.secondary,
        )
        Spacer(Modifier.height(22.dp))

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SceneChoiceCard(
                scene = SkillScene.NOTE,
                icon = PicoIcons.Outlined.Article,
                description = "整理当前正在阅读或编辑的单篇笔记、改写段落、添加标签或生成新笔记。",
                examples = listOf("提取待办", "润色摘要", "整理标签"),
                selected = selected == SkillScene.NOTE,
                palette = palette,
                modifier = Modifier.weight(1f),
                onClick = { onSelectScene(SkillScene.NOTE) },
            )
            SceneChoiceCard(
                scene = SkillScene.CANVAS,
                icon = FuanIcons.CanvasGrid,
                description = "在无限画布与桌面沙盘中自动放置便签卡片、梳理连线并排好分组。",
                examples = listOf("生成分组", "整理排布", "补充便签"),
                selected = selected == SkillScene.CANVAS,
                palette = palette,
                modifier = Modifier.weight(1f),
                onClick = { onSelectScene(SkillScene.CANVAS) },
            )
            SceneChoiceCard(
                scene = SkillScene.STAR_MAP,
                icon = StarIcons.Graph,
                description = "在 3D 记忆星图里按条件点亮星辰、聚拢同类笔记或合成脉络画布。",
                examples = listOf("聚拢星团", "关联探索", "转成画布"),
                selected = selected == SkillScene.STAR_MAP,
                palette = palette,
                modifier = Modifier.weight(1f),
                onClick = { onSelectScene(SkillScene.STAR_MAP) },
            )
        }

        Spacer(Modifier.height(18.dp))
        val hint = when (selected) {
            SkillScene.NOTE -> "保存后将出现在笔记右侧 AI 快捷入口中"
            SkillScene.CANVAS -> "保存后将出现在画布右侧 AI 快捷入口中"
            SkillScene.STAR_MAP -> "保存后将出现在全空间星图控制台卡片中"
        }
        Text(hint, style = PicoTheme.typography.bodySmall, color = palette.secondary)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SceneChoiceCard(
    scene: SkillScene,
    icon: ImageVector,
    description: String,
    examples: List<String>,
    selected: Boolean,
    palette: WindowChromePalette,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    val bg = if (selected) FuanColors.PrimaryActionFill.copy(alpha = 0.09f) else palette.cardFill
    val borderColor = if (selected) FuanColors.PrimaryActionFill else palette.divider
    val borderWidth = if (selected) 1.5.dp else 1.dp
    Column(
        modifier
            .height(250.dp)
            .clip(shape)
            .background(bg, shape)
            .border(borderWidth, borderColor, shape)
            .spatialHoverEffect()
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(20.dp)
            .semantics { contentDescription = "选择场景 ${scene.label}" },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(FuanColors.PrimaryActionFill.copy(alpha = 0.14f), RoundedCornerShape(13.dp))
                    .vibrantEffect(Vibrant.None),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp), tint = palette.accentLink)
            }
            Box(
                Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(if (selected) FuanColors.PrimaryActionFill else palette.controlFill, CircleShape)
                    .vibrantEffect(Vibrant.None),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Icon(FuanIcons.Check, contentDescription = null, modifier = Modifier.size(14.dp), tint = FuanColors.OnPrimaryAction)
                }
            }
        }
        Text(scene.label, style = PicoTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = palette.primary)
        Text(description, style = PicoTheme.typography.bodySmall, color = palette.secondary, modifier = Modifier.weight(1f))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            examples.forEach { ex ->
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(palette.controlFill, CircleShape)
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                ) {
                    Text(ex, style = PicoTheme.typography.labelSmall, color = palette.secondary)
                }
            }
        }
    }
}

// =========================================================================
// 第 2 步：描述想让 AI 做什么
// =========================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DescribeIdeaStepView(
    scene: SkillScene,
    ideaPrompt: String,
    onIdeaChange: (String) -> Unit,
    listening: Boolean,
    authorBusy: Boolean,
    palette: WindowChromePalette,
) {
    val suggestions = remember(scene) {
        when (scene) {
            SkillScene.NOTE -> listOf(
                "提炼三档待办" to "通读这篇笔记，把散落想法按「本周必做」「延后待定」「灵感备忘」分成三组清单插入文末，保留原文并补上标签。",
                "会议纪要整理" to "把这篇零散会议记录整理为「核心决定」「待办事项」「后续跟进」三段结构化纪要。",
                "只读生成导语" to "结合笔记正文和图片，写一段 120 字摘要放在总结里，不要改动我原有正文。",
            )
            SkillScene.CANVAS -> listOf(
                "三组拆解卡片" to "阅读当前画布卡片，按「背景」「方案」「结论」整理成三个分组并连好逻辑箭头。",
                "补充行动便签" to "找出画布里还没细化的要点，在旁边补充可执行的小步骤便签并连线。",
                "一键整理对齐" to "保持画布所有内容不变，重新梳理分组位置并让排布更清晰好读。",
            )
            SkillScene.STAR_MAP -> listOf(
                "近 7 天活跃复盘" to "找出最近 7 天修改过的笔记，点亮它们并聚拢到眼前方便回顾。",
                "按主题合画布" to "找出和当前主题相关的所有笔记，整理生成一张结构脉络画布。",
                "寻找未打标签笔记" to "在星图中搜出尚未打标签的零散笔记并聚拢到面前。",
            )
        }
    }

    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
    ) {
        val cardShape = RoundedCornerShape(22.dp)
        Column(
            Modifier
                .fillMaxWidth()
                .clip(cardShape)
                .background(palette.cardFill, cardShape)
                .border(1.dp, palette.divider, cardShape)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("用自己的话说出希望 AI 完成的效果", style = PicoTheme.typography.titleSmall, color = palette.primary)
            Box(Modifier.fillMaxWidth().height(160.dp)) {
                if (ideaPrompt.isEmpty()) {
                    Text(
                        "例如：读完我这篇长笔记，把需要做的事抽成待办放在末尾，保持原文不要删改…",
                        style = PicoTheme.typography.bodyLarge,
                        color = palette.tertiary,
                    )
                }
                BasicTextField(
                    value = ideaPrompt,
                    onValueChange = onIdeaChange,
                    enabled = !authorBusy && !listening,
                    textStyle = TextStyle(
                        fontSize = PicoTheme.typography.bodyLarge.fontSize,
                        lineHeight = PicoTheme.typography.bodyLarge.lineHeight,
                        color = palette.primary,
                    ),
                    cursorBrush = SolidColor(palette.accentLink),
                    modifier = Modifier.fillMaxSize().semantics { contentDescription = "技能想法输入框" },
                )
            }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    if (listening) "正在聆听语音… 再次点击底栏按钮结束" else "也可以直接点击下方正圆麦克风口述需求",
                    style = PicoTheme.typography.bodySmall,
                    color = if (listening) FuanColors.dangerText(palette.isDark) else palette.secondary,
                    modifier = if (listening) Modifier.vibrantEffect(Vibrant.None) else Modifier,
                )
                if (ideaPrompt.isNotEmpty()) {
                    Button(
                        onClick = { onIdeaChange("") },
                        enabled = !authorBusy,
                        size = ButtonDefaults.Small,
                    ) { Text("清空重填", maxLines = 1) }
                }
            }
        }

        Spacer(Modifier.height(18.dp))
        Text("或者点一个常见想法直接开始：", style = PicoTheme.typography.labelLarge, color = palette.secondary)
        Spacer(Modifier.height(10.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            suggestions.forEach { (title, prompt) ->
                Button(
                    onClick = { onIdeaChange(prompt) },
                    enabled = !authorBusy,
                    size = ButtonDefaults.Small,
                    modifier = Modifier.semantics { contentDescription = "填入示例 $title" },
                ) {
                    Text(title, maxLines = 1)
                }
            }
        }
    }
}

// =========================================================================
// 第 3 步：审阅并调整技能 + 主动勾选工具（读取与查看 / 修改与新建）
// =========================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewAndToolsStepView(
    draft: SpatialSkill,
    isRawMode: Boolean,
    rawText: String,
    rawError: String?,
    feedback: String,
    authorBusy: Boolean,
    palette: WindowChromePalette,
    onNameChange: (String) -> Unit,
    onToggleTool: (String) -> Unit,
    onRawTextChange: (String) -> Unit,
    onFeedbackChange: (String) -> Unit,
    onApplyFeedback: () -> Unit,
) {
    val (readTools, writeTools) = remember(draft.scene) { SpatialSkillSandbox.groupedLegalToolsFor(draft.scene) }
    val enabledTools = remember(draft) { draft.sanitizedTools().toSet() }
    val leftScroll = rememberScrollState()
    val rightScroll = rememberScrollState()

    Row(
        Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 左列：名称、执行步骤/原文编辑与轻量对话微调
        Column(
            Modifier.weight(1.15f).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val nameShape = RoundedCornerShape(16.dp)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(nameShape)
                    .background(palette.cardFill, nameShape)
                    .border(1.dp, palette.divider, nameShape)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                StatusBadgePill(
                    text = draft.scene.label,
                    textColor = FuanColors.aiAccent(palette.isDark),
                    bgColor = FuanColors.aiTint(palette.isDark),
                )
                BasicTextField(
                    value = draft.name,
                    onValueChange = onNameChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        fontSize = PicoTheme.typography.titleMedium.fontSize,
                        fontWeight = FontWeight.Bold,
                        color = palette.primary,
                    ),
                    cursorBrush = SolidColor(palette.accentLink),
                    modifier = Modifier.weight(1f).semantics { contentDescription = "技能名称" },
                )
            }

            val boxShape = RoundedCornerShape(18.dp)
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(boxShape)
                    .background(palette.cardFill, boxShape)
                    .border(1.dp, palette.divider, boxShape)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (isRawMode) "Skill 原文编辑" else "执行步骤说明",
                        style = PicoTheme.typography.labelLarge,
                        color = palette.primary,
                    )
                    Text(
                        if (isRawMode) "勾选右侧工具会同步更新这里" else "也可点右上角切换原文直接修改",
                        style = PicoTheme.typography.bodySmall,
                        color = palette.tertiary,
                    )
                }
                if (isRawMode) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        Box(Modifier.fillMaxSize().verticalScroll(leftScroll)) {
                            BasicTextField(
                                value = rawText,
                                onValueChange = onRawTextChange,
                                textStyle = TextStyle(
                                    fontSize = PicoTheme.typography.bodySmall.fontSize,
                                    lineHeight = PicoTheme.typography.bodyMedium.lineHeight,
                                    fontFamily = FontFamily.Monospace,
                                    color = palette.primary,
                                ),
                                cursorBrush = SolidColor(palette.accentLink),
                                modifier = Modifier.fillMaxSize().semantics { contentDescription = "技能原文编辑器" },
                            )
                        }
                        ScrollIndicator(state = leftScroll, orientation = Orientation.Vertical)
                    }
                    if (rawError != null) {
                        Text(
                            rawError,
                            style = PicoTheme.typography.bodySmall,
                            color = FuanColors.dangerText(palette.isDark),
                            modifier = Modifier.vibrantEffect(Vibrant.None),
                        )
                    }
                } else {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        Box(Modifier.fillMaxSize().verticalScroll(leftScroll)) {
                            BasicTextField(
                                value = draft.body,
                                onValueChange = { onRawTextChange(SpatialSkillCodec.encode(draft.copy(body = it))) },
                                textStyle = TextStyle(
                                    fontSize = PicoTheme.typography.bodyMedium.fontSize,
                                    lineHeight = PicoTheme.typography.bodyLarge.lineHeight,
                                    color = palette.primary,
                                ),
                                cursorBrush = SolidColor(palette.accentLink),
                                modifier = Modifier.fillMaxSize().semantics { contentDescription = "执行步骤编辑框" },
                            )
                        }
                        ScrollIndicator(state = leftScroll, orientation = Orientation.Vertical)
                    }
                }
            }

            InlineFeedbackRow(
                value = feedback,
                placeholder = "告诉 AI 哪里要改，例如：不要改标签，只列前三项…",
                buttonLabel = "调整",
                busy = authorBusy,
                palette = palette,
                onValueChange = onFeedbackChange,
                onSubmit = onApplyFeedback,
            )
        }

        // 右列：允许调用的工具（清晰分成「读取与查看」与「修改与新建」两组，直接点击开启/关闭）
        val rightShape = RoundedCornerShape(18.dp)
        Column(
            Modifier
                .weight(0.85f)
                .fillMaxHeight()
                .clip(rightShape)
                .background(palette.cardFill, rightShape)
                .border(1.dp, palette.divider, rightShape)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("允许调用的工具", style = PicoTheme.typography.titleSmall, color = palette.primary)
                Text(
                    "已开启 ${enabledTools.size} 项",
                    style = PicoTheme.typography.labelMedium,
                    color = palette.accentLink,
                    modifier = Modifier.vibrantEffect(Vibrant.None),
                )
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rightScroll),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("读取与查看", style = PicoTheme.typography.labelMedium, color = palette.secondary)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            readTools.forEach { desc ->
                                val on = desc.name in enabledTools
                                ToggleableChip(
                                    label = { Text(if (on) "✓ ${desc.label}" else "+ ${desc.label}", maxLines = 1) },
                                    isToggleOn = on,
                                    onClick = { onToggleTool(desc.name) },
                                    chipSize = ChipsDefaults.Small,
                                    modifier = Modifier.semantics { contentDescription = "工具 ${desc.label}" },
                                )
                            }
                        }
                    }

                    if (writeTools.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("修改与新建", style = PicoTheme.typography.labelMedium, color = palette.secondary)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                writeTools.forEach { desc ->
                                    val on = desc.name in enabledTools
                                    ToggleableChip(
                                        label = { Text(if (on) "✓ ${desc.label}" else "+ ${desc.label}", maxLines = 1) },
                                        isToggleOn = on,
                                        onClick = { onToggleTool(desc.name) },
                                        chipSize = ChipsDefaults.Small,
                                        modifier = Modifier.semantics { contentDescription = "工具 ${desc.label}" },
                                    )
                                }
                            }
                        }
                    }
                }
                ScrollIndicator(state = rightScroll, orientation = Orientation.Vertical)
            }

            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.controlFill, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(draft.impactHint, style = PicoTheme.typography.bodySmall, color = palette.secondary)
            }
        }
    }
}

// =========================================================================
// 第 4 步：选择试跑对象并实测调优
// =========================================================================

@Composable
private fun TrialAndRefineStepView(
    draft: SpatialSkill,
    matchedTarget: PlaygroundTargetHandle?,
    availableTargets: List<PlaygroundTargetHandle>,
    lastTrace: SkillTraceReport?,
    feedback: String,
    authorBusy: Boolean,
    trialBusy: Boolean,
    palette: WindowChromePalette,
    onSelectTarget: (String) -> Unit,
    onEnableBlockedAndRerun: (List<String>) -> Unit,
    onFeedbackChange: (String) -> Unit,
    onRefineAndRerun: () -> Unit,
) {
    var targetMenuOpen by remember { mutableStateOf(false) }
    val stepScroll = rememberScrollState()
    val resultScroll = rememberScrollState()

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 顶部单行「试跑对象」条
        val stripShape = RoundedCornerShape(16.dp)
        Row(
            Modifier
                .fillMaxWidth()
                .clip(stripShape)
                .background(palette.cardFill, stripShape)
                .border(1.dp, palette.divider, stripShape)
                .padding(start = 16.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("试跑对象", style = PicoTheme.typography.labelLarge, color = palette.secondary)
                val targetLabel = when {
                    draft.scene == SkillScene.STAR_MAP -> "全空间星图（点试跑后将进入星空实测）"
                    matchedTarget != null -> "${draft.scene.label}《${matchedTarget.title}》"
                    else -> "未检测到已打开的${draft.scene.label}，请先在主窗打开一篇${draft.scene.label}"
                }
                Text(
                    targetLabel,
                    style = PicoTheme.typography.titleSmall,
                    color = if (draft.scene == SkillScene.STAR_MAP || matchedTarget != null) {
                        palette.primary
                    } else {
                        FuanColors.warning(palette.isDark)
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (draft.scene != SkillScene.STAR_MAP && matchedTarget == null) {
                        Modifier.vibrantEffect(Vibrant.None)
                    } else {
                        Modifier
                    },
                )
            }

            if (draft.scene != SkillScene.STAR_MAP && availableTargets.isNotEmpty()) {
                Box {
                    Button(
                        onClick = { targetMenuOpen = true },
                        size = ButtonDefaults.Small,
                        modifier = Modifier.semantics { contentDescription = "切换试跑对象" },
                    ) { Text("切换对象", maxLines = 1) }

                    if (targetMenuOpen) {
                        Menu(onDismissRequest = { targetMenuOpen = false }) {
                            availableTargets.forEach { t ->
                                MenuItem(
                                    title = { Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    trailingIcon = if (t.windowKey == matchedTarget?.windowKey) {
                                        { Icon(FuanIcons.Check, null, Modifier.size(16.dp)) }
                                    } else {
                                        null
                                    },
                                    onClick = {
                                        targetMenuOpen = false
                                        onSelectTarget(t.windowKey)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        // 中部左右对照：左「执行过程」+ 右「试跑结果」
        Row(
            Modifier.weight(1f).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val panelShape = RoundedCornerShape(18.dp)
            Column(
                Modifier
                    .weight(0.95f)
                    .fillMaxHeight()
                    .clip(panelShape)
                    .background(palette.cardFill, panelShape)
                    .border(1.dp, palette.divider, panelShape)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("执行过程", style = PicoTheme.typography.labelLarge, color = palette.primary)
                    lastTrace?.let {
                        Text("${it.totalDurationMs} ms", style = PicoTheme.typography.labelSmall, color = palette.tertiary)
                    }
                }

                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (lastTrace == null) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                if (draft.scene == SkillScene.STAR_MAP) {
                                    "点击底栏「进入星图试跑」\n在 3D 星空中实测完成后自动带你回看每一步"
                                } else {
                                    "点击右下角「重跑」在「${matchedTarget?.title ?: draft.scene.label}」上实际运行"
                                },
                                style = PicoTheme.typography.bodySmall,
                                color = palette.secondary,
                            )
                        }
                    } else {
                        Column(
                            Modifier.fillMaxSize().verticalScroll(stepScroll),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            lastTrace.steps.forEach { step ->
                                val stepColor = if (step.blocked) {
                                    FuanColors.dangerText(palette.isDark)
                                } else {
                                    FuanColors.success(palette.isDark)
                                }
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(palette.controlFill)
                                        .padding(10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Box(
                                        Modifier
                                            .size(22.dp)
                                            .clip(CircleShape)
                                            .background(stepColor.copy(alpha = 0.16f), CircleShape)
                                            .vibrantEffect(Vibrant.None),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            if (step.blocked) "!" else step.index.toString(),
                                            style = PicoTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = stepColor,
                                        )
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            SpatialSkillSandbox.describeTool(step.toolName).label,
                                            style = PicoTheme.typography.labelLarge,
                                            color = palette.primary,
                                        )
                                        Text(step.summary, style = PicoTheme.typography.bodySmall, color = palette.secondary)
                                    }
                                }
                            }
                        }
                        ScrollIndicator(state = stepScroll, orientation = Orientation.Vertical)
                    }
                }

                if (lastTrace != null && lastTrace.blockedTools.isNotEmpty()) {
                    val missingLabels = lastTrace.blockedTools.joinToString("、") {
                        SpatialSkillSandbox.describeTool(it).label
                    }
                    val warnColor = FuanColors.warning(palette.isDark)
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(warnColor.copy(alpha = 0.14f))
                            .vibrantEffect(Vibrant.None)
                            .padding(11.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            "需要开启「$missingLabels」才能完成刚才这一步",
                            style = PicoTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = warnColor,
                        )
                        Button(
                            onClick = { onEnableBlockedAndRerun(lastTrace.blockedTools) },
                            enabled = !authorBusy && !trialBusy,
                            size = ButtonDefaults.Small,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = FuanColors.PrimaryActionFill,
                                contentColor = FuanColors.OnPrimaryAction,
                            ),
                            modifier = Modifier.semantics { contentDescription = "开启缺失工具并重跑" },
                        ) { Text("开启并重跑", maxLines = 1) }
                    }
                }
            }

            Column(
                Modifier
                    .weight(1.05f)
                    .fillMaxHeight()
                    .clip(panelShape)
                    .background(palette.cardFill, panelShape)
                    .border(1.dp, palette.divider, panelShape)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("试跑结果", style = PicoTheme.typography.labelLarge, color = palette.primary)
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.controlFill)
                        .padding(12.dp),
                ) {
                    if (lastTrace == null) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("准备就绪", style = PicoTheme.typography.titleSmall, color = palette.primary)
                            Text(
                                "本次将使用已开启的工具：${draft.permissionDetailSummary}。\n${draft.impactHint}",
                                style = PicoTheme.typography.bodySmall,
                                color = palette.secondary,
                            )
                        }
                    } else {
                        Column(
                            Modifier.fillMaxSize().verticalScroll(resultScroll),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(lastTrace.outcomeSummary, style = PicoTheme.typography.titleSmall, color = palette.primary)
                            Text("执行对象：${lastTrace.targetLabel}", style = PicoTheme.typography.bodySmall, color = palette.secondary)
                            if (lastTrace.usedTools.isNotEmpty()) {
                                Text(
                                    "实际用到：${lastTrace.usedTools.joinToString("、") { SpatialSkillSandbox.describeTool(it).label }}",
                                    style = PicoTheme.typography.bodySmall,
                                    color = palette.secondary,
                                )
                            }
                            if (lastTrace.succeeded) {
                                Text(
                                    "如果发现细节需要微调，可直接在下方告诉 AI 哪里不对并重跑，或点左下角撤销刚才改动。",
                                    style = PicoTheme.typography.bodySmall,
                                    color = palette.tertiary,
                                )
                            }
                        }
                        ScrollIndicator(state = resultScroll, orientation = Orientation.Vertical)
                    }
                }
            }
        }

        InlineFeedbackRow(
            value = feedback,
            placeholder = "如果不满意，告诉 AI 哪里不对或想怎么调…",
            buttonLabel = "调整并重跑",
            busy = authorBusy || trialBusy,
            primaryButton = true,
            palette = palette,
            onValueChange = onFeedbackChange,
            onSubmit = onRefineAndRerun,
        )
    }
}

// =========================================================================
// 第 5 步：保存与分享
// =========================================================================

@Composable
private fun SaveAndShareStepView(
    draft: SpatialSkill,
    repo: VaultRepository,
    palette: WindowChromePalette,
    onNameChange: (String) -> Unit,
    onPinnedChange: (Boolean) -> Unit,
    onToast: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hits = remember(draft, repo.index) { SkillPrivacyScanner.scan(draft, repo.index) }

    var shareCopy by remember(draft) { mutableStateOf(draft) }
    var desensitizeRes by remember(draft) { mutableStateOf<DesensitizeResult?>(null) }
    var desensitizing by remember { mutableStateOf(false) }

    val hasSyncConfigured = Fuan.currentOssConfig != null
    val slug = remember(draft) { draft.id.ifBlank { SpatialSkillCodec.slugify(draft.name) } }
    val scroll = rememberScrollState()

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 1. 摘要卡片
            val cardShape = RoundedCornerShape(18.dp)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(cardShape)
                    .background(palette.cardFill, cardShape)
                    .border(1.dp, palette.divider, cardShape)
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    BasicTextField(
                        value = draft.name,
                        onValueChange = onNameChange,
                        singleLine = true,
                        textStyle = TextStyle(
                            fontSize = PicoTheme.typography.titleMedium.fontSize,
                            fontWeight = FontWeight.Bold,
                            color = palette.primary,
                        ),
                        cursorBrush = SolidColor(palette.accentLink),
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "最终技能名称" },
                    )
                    Text(
                        "${draft.scene.label}技能 · ${draft.permissionDetailSummary}",
                        style = PicoTheme.typography.bodySmall,
                        color = palette.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                StatusBadgePill(
                    text = ".fuan/skills/$slug.md",
                    textColor = FuanColors.aiAccent(palette.isDark),
                    bgColor = FuanColors.aiTint(palette.isDark),
                )
            }

            // 2. 官方 ListItem + Switch 开关组（复用 Settings 相同写法）
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(cardShape)
                    .background(palette.cardFill, cardShape)
                    .border(1.dp, palette.divider, cardShape),
            ) {
                ListItem(
                    headlineContent = { Text("固定到${draft.scene.label}快捷入口") },
                    supportingContent = {
                        Text(
                            when (draft.scene) {
                                SkillScene.NOTE -> "在任意笔记右侧 AI 面板顶行直接点击运行"
                                SkillScene.CANVAS -> "在任意画布右侧 AI 面板顶行直接点击运行"
                                SkillScene.STAR_MAP -> "在全空间星图控制台底部快捷卡片区直接点击运行"
                            },
                        )
                    },
                    trailingContent = {
                        Box(Modifier.padding(end = 10.dp)) {
                            Switch(
                                checked = draft.pinned,
                                onCheckedChange = onPinnedChange,
                                modifier = Modifier.semantics { contentDescription = "固定到快捷入口" },
                            )
                        }
                    },
                )
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                ListItem(
                    headlineContent = { Text("随仓库云同步到其他设备") },
                    supportingContent = {
                        Text(
                            if (hasSyncConfigured) "当前仓库已开启云同步，保存后会自动流转到你的其他设备"
                            else "当前仓库未配置云同步，可先本地保存并在设置 → 云同步随时开启",
                        )
                    },
                    trailingContent = {
                        Box(Modifier.padding(end = 10.dp)) {
                            Switch(
                                checked = hasSyncConfigured,
                                onCheckedChange = {
                                    onToast(if (hasSyncConfigured) "云同步已就绪，保存技能即同步" else "请前往主窗 设置 → 云同步 开启")
                                },
                                modifier = Modifier.semantics { contentDescription = "云同步状态" },
                            )
                        }
                    },
                )
            }

            // 3. 导出与自由分享卡
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(cardShape)
                    .background(palette.cardFill, cardShape)
                    .border(1.dp, palette.divider, cardShape)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("导出或分享给其他浮案用户", style = PicoTheme.typography.titleSmall, color = palette.primary)
                        when {
                            hits.isEmpty() -> {
                                Text(
                                    "隐私自检通过：未发现私人笔记名或路径",
                                    style = PicoTheme.typography.bodySmall,
                                    color = FuanColors.success(palette.isDark),
                                    modifier = Modifier.vibrantEffect(Vibrant.None),
                                )
                            }
                            desensitizeRes == null -> {
                                val hitText = hits.take(2).joinToString("、") { "「${it.text}」" }
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        "发现 ${hits.size} 处笔记库私有名称（$hitText）",
                                        style = PicoTheme.typography.bodySmall,
                                        color = FuanColors.warning(palette.isDark),
                                        modifier = Modifier.vibrantEffect(Vibrant.None),
                                    )
                                    Button(
                                        onClick = {
                                            AiServices.init(context)
                                            val cfg = AiServices.config
                                            if (!cfg.isConfigured(AiService.LLM)) {
                                                onToast("请在设置 → AI 服务中配置大模型")
                                                return@Button
                                            }
                                            CloudAiConsent.runWithConsent(context) {
                                                desensitizing = true
                                                scope.launch {
                                                    runCatching {
                                                        withContext(Dispatchers.IO) {
                                                            SkillAuthorModel(OpenAiChatModel(cfg)).desensitizeForShare(draft, hits)
                                                        }
                                                    }.onSuccess { res ->
                                                        shareCopy = res.skill
                                                        desensitizeRes = res
                                                        onToast("已生成脱敏外发副本，你的原版不变")
                                                    }.onFailure { e ->
                                                        if (e is CancellationException) throw e
                                                        onToast(e.message ?: "脱敏失败")
                                                    }
                                                    desensitizing = false
                                                }
                                            }
                                        },
                                        enabled = !desensitizing,
                                        size = ButtonDefaults.Small,
                                    ) {
                                        if (desensitizing) {
                                            CircularProgressIndicator(modifier = Modifier.size(14.dp))
                                            Spacer(Modifier.width(6.dp))
                                        }
                                        Text(if (desensitizing) "处理中…" else "一键脱敏", maxLines = 1)
                                    }
                                }
                            }
                            else -> {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        "外发副本已完成脱敏（本地原版不受影响）",
                                        style = PicoTheme.typography.bodySmall,
                                        color = FuanColors.success(palette.isDark),
                                        modifier = Modifier.vibrantEffect(Vibrant.None),
                                    )
                                    Button(
                                        onClick = {
                                            shareCopy = draft
                                            desensitizeRes = null
                                        },
                                        size = ButtonDefaults.Small,
                                    ) { Text("还原原文", maxLines = 1) }
                                }
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val text = SpatialSkillCodec.encode(shareCopy)
                                PickerWindow.exportMarkdown(context, "$slug.md", text) { _, msg ->
                                    onToast(msg)
                                }
                            },
                            size = ButtonDefaults.Small,
                            modifier = Modifier.semantics { contentDescription = "导出 md 文件" },
                        ) { Text("导出 .md", maxLines = 1) }
                        Button(
                            onClick = {
                                copyTextToClipboard(context, "浮案技能 ${shareCopy.name}", SpatialSkillCodec.encode(shareCopy))
                                onToast("已复制技能文本")
                            },
                            size = ButtonDefaults.Small,
                            modifier = Modifier.semantics { contentDescription = "复制分享文本" },
                        ) { Text("复制分享文本", maxLines = 1) }
                    }
                }
            }
        }
        ScrollIndicator(state = scroll, orientation = Orientation.Vertical)
    }
}

// =========================================================================
// 附页：我的技能库（从顶部 Augment 切入）
// =========================================================================

@Composable
private fun MySkillsLibraryView(
    repo: VaultRepository,
    filter: SkillFilter,
    onFilterChange: (SkillFilter) -> Unit,
    palette: WindowChromePalette,
    onTuneSkill: (SpatialSkill) -> Unit,
    onCopyBuiltIn: (SpatialSkill) -> Unit,
    onShareSkill: (SpatialSkill) -> Unit,
    onDeleteSkill: (SpatialSkill) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val customSkills = remember(repo.skills, filter) {
        repo.skills.filter { filter.scene == null || it.scene == filter.scene }
    }
    val builtInSkills = remember(repo.settings.disabledBuiltInSkills, filter) {
        com.fuan.notes.core.ai.BuiltInSkills.all
            .filter { filter.scene == null || it.scene == filter.scene }
            .map { it.copy(enabled = it.id !in repo.settings.disabledBuiltInSkills) }
    }
    val scroll = rememberScrollState()

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SegmentControl(modifier = Modifier.width(340.dp)) {
                SkillFilter.entries.forEach { item ->
                    SegmentItem(
                        selected = filter == item,
                        onClick = { onFilterChange(item) },
                        modifier = Modifier.weight(1f).semantics { contentDescription = "筛选 ${item.label}" },
                        title = { Text(item.label, maxLines = 1) },
                    )
                }
            }
            Text(
                "保存在 .fuan/skills/，自动随你的笔记库流转",
                style = PicoTheme.typography.bodySmall,
                color = palette.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(
                Modifier.fillMaxSize().verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (customSkills.isEmpty()) {
                    val emptyShape = RoundedCornerShape(16.dp)
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(emptyShape)
                            .background(palette.cardFill, emptyShape)
                            .border(1.dp, palette.divider, emptyShape)
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("还没有自建技能", style = PicoTheme.typography.titleSmall, color = palette.primary)
                        Text(
                            "点击右下角「新建 AI 技能」用自己的话做一个，或者复制下方的内置样板来修改。",
                            style = PicoTheme.typography.bodySmall,
                            color = palette.secondary,
                        )
                    }
                } else {
                    Text("我的技能（${customSkills.size} 项）", style = PicoTheme.typography.labelLarge, color = palette.secondary)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        customSkills.chunked(2).forEach { pair ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                pair.forEach { skill ->
                                    key(skill.id) {
                                        LibrarySkillCard(
                                            skill = skill,
                                            palette = palette,
                                            modifier = Modifier.weight(1f),
                                            onTune = { onTuneSkill(skill) },
                                            onShare = { onShareSkill(skill) },
                                            onTogglePinned = { scope.launch { repo.setSkillPinned(skill.id, !skill.pinned) } },
                                            onToggleEnabled = { enabled -> scope.launch { repo.setSkillEnabled(skill.id, enabled) } },
                                            onCopy = { onCopyBuiltIn(skill) },
                                            onDelete = { onDeleteSkill(skill) },
                                        )
                                    }
                                }
                                if (pair.size == 1) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }

                Text("内置样板（可复制来改）", style = PicoTheme.typography.labelLarge, color = palette.secondary)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    builtInSkills.chunked(2).forEach { pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            pair.forEach { sample ->
                                key(sample.id) {
                                    val cardShape = RoundedCornerShape(16.dp)
                                    Column(
                                        Modifier
                                            .weight(1f)
                                            .clip(cardShape)
                                            .background(palette.cardFill, cardShape)
                                            .border(1.dp, palette.divider, cardShape)
                                            .padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Text(sample.name, style = PicoTheme.typography.titleSmall, color = palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                            StatusBadgePill(sample.scene.label, palette.secondary, palette.controlFill)
                                        }
                                        Text(sample.body, style = PicoTheme.typography.bodySmall, color = palette.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Switch(
                                                checked = sample.enabled,
                                                onCheckedChange = { repo.setBuiltInSkillEnabled(sample.id, it) },
                                                modifier = Modifier.semantics { contentDescription = "启用内置 ${sample.name}" },
                                            )
                                            Button(
                                                onClick = { onCopyBuiltIn(sample) },
                                                size = ButtonDefaults.Small,
                                            ) { Text("复制来改", maxLines = 1) }
                                        }
                                    }
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
            ScrollIndicator(state = scroll, orientation = Orientation.Vertical)
        }
    }
}

@Composable
private fun LibrarySkillCard(
    skill: SpatialSkill,
    palette: WindowChromePalette,
    modifier: Modifier = Modifier,
    onTune: () -> Unit,
    onShare: () -> Unit,
    onTogglePinned: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val cardShape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .clip(cardShape)
            .background(palette.cardFill, cardShape)
            .border(1.dp, palette.divider, cardShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                skill.name,
                style = PicoTheme.typography.titleSmall,
                color = palette.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            StatusBadgePill(
                text = skill.scene.label,
                textColor = FuanColors.aiAccent(palette.isDark),
                bgColor = FuanColors.aiTint(palette.isDark),
            )
            Box {
                IconButton(
                    onClick = { menuOpen = true },
                    size = IconButtonDefaults.Small,
                    modifier = Modifier.semantics { contentDescription = "更多操作 ${skill.name}" },
                ) { Icon(PicoIcons.Outlined.Ellipsis, null, Modifier.size(16.dp)) }
                if (menuOpen) {
                    Menu(onDismissRequest = { menuOpen = false }) {
                        MenuItem(
                            title = { Text(if (skill.pinned) "取消固定" else "固定到快捷入口") },
                            onClick = { menuOpen = false; onTogglePinned() },
                        )
                        MenuItem(
                            title = { Text("复制一份") },
                            onClick = { menuOpen = false; onCopy() },
                        )
                        MenuItem(
                            title = { Text("删除", color = PicoTheme.colorScheme.error) },
                            leadingIcon = { Icon(PicoIcons.Outlined.Delete, null, Modifier.size(16.dp), tint = PicoTheme.colorScheme.error) },
                            onClick = { menuOpen = false; onDelete() },
                        )
                    }
                }
            }
        }
        Text(skill.body, style = PicoTheme.typography.bodySmall, color = palette.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Switch(
                checked = skill.enabled,
                onCheckedChange = onToggleEnabled,
                modifier = Modifier.semantics { contentDescription = "启用 ${skill.name}" },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = onShare, size = ButtonDefaults.Small) { Text("导出", maxLines = 1) }
                Button(onClick = onTune, size = ButtonDefaults.Small) { Text("调优", maxLines = 1) }
            }
        }
    }
}

// =========================================================================
// 共用轻量行内控件
// =========================================================================

@Composable
private fun InlineFeedbackRow(
    value: String,
    placeholder: String,
    buttonLabel: String,
    busy: Boolean,
    primaryButton: Boolean = false,
    palette: WindowChromePalette,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    val rowShape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(palette.cardFill, rowShape)
            .border(1.dp, palette.divider, rowShape)
            .padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text(placeholder, style = PicoTheme.typography.bodySmall, color = palette.tertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                enabled = !busy,
                textStyle = TextStyle(fontSize = PicoTheme.typography.bodySmall.fontSize, color = palette.primary),
                cursorBrush = SolidColor(palette.accentLink),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { if (value.isNotBlank() && !busy) onSubmit() }),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = placeholder },
            )
        }
        Button(
            onClick = onSubmit,
            enabled = value.isNotBlank() && !busy,
            size = ButtonDefaults.Small,
            colors = if (primaryButton) {
                ButtonDefaults.buttonColors(containerColor = FuanColors.PrimaryActionFill, contentColor = FuanColors.OnPrimaryAction)
            } else {
                ButtonDefaults.buttonColors()
            },
            modifier = Modifier
                .then(if (primaryButton) Modifier.vibrantEffect(Vibrant.None) else Modifier)
                .semantics { contentDescription = buttonLabel },
        ) { Text(buttonLabel, maxLines = 1) }
    }
}

@Composable
private fun StatusBadgePill(
    text: String,
    textColor: Color,
    bgColor: Color,
    borderColor: Color? = null,
) {
    Row(
        Modifier
            .clip(CircleShape)
            .background(bgColor, CircleShape)
            .then(if (borderColor != null) Modifier.border(1.dp, borderColor, CircleShape) else Modifier)
            .vibrantEffect(Vibrant.None)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = PicoTheme.typography.labelMedium, color = textColor, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}
