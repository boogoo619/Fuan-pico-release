package com.fuan.notes.ui.shell

import android.os.Bundle
import android.util.Log
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.fuan.notes.app.DebugProps
import com.fuan.notes.app.Fuan
import com.fuan.notes.core.ai.AgentOutcome
import com.fuan.notes.core.ai.CanvasLightboxPhotoContext
import com.fuan.notes.core.ai.SkillScene
import com.fuan.notes.core.ai.VoiceAgentRunner
import com.fuan.notes.core.canvas.CanvasItemKind
import com.fuan.notes.core.editor.EditState
import com.fuan.notes.core.settings.ResolvedSession
import com.fuan.notes.core.settings.WindowSession
import com.fuan.notes.core.stereo.CaptureCompletionEvent
import com.fuan.notes.core.stereo.CaptureDeliveryBehavior
import com.fuan.notes.core.stereo.CaptureEntryKind
import com.fuan.notes.core.stereo.CaptureOrigin
import com.fuan.notes.core.stereo.PhotoPlaylistExtractor
import com.fuan.notes.core.stereo.StereoCaptureMode
import com.fuan.notes.core.stereo.deliveryBehaviorFor
import com.fuan.notes.core.stereo.formatNewPhotoNoteMarkdown
import com.fuan.notes.core.stereo.suggestedPhotoNoteBaseName
import com.fuan.notes.data.stereo.StereoDisplayCache
import com.fuan.notes.data.ai.PlaygroundTargetHandle
import com.fuan.notes.data.ai.SkillPlaygroundCoordinator
import com.fuan.notes.ui.camera.CameraSessionCoordinator
import com.fuan.notes.ui.starfield.StarFieldLauncher
import com.fuan.notes.core.vault.FileKind
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.data.StartupPrefs
import com.fuan.notes.data.VaultRepository
import com.fuan.notes.data.ai.AiServices
import com.fuan.notes.data.ai.CloudAiConsent
import com.fuan.notes.ui.canvas.CanvasSelection
import com.fuan.notes.ui.canvas.CanvasToolbar
import com.fuan.notes.ui.canvas.CanvasToolbarMetrics
import com.fuan.notes.ui.canvas.ModelPreviewOverlay
import com.fuan.notes.ui.common.AiCommandBar
import com.fuan.notes.ui.common.FuanIcons
import com.fuan.notes.ui.common.FuanMotion
import com.fuan.notes.ui.common.FuanToastHost
import com.fuan.notes.ui.common.FuanToastHostState
import com.fuan.notes.ui.common.CanvasAiInspectorContent
import com.fuan.notes.ui.common.CloudAiConsentOverlay
import com.fuan.notes.ui.common.DialogButtonRow
import com.fuan.notes.ui.common.FolderIcon
import com.fuan.notes.ui.common.InlineVoiceController
import com.fuan.notes.ui.common.NoteAiInspectorContent
import com.fuan.notes.ui.common.PhotoIntentContext
import com.fuan.notes.ui.common.PhotoIntentFloatingBar
import com.fuan.notes.ui.common.PhotoIntentInputRow
import com.fuan.notes.ui.common.PhotoQuickIntentChips
import com.fuan.notes.ui.common.SpatialBackHandler
import com.fuan.notes.ui.common.WindowGuideLightHost
import com.fuan.notes.ui.common.icon
import com.fuan.notes.ui.common.loadBitmap
import com.fuan.notes.ui.common.photoQuickIntents
import com.fuan.notes.ui.common.rememberHasPhysicalKeyboard
import com.fuan.notes.ui.common.rememberReduceMotion
import com.fuan.notes.ui.note.NoteInlineReviewBar
import com.fuan.notes.ui.note.NoteMediaImport
import com.fuan.notes.ui.note.NotePalette
import com.fuan.notes.ui.note.NoteToolbar
import com.fuan.notes.ui.note.NoteWebViewHost
import com.fuan.notes.ui.note.WindowChromePalette
import com.fuan.notes.ui.page.PageDialog
import com.fuan.notes.ui.page.PageState
import com.fuan.notes.ui.page.PhotoLightboxOrigin
import com.fuan.notes.ui.photo.PhotoAiController
import com.fuan.notes.ui.photo.PhotoAiInspectorContent
import com.fuan.notes.ui.photo.PhotoAiTurn
import com.fuan.notes.ui.photo.PhotoHostRouteResult
import com.fuan.notes.ui.photo.PhotoLightboxOverlay
import com.fuan.notes.ui.photo.StartPagePhotoAiController
import com.fuan.notes.ui.photo.StartPagePhotoAiPanel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.Article
import com.pico.spatial.ui.design.icons.outlined.Plus
import com.pico.spatial.ui.design.windows.AlertDialog
import com.pico.spatial.ui.design.windows.Sheet
import com.pico.spatial.ui.design.windows.Subwindow
import com.pico.spatial.ui.design.windows.SubwindowPlacement
import com.pico.spatial.ui.foundation.geometry.DpOffset3D
import com.pico.spatial.ui.foundation.geometry.NormalizedPoint3D
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.vibrantEffect
import com.pico.spatial.ui.foundation.window.Augment
import com.pico.spatial.ui.foundation.window.AugmentContentAlignment
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.Material
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import com.pico.spatial.ui.platform.LocalSpatialContainerStateManager
import com.pico.spatial.ui.platform.ability.UpperLimbRenderMode
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.OpenStageResult
import com.pico.spatial.ui.platform.containers.StageStyle
import com.pico.spatial.ui.platform.containers.WindowContainerScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class RightAiRoute {
    PHOTO_AI,
    START_PAGE_PHOTO_AI,
    CANVAS_AI,
    NOTE_AI,
}

/** 外壳的尺寸（AVP `ShellView`）。 */
object ShellMetrics {
    /** 并排对照里单页卡片相对窗口边缘的基准边距与圆角差值。 */
    val Inset = 12.dp
    /** PICO 窗口圆角固定 32 dp（规范）；卡片圆角与窗口保持同心。 */
    val WindowRadius = 32.dp
}

internal fun resolveEffectiveInitialPath(
    initialRepo: VaultRepository?,
    currentRepo: VaultRepository,
    initialPath: String?,
): String? = if (initialRepo === currentRepo) initialPath else null

/**
 * 窗口外壳：
 * - 侧栏：主窗左侧的独立 `Subwindow`（宽 360 dp、距主窗 24 dp），绕右缘按当前主窗宽自适应向用户内倾；
 *   开关侧栏不改变主窗尺寸，顶栏、底栏与正文卡片均静止不动。
 * - 顶部标签条：窗口上方的 `Augment`。
 * - 底部操作条：三岛同心悬浮胶囊（`FloatingToolbar`），随标签内容切换。
 * - 每个标签是一个位置：笔记、画布或起始页。
 *
 * @param initialPath 新窗口的第一个标签；null 为起始页。
 */
@Composable
fun WindowContainerScope.ShellWindow(
    initialPath: String?,
    sidebarInitiallyOpen: Boolean,
    isPrimaryWindow: Boolean = false,
) {
    PicoTheme {
        var initialRepo by remember { mutableStateOf(Fuan.repository) }
        val repo = Fuan.repository
        if (initialRepo == null && repo != null) {
            initialRepo = repo
        }
        val error = Fuan.loadError

        // 窗口容器级实测尺寸与空容器防抖态保持在 key(repo) 之外：切仓不丢尺寸、不误触发 resizing 闪白。
        var windowWidth by remember { mutableStateOf(1280.dp) }
        var windowHeight by remember { mutableStateOf(720.dp) }
        var resizing by remember { mutableStateOf(false) }
        var seenRealSize by remember { mutableStateOf(false) }
        // 拖拽窗口时是否清空内容（空容器模式）。默认开；`debug.fuan.shell.blank 0` 可关掉做对照。
        val blankOnResize = remember { mutableStateOf(true) }
        LaunchedEffect(windowWidth, windowHeight) {
            // 第一帧是占位默认值，不是用户拖动
            if (!seenRealSize) {
                seenRealSize = true
                return@LaunchedEffect
            }
            resizing = true
            delay(ShellTiers.ResizeSettleMs)
            resizing = false
        }

        when {
            repo != null -> key(repo) {
                ShellContent(
                    repo = repo,
                    initialPath = resolveEffectiveInitialPath(initialRepo, repo, initialPath),
                    sidebarInitiallyOpen = sidebarInitiallyOpen,
                    isPrimaryWindow = isPrimaryWindow,
                    windowWidth = windowWidth,
                    windowHeight = windowHeight,
                    resizing = resizing,
                    blankOnResize = blankOnResize,
                    onWindowSizeChanged = { width, height ->
                        windowWidth = width
                        windowHeight = height
                    },
                )
            }
            error != null -> Message("仓库加载失败：$error")
            else -> Message("正在打开仓库…")
        }
    }
}

@Composable
private fun WindowContainerScope.ShellContent(
    repo: VaultRepository,
    initialPath: String?,
    sidebarInitiallyOpen: Boolean,
    isPrimaryWindow: Boolean,
    windowWidth: Dp,
    windowHeight: Dp,
    resizing: Boolean,
    blankOnResize: MutableState<Boolean>,
    onWindowSizeChanged: (Dp, Dp) -> Unit,
) {
    val navigator = LocalSpatialNavigator.current
    val scope = rememberCoroutineScope()
    val toastHost = remember(scope) { FuanToastHostState(scope) }
    DisposableEffect(toastHost) {
        onDispose { toastHost.clear() }
    }
    val context = LocalContext.current
    remember { StartupPrefs.init(context) }
    remember { AiServices.init(context) }
    val aiUiVisible = AiServices.isUiVisible
    val resolvedSession = remember(repo) {
        if (isPrimaryWindow && initialPath == null) {
            WindowSession.resolveForStartup(
                mode = StartupPrefs.mode,
                saved = repo.savedSession,
                defaultSidebarOpen = sidebarInitiallyOpen,
                firstLaunchPath = repo.consumeFirstLaunchPath(),
            ) { path ->
                repo.index.files[path] != null && (FileKind.of(path) == FileKind.NOTE || FileKind.of(path) == FileKind.CANVAS)
            }
        } else {
            ResolvedSession(listOf(initialPath), activeIndex = 0, sidebarOpen = sidebarInitiallyOpen)
        }
    }
    var sidebarOpen by remember(repo) { mutableStateOf(resolvedSession.sidebarOpen) }
    // 宽窄变化时由下面的 LaunchedEffect 写入；只在点击时读，不在组合期读，不会引起重组循环
    val minimalHolder = remember { mutableStateOf(false) }

    val editToken = remember { Any() }
    val state = remember(repo) {
        ShellState(
            repo = repo,
            scope = scope,
            context = context,
            openWindow = { path -> Fuan.openNoteWindow(navigator, path) },
            openStarMap = { path ->
                scope.launch {
                    // 星图（2026-12 重写）：进入时窗口让位，退出后恢复；卡片上点「编辑」时由本窗口打开那篇
                    if (!StarFieldLauncher.open(navigator, path, from = editToken)) {
                        StarFieldLauncher.lastError?.let { toastHost.show(message = it) }
                    }
                }
            },
            notify = { message, action, onAction ->
                toastHost.show(message = message, actionLabel = action, onAction = onAction)
            },
            showSidebar = { if (!minimalHolder.value) sidebarOpen = true },
        ).also { it.startSession(resolvedSession.tabs, resolvedSession.activeIndex) }
    }

    LaunchedEffect(state) { repo.events.collect(state::onVaultEvent) }
    // 星图卡片上点了「编辑」（或画布小卡的「打开」）：退出星图后在本窗口打开这篇并进入编辑态（已有标签开着就切过去）
    LaunchedEffect(state) {
        snapshotFlow { StarFieldLauncher.editRequest to Fuan.starMapOpen }.collect { (path, open) ->
            if (path == null || open || (StarFieldLauncher.origin != null && StarFieldLauncher.origin !== editToken)) return@collect
            StarFieldLauncher.editRequest = null
            // 画布（「已存为画布」小卡的「打开」）只打开，不进编辑态
            val edit = !path.endsWith(".canvas", ignoreCase = true)
            val existing = state.tabs.firstOrNull { it.page.currentPath == path }
            if (existing != null) {
                state.select(existing.id)
                kotlinx.coroutines.delay(150)
                if (edit) existing.page.editing = true
            } else state.openTab(path, editing = edit)
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, navigator, state) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                CameraSessionCoordinator.handleResumePermission(context, navigator) { msg ->
                    state.notify(msg, null, null)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val launchCaptureFor: (CaptureEntryKind, String?, String) -> Unit = { kind, targetPath, folderPath ->
        state.page?.dismissTransientViewer()
        CameraSessionCoordinator.launchCapture(
            context = context,
            navigator = navigator,
            origin = CaptureOrigin(
                windowToken = editToken,
                entryKind = kind,
                targetPath = targetPath,
                folderPath = folderPath,
            ),
        ) { msg -> state.notify(msg, null, null) }
    }

    var pendingPostCapture by remember { mutableStateOf<CaptureCompletionEvent?>(null) }

    lateinit var photoAi: PhotoAiController
    photoAi = remember(repo) {
        PhotoAiController(
            repo = repo,
            context = context,
            scope = scope,
            notify = state.notify,
            isStandaloneWindow = false,
            hostRouter = { path, origin, canvasNodeId, intentText, preRead ->
                val page = state.page
                val preMap = if (preRead != null) mapOf(path to preRead) else emptyMap()
                when (origin) {
                    PhotoLightboxOrigin.NOTE -> {
                        val noteAi = page?.takeIf { it.isNote }?.editor?.ai
                        if (noteAi == null) {
                            PhotoHostRouteResult.FallbackToVision
                        } else {
                            noteAi.runPhotoIntentAndRoute(
                                context = context,
                                paths = listOf(path),
                                userIntent = intentText,
                                onOpenSettings = { state.dialog = ShellDialog.AiSettings },
                                preReadMap = preMap,
                                fromLightbox = true,
                                onCloseLightbox = {
                                    photoAi.dismissUiOnly()
                                    state.page?.dialog = null
                                },
                            )
                        }
                    }
                    PhotoLightboxOrigin.CANVAS -> {
                        val canvasState = page?.takeIf { it.isCanvas }?.canvas
                        val canvasAi = canvasState?.ai
                        if (canvasAi == null) {
                            PhotoHostRouteResult.FallbackToVision
                        } else {
                            var lightboxAnswer: PhotoHostRouteResult? = null
                            val resolvedNodeId = canvasNodeId ?: canvasState.doc.visibleNodes
                                .firstOrNull { it.kind == CanvasItemKind.IMAGE && it.file == path }
                                ?.id
                            val outcome = canvasAi.runPhotoIntentAndRoute(
                                paths = listOf(path),
                                nodeIds = listOfNotNull(resolvedNodeId),
                                userIntent = intentText,
                                onOpenSettings = { state.dialog = ShellDialog.AiSettings },
                                preReadMap = preMap,
                                lightboxContext = CanvasLightboxPhotoContext(
                                    imagePath = path,
                                    nodeId = resolvedNodeId,
                                    onWillModifyCanvas = {
                                        withContext(Dispatchers.Main.immediate) {
                                            photoAi.dismissUiOnly()
                                            state.page?.dialog = null
                                        }
                                    },
                                    onTextAnswer = { answer ->
                                        withContext(Dispatchers.Main.immediate) {
                                            lightboxAnswer = PhotoHostRouteResult.AnswerInLightbox(answer)
                                        }
                                    },
                                ),
                            )
                            when {
                                lightboxAnswer != null -> lightboxAnswer!!
                                outcome is AgentOutcome.Completed -> PhotoHostRouteResult.HandledInHost
                                outcome is AgentOutcome.Failed -> PhotoHostRouteResult.Error("处理失败，请重试")
                                else -> PhotoHostRouteResult.FallbackToVision
                            }
                        }
                    }
                    PhotoLightboxOrigin.LIBRARY -> PhotoHostRouteResult.FallbackToVision
                }
            },
        )
    }
    val startPagePhotoAi = remember(repo) {
        StartPagePhotoAiController(repo = repo, context = context, scope = scope, notify = state.notify)
    }
    DisposableEffect(photoAi, startPagePhotoAi) {
        onDispose {
            photoAi.dispose()
            startPagePhotoAi.dispose()
        }
    }
    LaunchedEffect(aiUiVisible) {
        if (!aiUiVisible) {
            photoAi.close()
            startPagePhotoAi.discard()
            CloudAiConsent.dismiss()
            state.tabs.forEach { tab ->
                tab.page.editor?.ai?.let {
                    it.stop()
                    it.inspectorOpen = false
                    it.dismissCommandBar(restoreFocus = false)
                    it.dismissPhotoIntent()
                }
                tab.page.canvas?.ai?.let {
                    it.stop()
                    it.inspectorOpen = false
                    it.commandBarOpen = false
                    it.dismissPhotoIntent()
                    if (it.confirmRequest != null) it.answerConfirm(false)
                }
            }
        }
    }

    // 拍后回窗分流：仅在相机取景场关闭且本窗口为发起者时消费事件
    LaunchedEffect(state) {
        snapshotFlow { CameraSessionCoordinator.completionEvent to Fuan.cameraStageOpen }.collect { (event, stageOpen) ->
            if (event == null || stageOpen) return@collect
            val consumed = CameraSessionCoordinator.consumeCompletion(editToken) ?: return@collect
            val origin = consumed.origin
            val paths = consumed.savedPaths
            if (paths.isEmpty()) return@collect

            val targetPage = origin.targetPath?.let { p ->
                state.tabs.firstOrNull { it.page.currentPath == p }?.page
            } ?: state.page

            when (deliveryBehaviorFor(origin.entryKind)) {
                CaptureDeliveryBehavior.AUTO_INSERT_EDIT -> {
                    val ctrl = targetPage?.editor
                    if (ctrl != null) {
                        ctrl.insert(NoteMediaImport.formatMarkdown(paths))
                        ctrl.requestEditorFocus()
                        if (AiServices.isUiVisible) {
                            ctrl.ai?.recentCapturedImages = paths
                        }
                    }
                    if (AiServices.isUiVisible) {
                        state.notify("已插入 ${paths.size} 张空间照片", "AI 读图") {
                            ctrl?.ai?.openPhotoIntent(paths)
                                ?: state.notify("当前页面暂不支持 AI 读图", null, null)
                        }
                    } else {
                        state.notify("已插入 ${paths.size} 张空间照片", null, null)
                    }
                }
                CaptureDeliveryBehavior.AUTO_ADD_CANVAS -> {
                    val canvas = targetPage?.canvas
                    canvas?.addImagesBatch(paths)
                    if (AiServices.isUiVisible) {
                        state.notify("已加入 ${paths.size} 张空间照片", "AI 读图") {
                            canvas?.ai?.openPhotoIntent(paths)
                                ?: state.notify("当前页面暂不支持 AI 读图", null, null)
                        }
                    } else {
                        state.notify("已加入 ${paths.size} 张空间照片", null, null)
                    }
                }
                CaptureDeliveryBehavior.ASK_CREATE_NOTE -> {
                    pendingPostCapture = consumed
                }
            }
        }
    }

    if (isPrimaryWindow) {
        LaunchedEffect(state, repo) {
            snapshotFlow { state.captureSession(sidebarOpen) }
                .distinctUntilChanged()
                .collect { session -> repo.scheduleSessionSave(session) }
        }
    }
    DisposableEffect(state, repo, isPrimaryWindow) {
        onDispose {
            if (isPrimaryWindow) repo.flushSession()
            state.dispose()
        }
    }
    ReportShownNotes(state)
    WindowLifecycle(repo)
    MinimizeDuringStarMap(state)
    ResizeDebugHook(blankOnResize) {
        val page = state.page
        val kind = when {
            page == null || page.currentPath == null -> CaptureEntryKind.START_PAGE
            page.isCanvas -> CaptureEntryKind.CANVAS
            page.editing -> CaptureEntryKind.NOTE_EDIT
            else -> CaptureEntryKind.SIDEBAR
        }
        val targetPath = if (kind == CaptureEntryKind.SIDEBAR) null else page?.currentPath
        val folder = if (kind == CaptureEntryKind.SIDEBAR) {
            state.sidebar.folder
        } else {
            page?.currentPath?.let(VaultPaths::parent) ?: state.sidebar.folder
        }
        launchCaptureFor(kind, targetPath, folder)
    }

    // 画布持续显示，用户可以看着内容调整窗口大小。
    val activeCanvas = state.page?.isCanvas == true && !state.comparing
    val blankContent = resizing && blankOnResize.value && !state.comparing && !activeCanvas
    val chromePalette = WindowChromePalette.of(state.display.theme)
    // 非「显示」类底栏弹层（反链 / 插入 / 更多）打开时，平滑压暗后方主笔记窗、左侧侧栏与顶部标签栏。
    var backdropDimmed by remember { mutableStateOf(false) }
    var sidebarSearchFocusTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(state.currentId, state.comparing, state.page?.isNote) {
        if (state.comparing || state.page?.isNote != true) backdropDimmed = false
    }
    val dimAlpha by animateFloatAsState(
        targetValue = if (backdropDimmed) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "popoverBackdropDim",
    )
    val dimOverlayColor = if (dimAlpha > 0.005f) {
        chromePalette.dimScrim.copy(alpha = chromePalette.dimScrim.alpha * dimAlpha)
    } else {
        Color.Transparent
    }
    val density = LocalDensity.current
    val converter = LocalPhysicalLengthConverter.current
    val viewDistanceDp = remember(converter) {
        val measured = runCatching {
            converter.lengthToDp(SubwindowGeometry.DefaultViewDistanceMeters, LengthUnit.Meters).value
        }.getOrDefault(0f)
        SubwindowGeometry.resolveViewDistanceDp(measured)
    }

    val sizeModifier = Modifier.onSizeChanged {
        onWindowSizeChanged(with(density) { it.width.toDp() }, with(density) { it.height.toDp() })
    }
    // 侧栏为独立 Subwindow，非对照态下主窗宽度即正文宽度。
    val noteAreaWidth = windowWidth
    CompareWiring(state, DpSize(windowWidth, windowHeight), noteAreaWidth)
    // —— 窄窗自适应（docs/features/window-layout.md）——
    // 读 minimalHolder 而不是现算：进出最小形态用两个阈值（迟滞），拖拽停在边界上时不来回翻。
    val minimal = ShellTiers.isMinimal(noteAreaWidth, minimalHolder.value)

    val hasPhysicalKeyboard = rememberHasPhysicalKeyboard()
    val activePage = state.page
    val viewImageDialog = activePage?.dialog as? PageDialog.ViewImage
    val previewModelDialog = activePage?.dialog as? PageDialog.PreviewModel
    var lightboxCurrentPath by remember(viewImageDialog) { mutableStateOf(viewImageDialog?.path) }
    var lightboxDarkroom by remember(viewImageDialog == null) { mutableStateOf(false) }
    var photoAiPanelFocused by remember(viewImageDialog == null) { mutableStateOf(false) }
    LaunchedEffect(viewImageDialog) {
        if (viewImageDialog == null && photoAi.isOpen) {
            photoAi.close()
        }
        if (viewImageDialog != null) {
            backdropDimmed = false
        }
    }
    LaunchedEffect(state.dialog) {
        if (state.dialog == null) {
            photoAi.refreshConfigStatus()
        }
    }
    val activeNoteAi = activePage?.takeIf { it.isNote }?.editor?.ai
    val activeCanvasAi = activePage?.takeIf { it.isCanvas }?.canvas?.ai

    val playgroundWindowKey = remember(state) { "shell-${System.identityHashCode(state)}" }
    val windowFocused by LocalSpatialContainerStateManager.current.isFocused
    LaunchedEffect(windowFocused, playgroundWindowKey) {
        if (windowFocused) SkillPlaygroundCoordinator.markFocused(playgroundWindowKey)
    }
    DisposableEffect(
        playgroundWindowKey,
        activePage,
        activePage?.currentPath,
        activeNoteAi,
        activeCanvasAi,
    ) {
        val handle = when {
            activePage != null && activePage.isNote && activeNoteAi != null -> {
                val p = activePage.currentPath.orEmpty()
                PlaygroundTargetHandle(
                    windowKey = playgroundWindowKey,
                    scene = SkillScene.NOTE,
                    path = p,
                    title = VaultPaths.fileName(p).ifEmpty { "当前笔记" },
                    runSkill = { sk, trace -> activeNoteAi.runSkill(context, sk, trace) },
                    undoLastTrial = { activeNoteAi.undoLastTrial() },
                )
            }
            activePage != null && activePage.isCanvas && activeCanvasAi != null -> {
                val p = activePage.currentPath.orEmpty()
                PlaygroundTargetHandle(
                    windowKey = playgroundWindowKey,
                    scene = SkillScene.CANVAS,
                    path = p,
                    title = VaultPaths.fileName(p).ifEmpty { "当前画布" },
                    runSkill = { sk, trace -> activeCanvasAi.runSkill(sk, trace) },
                    undoLastTrial = { activeCanvasAi.undoLastTrial() },
                )
            }
            else -> null
        }
        if (handle != null) {
            SkillPlaygroundCoordinator.registerTarget(handle)
        } else {
            SkillPlaygroundCoordinator.unregisterTarget(playgroundWindowKey)
        }
        onDispose { }
    }
    DisposableEffect(playgroundWindowKey) {
        onDispose { SkillPlaygroundCoordinator.unregisterTarget(playgroundWindowKey) }
    }
    val noteImagePaths = remember(activePage?.editor?.doc?.text, activePage?.currentPath, state.repo.index) {
        val ctrl = activePage?.takeIf { it.isNote }?.editor ?: return@remember emptyList()
        PhotoPlaylistExtractor.fromNote(ctrl.doc.text, ctrl.doc.path, state.repo.index)
    }
    val canvasImageNodes = remember(activePage?.canvas?.doc, activePage?.isCanvas) {
        val canvas = activePage?.takeIf { it.isCanvas }?.canvas ?: return@remember emptyList()
        canvas.doc.visibleNodes.filter { it.kind == CanvasItemKind.IMAGE && !it.file.isNullOrBlank() }
    }
    val noteContainsCurrentPhoto = photoAi.currentPath != null && photoAi.currentPath in noteImagePaths
    val noteInspectorOpen = activeNoteAi?.inspectorOpen == true
    val canvasHasConfirm = activeCanvasAi?.confirmRequest != null
    val canvasInspectorOpen = activeCanvasAi?.let { it.inspectorOpen || it.confirmRequest != null } == true
    val photoAiOpen = viewImageDialog != null && photoAi.isOpen
    val startPageAiOpen = startPagePhotoAi.isOpen
    val activeRightRoute = if (!aiUiVisible) null else when {
        photoAiOpen -> RightAiRoute.PHOTO_AI
        startPageAiOpen -> RightAiRoute.START_PAGE_PHOTO_AI
        canvasInspectorOpen -> RightAiRoute.CANVAS_AI
        noteInspectorOpen -> RightAiRoute.NOTE_AI
        else -> null
    }
    val showAiFallbackOverlay = aiUiVisible && (minimal || state.comparing) && !photoAiOpen && (
        startPageAiOpen ||
            (activeNoteAi?.let { it.inspectorOpen && it.hasInspectorContent } == true) ||
            canvasHasConfirm
        )
    val aiSidebarOpen = noteInspectorOpen || canvasInspectorOpen
    val aiSidebarBadge = !aiSidebarOpen && ((activeNoteAi?.hasInspectorContent == true) || canvasHasConfirm)

    val onInsertPhotoAiToNote: ((String) -> Unit)? = activePage?.takeIf { it.isNote }?.editor?.let { ctrl ->
        { markdown ->
            ctrl.ai?.insertPhotoMarkdownWithUndo(markdown, activePage.editing)
            photoAi.close()
            state.page?.dialog = null
        }
    }
    val onInsertPhotoAiToCanvas: ((String) -> Unit)? = activePage?.takeIf { it.isCanvas }?.canvas?.let { canvasState ->
        { text ->
            val srcPath = photoAi.currentPath.orEmpty()
            canvasState.addStickyForImage(srcPath, text, sourceNodeId = photoAi.currentCanvasNodeId)
            photoAi.close()
            state.page?.dialog = null
        }
    }
    val openNoteFromPhotoAi: (String) -> Unit = { createdPath ->
        val existing = state.tabs.firstOrNull { it.page.currentPath == createdPath }
        if (existing != null) {
            state.select(existing.id)
        } else if (state.page?.currentPath == null) {
            state.page?.open(createdPath)
        } else {
            state.openTab(createdPath)
        }
    }
    val onOrganizePhotoToNewNote: (PhotoAiTurn) -> Unit = { turn ->
        val folder = activePage?.currentPath?.let(VaultPaths::parent)?.takeUnless { it == "附件" }
            ?: state.sidebar.folder
        photoAi.close()
        state.page?.dialog = null
        startPagePhotoAi.startOrganize(
            paths = listOf(turn.path),
            folderPath = folder,
            userIntent = turn.question,
            onOpenSettings = { state.dialog = ShellDialog.AiSettings },
            fallbackVisionResult = turn.visionResult,
            fallbackQuestion = turn.question,
            fallbackOcrOnly = turn.isOcrOnly,
        )
    }

    val toggleLightboxPhotoAi: (String) -> Unit = { path ->
        val dialog = viewImageDialog
        if (photoAi.isOpen && photoAi.currentPath == path) {
            photoAi.close()
        } else if (dialog != null) {
            val nodeId = if (dialog.origin == PhotoLightboxOrigin.CANVAS) {
                dialog.canvasNodeId ?: activePage?.takeIf { it.isCanvas }?.canvas?.doc?.visibleNodes
                    ?.firstOrNull { it.kind == CanvasItemKind.IMAGE && it.file == path }
                    ?.id
            } else null
            photoAi.openFor(path, origin = dialog.origin, canvasNodeId = nodeId)
        }
    }

    val toggleCommandBar = {
        when {
            viewImageDialog != null -> toggleLightboxPhotoAi(lightboxCurrentPath ?: viewImageDialog.path)
            activeNoteAi != null -> activeNoteAi.toggleCommandBar()
            activeCanvasAi != null -> activeCanvasAi.commandBarOpen = !activeCanvasAi.commandBarOpen
        }
    }

    val activeCanvasState = state.page?.takeIf { it.isCanvas && !state.comparing }?.canvas
    val activeNoteCtrl = activePage?.takeIf { it.isNote }?.editor
    val dismissTarget = ShellDismissOrder.resolve(
        ShellDismissSnapshot(
            hasCommandOrPhotoIntentBar = activeNoteAi?.commandBarOpen == true ||
                activeCanvasAi?.commandBarOpen == true ||
                activeNoteAi?.photoIntentTarget != null ||
                activeCanvasAi?.photoIntentTarget != null,
            hasPostCaptureSheet = pendingPostCapture != null,
            photoAiOpen = photoAiOpen,
            photoLightboxOpen = viewImageDialog != null,
            modelPreviewOpen = previewModelDialog != null,
            hasShellOrPageDialog = state.dialog != null ||
                (state.page?.dialog != null && viewImageDialog == null && previewModelDialog == null),
            hasToolbarPanelOrMenu = activeNoteCtrl?.toolbarPanelOpen == true ||
                activeCanvasState?.let {
                    it.panel != null || it.menuFor != null || it.groupConfirmation != null ||
                        it.renamingGroup != null || it.renamingModel != null || it.labelingEdge != null
                } == true,
            sidebarSearching = sidebarOpen && !state.comparing && !minimal && state.sidebar.searching,
            hasNoteAiPendingDiff = activeNoteAi?.let {
                (it.draft != null || it.pendingTagDiff != null) && !it.busy
            } == true,
            noteEditing = activePage?.isNote == true && activePage.editing,
            hasCanvasSubstate = activeCanvasState?.let {
                it.editingId != null || it.isDrawing || it.connectingFrom != null ||
                    it.isSelecting || it.selection != CanvasSelection.None
            } == true,
            rightAiPanelOpen = activeRightRoute != null && !photoAiOpen,
        ),
    )

    val performDismiss: (ShellDismissTarget) -> Boolean = { target ->
        when (target) {
            ShellDismissTarget.COMMAND_OR_PHOTO_INTENT -> {
                if (activeNoteAi?.commandBarOpen == true) {
                    activeNoteAi.dismissCommandBar(restoreFocus = true)
                }
                if (activeCanvasAi?.commandBarOpen == true) {
                    activeCanvasAi.commandBarOpen = false
                }
                if (activeNoteAi?.photoIntentTarget != null) {
                    activeNoteAi.dismissPhotoIntent()
                }
                if (activeCanvasAi?.photoIntentTarget != null) {
                    activeCanvasAi.dismissPhotoIntent()
                }
                true
            }
            ShellDismissTarget.POST_CAPTURE_SHEET -> {
                pendingPostCapture = null
                true
            }
            ShellDismissTarget.PHOTO_AI_PANEL -> {
                photoAi.close()
                true
            }
            ShellDismissTarget.PHOTO_LIGHTBOX -> {
                photoAi.close()
                state.page?.dialog = null
                true
            }
            ShellDismissTarget.MODEL_PREVIEW -> {
                state.page?.dialog = null
                true
            }
            ShellDismissTarget.SHELL_OR_PAGE_DIALOG -> {
                if (state.dialog != null) state.dialog = null
                else state.page?.dialog = null
                true
            }
            ShellDismissTarget.TOOLBAR_PANEL -> {
                activeNoteCtrl?.onDismissToolbarPanel?.invoke()
                activeCanvasState?.let { c ->
                    c.panel = null
                    c.menuFor = null
                    c.dismissGroupAction()
                    c.renamingGroup = null
                    c.renamingModel = null
                    c.labelingEdge = null
                }
                true
            }
            ShellDismissTarget.SIDEBAR_SEARCH -> {
                state.sidebar.endSearch()
                true
            }
            ShellDismissTarget.NOTE_AI_DIFF -> {
                activeNoteAi?.discard()
                true
            }
            ShellDismissTarget.NOTE_EDITING -> {
                if (activePage?.isNote == true && activePage.editing) {
                    activePage.editing = false
                    activePage.repo.flushAll()
                }
                true
            }
            ShellDismissTarget.CANVAS_SUBSTATE -> {
                activeCanvasState?.let { c ->
                    when {
                        c.editingId != null -> c.finishEditing()
                        c.isDrawing -> c.exitDrawMode()
                        c.connectingFrom != null -> c.tapBackground(null)
                        c.isSelecting -> c.toggleSelecting()
                        c.selection != CanvasSelection.None -> c.selection = CanvasSelection.None
                    }
                }
                true
            }
            ShellDismissTarget.RIGHT_AI_PANEL -> {
                when (activeRightRoute) {
                    RightAiRoute.START_PAGE_PHOTO_AI -> startPagePhotoAi.discard()
                    RightAiRoute.NOTE_AI -> activeNoteAi?.inspectorOpen = false
                    RightAiRoute.CANVAS_AI -> activeCanvasAi?.let {
                        if (it.confirmRequest != null) it.answerConfirm(false) else it.inspectorOpen = false
                    }
                    RightAiRoute.PHOTO_AI, null -> Unit
                }
                true
            }
            ShellDismissTarget.NONE -> false
        }
    }

    SpatialBackHandler(enabled = dismissTarget != ShellDismissTarget.NONE) {
        performDismiss(dismissTarget)
    }

    val isImeProtectedEscapeTarget = dismissTarget == ShellDismissTarget.NOTE_EDITING ||
        (dismissTarget == ShellDismissTarget.CANVAS_SUBSTATE && activeCanvasState?.editingId != null)

    val commandShortcutModifier = Modifier
        .onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            if (e.key == Key.Escape) {
                if (isImeProtectedEscapeTarget) return@onPreviewKeyEvent false
                return@onPreviewKeyEvent performDismiss(dismissTarget)
            }
            val diffAi = activeNoteAi?.takeIf { (it.draft != null || it.pendingTagDiff != null) && !it.busy }
            if (e.isCtrlPressed && e.key == Key.Tab && viewImageDialog == null && state.tabs.size > 1) {
                val curIdx = state.tabs.indexOfFirst { it.id == state.currentId }.coerceAtLeast(0)
                val step = if (e.isShiftPressed) -1 else 1
                val nextIdx = (curIdx + step + state.tabs.size) % state.tabs.size
                state.select(state.tabs[nextIdx].id)
                return@onPreviewKeyEvent true
            }
            if (e.isAltPressed && !e.isCtrlPressed && !e.isMetaPressed && viewImageDialog == null) {
                when (e.key) {
                    Key.DirectionLeft -> if (activePage != null && !activePage.editing && activeCanvasState?.editingId == null && state.dialog == null && !(sidebarOpen && state.sidebar.searching)) {
                        activePage.back()
                        return@onPreviewKeyEvent true
                    }
                    Key.DirectionRight -> if (activePage != null && !activePage.editing && activeCanvasState?.editingId == null && state.dialog == null && !(sidebarOpen && state.sidebar.searching)) {
                        activePage.forward()
                        return@onPreviewKeyEvent true
                    }
                    Key.DirectionUp -> if (diffAi != null) {
                        diffAi.prevChange()
                        return@onPreviewKeyEvent true
                    }
                    Key.DirectionDown -> if (diffAi != null) {
                        diffAi.nextChange()
                        return@onPreviewKeyEvent true
                    }
                    else -> Unit
                }
            }
            if (!(e.isCtrlPressed || e.isMetaPressed)) return@onPreviewKeyEvent false
            when (e.key) {
                Key.J -> if (aiUiVisible && (viewImageDialog != null || activeNoteAi != null || activeCanvasAi != null)) {
                    toggleCommandBar()
                    true
                } else false
                Key.E -> if (viewImageDialog == null && activePage?.isNote == true && !activePage.editing && activePage.editor != null) {
                    activePage.editing = true
                    true
                } else false
                Key.T -> if (!e.isShiftPressed && viewImageDialog == null && state.dialog == null) {
                    state.addStartTab()
                    true
                } else false
                Key.W -> if (!e.isShiftPressed && viewImageDialog == null && state.dialog == null && state.tabs.size > 1) {
                    state.current?.let { state.close(it.id) }
                    true
                } else false
                Key.Backslash -> if (!state.comparing && !minimal) {
                    sidebarOpen = !sidebarOpen
                    true
                } else false
                Key.F -> if (e.isShiftPressed && !state.comparing && !minimal) {
                    sidebarOpen = true
                    state.sidebar.searching = true
                    sidebarSearchFocusTick++
                    true
                } else false
                Key.Enter, Key.NumPadEnter -> {
                    val draft = diffAi?.draft
                    if (draft != null && draft.conflictAt == null) {
                        diffAi.apply(draft.id)
                        true
                    } else false
                }
                Key.Equals, Key.Plus, Key.NumPadAdd -> if (viewImageDialog == null && activePage?.isNote == true) {
                    state.updateDisplay { it.withBodyFontSize(it.bodyFontSize + com.fuan.notes.core.settings.EditorTypography.STEP) }
                    true
                } else false
                Key.Minus, Key.NumPadSubtract -> if (viewImageDialog == null && activePage?.isNote == true) {
                    state.updateDisplay { it.withBodyFontSize(it.bodyFontSize - com.fuan.notes.core.settings.EditorTypography.STEP) }
                    true
                } else false
                Key.Zero -> if (viewImageDialog == null && activePage?.isNote == true && activeCanvasState?.editingId == null && state.dialog == null) {
                    state.updateDisplay { it.withBodyFontSize(com.fuan.notes.core.settings.EditorTypography.DEFAULT) }
                    true
                } else false
                else -> false
            }
        }
        .onKeyEvent { e ->
            if (e.type == KeyEventType.KeyDown && e.key == Key.Escape && isImeProtectedEscapeTarget) {
                performDismiss(dismissTarget)
            } else {
                false
            }
        }

    if (state.comparing) {
        val restore = state.compareRestoreSize
        val minWidth = CompareMetrics.minimumWindowWidth(state.shownColumns, state.tabs.size)
        Box(
            sizeModifier
                .then(commandShortcutModifier)
                .windowConstraints(
                    minWidth = restore?.width ?: minWidth,
                    minHeight = restore?.height ?: CompareMetrics.MinHeight,
                    maxWidth = restore?.width ?: CompareMetrics.MaxWindow,
                    maxHeight = restore?.height ?: CompareMetrics.MaxHeight,
                )
                .fillMaxSize()
                .then(if (viewImageDialog != null) Modifier.graphicsLayer { alpha = 0f } else Modifier),
        ) {
            if (restore == null && state.tabs.size >= 2) {
                CompareRow(state) { tab, interactionLocked, onUserInteract ->
                    PageContent(
                        state = state,
                        page = tab.page,
                        compact = true,
                        interactionLocked = interactionLocked || (state.page?.dialog is PageDialog.ViewImage) || (state.page?.dialog is PageDialog.PreviewModel),
                        hiddenForLightbox = viewImageDialog != null,
                        onEscape = { performDismiss(dismissTarget) },
                        onUserInteract = onUserInteract,
                    )
                }
            }
        }
    } else {
        Box(
            sizeModifier
                .then(commandShortcutModifier)
                // SDK 会保留上次设置的窗口边界，退出对照时必须显式恢复系统范围。
                .windowConstraints(
                    minWidth = if (activeCanvas) CanvasToolbarMetrics.minWindowWidth(density) else 0.dp,
                )
                .fillMaxSize(),
        ) {
            // 拖拽期间保持卡片与 WebView 挂载，仅视觉隐藏留白，停稳 ResizeSettleMs 后立即显现
            PageCard(
                state = state,
                sidebarOpen = sidebarOpen,
                minimal = minimal,
                dimOverlayColor = dimOverlayColor,
                blankContent = blankContent,
                hiddenForLightbox = viewImageDialog != null,
                onEscape = { performDismiss(dismissTarget) },
                onStartPageCapture = {
                    launchCaptureFor(CaptureEntryKind.START_PAGE, null, state.sidebar.folder)
                },
            )
        }
    }

    // 窄窗分档与跨阈值自动收起侧栏：等宽度停稳 AutoCollapseDelayMs 再收起，避免拖过又拖回时误收。
    var previousNoteWidth by remember { mutableStateOf(0.dp) }
    var pendingCollapse by remember { mutableStateOf(false) }
    LaunchedEffect(noteAreaWidth, state.comparing) {
        val previous = previousNoteWidth
        if (state.comparing) {
            minimalHolder.value = false
            pendingCollapse = false
            return@LaunchedEffect
        }
        previousNoteWidth = noteAreaWidth
        minimalHolder.value = ShellTiers.isMinimal(noteAreaWidth, minimalHolder.value)
        when {
            noteAreaWidth <= 0.dp -> Unit
            // 拖回常规档：撤销还没执行的收起（用户可能是拖过去又拖回来）
            noteAreaWidth >= ShellTiers.CollapseSidebarBelow -> pendingCollapse = false
            ShellTiers.shouldAutoCollapse(previous, noteAreaWidth) -> pendingCollapse = true
        }
    }

    LaunchedEffect(noteAreaWidth, pendingCollapse, minimal, state.comparing) {
        if (state.comparing || !(pendingCollapse || minimal)) return@LaunchedEffect
        kotlinx.coroutines.delay(ShellTiers.AutoCollapseDelayMs)
        if (!state.comparing && sidebarOpen) sidebarOpen = false
        pendingCollapse = false
    }

    // 左侧独立 Subwindow 侧栏：绕右缘按当前主窗宽自适应直面用户内倾，平滑过渡；
    // 拖拽主窗时保持挂载并实时跟随主窗宽旋转，进入并排对照或最小形态时自动隐藏；材质与色面随当前窗口显示外观联动。
    val targetSidebarDegree = SubwindowGeometry.adaptiveDegrees(windowWidth, viewDistanceDp)
    val animatedSidebarDegree by animateFloatAsState(
        targetValue = targetSidebarDegree,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "sidebarAngle",
    )
    if (sidebarOpen && !state.comparing && !minimal) {
        Subwindow(
            placement = SubwindowPlacement.Left,
            offset = DpOffset3D(-SubwindowGeometry.Gap, 0.dp, 0.dp),
            rotation3D = SubwindowGeometry.rotationForLeftSubwindow(animatedSidebarDegree),
            focusable = state.sidebar.searching,
        ) {
            Box(Modifier.fillMaxSize().then(commandShortcutModifier)) {
                Sidebar(
                    state = state,
                    palette = chromePalette,
                    onCapture = { folder -> launchCaptureFor(CaptureEntryKind.SIDEBAR, null, folder) },
                    searchFocusTick = sidebarSearchFocusTick,
                )
                if (dimOverlayColor.alpha > 0f) {
                    Box(Modifier.fillMaxSize().background(dimOverlayColor).consumeAllPointers())
                }
            }
        }
    }

    // 唯一统一右侧独立 Subwindow 路由：Lightbox PhotoAi > StartPagePhotoAi > CanvasAi > NoteAi；窄窗/对照自动退回窗内浮层。
    if (activeRightRoute != null && !state.comparing && !minimal) {
        Subwindow(
            placement = SubwindowPlacement.Right,
            offset = DpOffset3D(SubwindowGeometry.Gap, 0.dp, 0.dp),
            rotation3D = SubwindowGeometry.rotationForRightSubwindow(animatedSidebarDegree),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .then(commandShortcutModifier)
                    .onFocusChanged {
                        if (activeRightRoute == RightAiRoute.PHOTO_AI) {
                            photoAiPanelFocused = it.hasFocus
                        }
                    },
            ) {
                AiRightPanelBody(
                    route = activeRightRoute,
                    photoAi = photoAi,
                    startPagePhotoAi = startPagePhotoAi,
                    activeCanvasAi = activeCanvasAi,
                    activeNoteAi = activeNoteAi,
                    noteImagePaths = noteImagePaths,
                    canvasImageNodes = canvasImageNodes,
                    activeCanvasState = activePage?.takeIf { it.isCanvas }?.canvas,
                    noteContainsCurrentPhoto = noteContainsCurrentPhoto,
                    palette = chromePalette,
                    isSubwindow = true,
                    hasPhysicalKeyboard = hasPhysicalKeyboard,
                    onOpenAiSettings = { state.dialog = ShellDialog.AiSettings },
                    onInsertToNote = onInsertPhotoAiToNote,
                    onInsertToCanvas = onInsertPhotoAiToCanvas,
                    onOrganizeToNewNote = onOrganizePhotoToNewNote,
                    onOpenNote = openNoteFromPhotoAi,
                )
                if (dimOverlayColor.alpha > 0f && activeRightRoute != RightAiRoute.PHOTO_AI) {
                    Box(Modifier.fillMaxSize().background(dimOverlayColor).consumeAllPointers())
                }
            }
        }
    }

    // 最小形态下只剩一个标签时不挂顶栏：正文拿到全部空间（docs/features/window-layout.md「最小状态」）
    val showTabBar = !minimal || state.tabs.size > 1
    val barWidth = if (minimal) (noteAreaWidth - 24.dp).coerceAtLeast(160.dp)
    else (noteAreaWidth - 80.dp).coerceIn(320.dp, 1000.dp)
    if (showTabBar) Augment(
        anchor = NormalizedPoint3D(0.5f, 0f, 1f),
        alignment = AugmentContentAlignment.BottomCenter,
        offset = DpOffset3D(0.dp, (-8).dp, 0.dp),
        enableMaterialBackground = false,
        cornerRadius = 0.dp,
        focusable = false,
    ) {
        val tabBarShape = RoundedCornerShape(TabBarMetrics.Radius)
        Box(
            Modifier
                .clip(tabBarShape)
                .backgroundMaterial(style = Material.Regular),
        ) {
            TabBar(
                state = state,
                width = barWidth,
                sidebarOpen = sidebarOpen,
                sidebarEnabled = !state.comparing && !minimal,
                onToggleSidebar = { if (!state.comparing && !minimal) sidebarOpen = !sidebarOpen },
                comparing = state.comparing,
                onCompare = { state.toggleCompare(null) },
                palette = chromePalette,
                minimal = minimal,
                showAiSidebarButton = aiUiVisible,
                aiSidebarEnabled = aiUiVisible && !state.comparing && !minimal && (viewImageDialog != null || activeNoteAi != null || activeCanvasAi != null),
                aiSidebarOpen = aiUiVisible && (if (viewImageDialog != null) photoAi.isOpen else aiSidebarOpen),
                aiSidebarBadge = aiUiVisible && (if (viewImageDialog != null) false else aiSidebarBadge),
                onToggleAiSidebar = {
                    val dialog = viewImageDialog
                    when {
                        dialog != null -> toggleLightboxPhotoAi(lightboxCurrentPath ?: dialog.path)
                        activeNoteAi != null -> activeNoteAi.inspectorOpen = !activeNoteAi.inspectorOpen
                        activeCanvasAi != null -> {
                            if (activeCanvasAi.confirmRequest != null) activeCanvasAi.answerConfirm(false)
                            else activeCanvasAi.inspectorOpen = !activeCanvasAi.inspectorOpen
                        }
                    }
                },
            )
            if (dimOverlayColor.alpha > 0f) {
                Box(Modifier.matchParentSize().background(dimOverlayColor).consumeAllPointers())
            }
        }
    }

    if (viewImageDialog == null) {
        BottomBar(
            state = state,
            contentWidth = noteAreaWidth,
            windowWidth = windowWidth,
            minimal = minimal,
            palette = chromePalette,
            onDimBackdropChange = { backdropDimmed = it },
            onCapture = launchCaptureFor,
        )
    }
    FuanToastHost(state = toastHost, windowWidth = windowWidth)
    // 窗口级引路光（笔记 & 画布共用）：挂在底栏正中麦克风上方，Box 本身无手势不挡下层内容。
    val canvasPage = state.page?.takeIf { it.isCanvas && !state.comparing }?.canvas
    val canvasAi = canvasPage?.ai
    if (aiUiVisible && viewImageDialog == null) {
        when {
            canvasPage != null && canvasAi != null -> Box(Modifier.fillMaxSize().zIndex(15f)) {
                WindowGuideLightHost(
                    driver = canvasAi,
                    theme = canvasPage.theme,
                    semanticsLabel = "画布引路光",
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
            activeNoteAi != null -> Box(Modifier.fillMaxSize().zIndex(15f)) {
                WindowGuideLightHost(
                    driver = activeNoteAi,
                    theme = state.display.canvasTheme,
                    semanticsLabel = "笔记引路光",
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }

    // 窄窗 (< 420 dp) 与并排对照降级：右栏仅在有真实结果或待确认项时退回窗内居中展示浮层，不弹出空白遮罩。
    if (showAiFallbackOverlay) {
        val fallbackRoute = when {
            startPageAiOpen -> RightAiRoute.START_PAGE_PHOTO_AI
            canvasHasConfirm -> RightAiRoute.CANVAS_AI
            else -> RightAiRoute.NOTE_AI
        }
        val allowTapOutsideDismiss = !canvasHasConfirm && activeNoteAi?.pendingNewNote == null && startPagePhotoAi.pendingDraft == null
        val fallbackW = (windowWidth - 28.dp).coerceIn(260.dp, 380.dp)
        val fallbackH = (windowHeight - 96.dp).coerceAtLeast(240.dp)
        Box(
            Modifier
                .fillMaxSize()
                .then(commandShortcutModifier)
                .zIndex(25f)
                .clip(RoundedCornerShape(ShellMetrics.WindowRadius))
                .background(chromePalette.dimScrim)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.type == PointerEventType.Scroll) {
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {
                    if (allowTapOutsideDismiss) {
                        when (fallbackRoute) {
                            RightAiRoute.START_PAGE_PHOTO_AI -> startPagePhotoAi.discard()
                            RightAiRoute.NOTE_AI -> activeNoteAi?.inspectorOpen = false
                            RightAiRoute.CANVAS_AI -> activeCanvasAi?.inspectorOpen = false
                            RightAiRoute.PHOTO_AI -> photoAi.close()
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .width(fallbackW)
                    .heightIn(max = fallbackH)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {},
            ) {
                AiRightPanelBody(
                    route = fallbackRoute,
                    photoAi = photoAi,
                    startPagePhotoAi = startPagePhotoAi,
                    activeCanvasAi = activeCanvasAi,
                    activeNoteAi = activeNoteAi,
                    noteImagePaths = noteImagePaths,
                    canvasImageNodes = canvasImageNodes,
                    activeCanvasState = activePage?.takeIf { it.isCanvas }?.canvas,
                    noteContainsCurrentPhoto = noteContainsCurrentPhoto,
                    palette = chromePalette,
                    isSubwindow = false,
                    hasPhysicalKeyboard = hasPhysicalKeyboard,
                    onOpenAiSettings = { state.dialog = ShellDialog.AiSettings },
                    onInsertToNote = onInsertPhotoAiToNote,
                    onInsertToCanvas = onInsertPhotoAiToCanvas,
                    onOrganizeToNewNote = onOrganizePhotoToNewNote,
                    onOpenNote = openNoteFromPhotoAi,
                )
            }
        }
    }

    // 底部悬浮「照片 AI 读图意图胶囊」（笔记与画布共用）
    val notePhotoTargets = activeNoteAi?.photoIntentTarget
    val canvasPhotoTargets = activeCanvasAi?.photoIntentTarget
    val activePhotoIntentPaths = notePhotoTargets ?: canvasPhotoTargets?.first
    val activePhotoIntentIsNote = notePhotoTargets != null
    var activePhotoPreferDoc by remember(activePhotoIntentPaths) { mutableStateOf(false) }
    LaunchedEffect(activePhotoIntentPaths) {
        val list = activePhotoIntentPaths ?: return@LaunchedEffect
        activePhotoPreferDoc = withContext(Dispatchers.IO) {
            list.any { StereoDisplayCache.inspectCached(state.repo.files.file(it))?.metadata?.captureMode == StereoCaptureMode.DOCUMENT }
        }
    }
    val submitActivePhotoIntent = androidx.compose.runtime.rememberUpdatedState<(String) -> Unit> { intentText ->
        when {
            notePhotoTargets != null -> {
                activeNoteAi?.runPhotoIntent(
                    context = context,
                    paths = notePhotoTargets,
                    userIntent = intentText,
                    onOpenSettings = { state.dialog = ShellDialog.AiSettings },
                )
            }
            canvasPhotoTargets != null -> {
                activeCanvasAi?.runPhotoIntent(
                    paths = canvasPhotoTargets.first,
                    nodeIds = canvasPhotoTargets.second,
                    userIntent = intentText,
                    onOpenSettings = { state.dialog = ShellDialog.AiSettings },
                )
            }
        }
    }
    val floatingPhotoVoice = remember(repo) {
        InlineVoiceController(
            repo = repo,
            context = context,
            scope = scope,
            onUtterance = { spoken -> submitActivePhotoIntent.value(spoken) },
            onNotice = { msg -> state.notify(msg, null, null) },
            onMissingSpeechConfig = {
                state.notify("请在设置 → AI 服务中配置语音识别", "去设置") {
                    state.dialog = ShellDialog.AiSettings
                }
            },
        )
    }
    var floatingPhotoVoiceActive by remember(floatingPhotoVoice) { mutableStateOf(true) }
    DisposableEffect(floatingPhotoVoice) {
        onDispose {
            floatingPhotoVoiceActive = false
            floatingPhotoVoice.dispose()
        }
    }
    LaunchedEffect(activePhotoIntentPaths == null) {
        if (activePhotoIntentPaths == null) floatingPhotoVoice.stop()
    }
    if (aiUiVisible && activePhotoIntentPaths != null) {
        val intentCtx = if (activePhotoIntentIsNote) PhotoIntentContext.NOTE else PhotoIntentContext.CANVAS
        val badge = if (activePhotoIntentIsNote) {
            "AI 读图 · 笔记中 ${activePhotoIntentPaths.size} 张照片"
        } else {
            "AI 读图 · 画布中 ${activePhotoIntentPaths.size} 张图片"
        }
        PhotoIntentFloatingBar(
            open = true,
            badgeLabel = badge,
            placeholder = if (activePhotoIntentIsNote) "说或写下想从照片里提取或整理什么…" else "说或写下想从图片里提取或整理什么…",
            quickIntents = remember(intentCtx, activePhotoPreferDoc) {
                photoQuickIntents(intentCtx, activePhotoPreferDoc)
            },
            voiceState = floatingPhotoVoice.runnerState,
            voiceEndMode = floatingPhotoVoice.currentEndMode(),
            windowWidth = windowWidth,
            palette = chromePalette,
            onVoicePress = {
                if (floatingPhotoVoice.runnerState == VoiceAgentRunner.State.IDLE) {
                    CloudAiConsent.runWithConsent(context) {
                        if (floatingPhotoVoiceActive) floatingPhotoVoice.press()
                    }
                } else {
                    floatingPhotoVoice.press()
                }
            },
            onDismiss = {
                floatingPhotoVoice.stop()
                if (activePhotoIntentIsNote) activeNoteAi?.dismissPhotoIntent()
                else activeCanvasAi?.dismissPhotoIntent()
            },
            onSubmitIntent = { intentText ->
                floatingPhotoVoice.stop()
                submitActivePhotoIntent.value(intentText)
            },
        )
    }

    // 独立单行「指令胶囊」（⌘J / 顶栏入口 / 右栏「文字追问」）
    if (aiUiVisible) {
        when {
            activeNoteAi?.commandBarOpen == true -> AiCommandBar(
                open = true,
                placeholder = activeNoteAi.commandBarPlaceholder(),
                windowWidth = windowWidth,
                palette = chromePalette,
                onDismiss = { activeNoteAi.dismissCommandBar(restoreFocus = true) },
                onSubmit = { activeNoteAi.runText(context, it) },
            )
            activeCanvasAi?.commandBarOpen == true -> AiCommandBar(
                open = true,
                placeholder = "输入画布指令…",
                windowWidth = windowWidth,
                palette = chromePalette,
                onDismiss = { activeCanvasAi.commandBarOpen = false },
                onSubmit = { activeCanvasAi.runText(it) },
            )
        }
    }
    ShellDialogs(state, windowWidth, windowHeight)
    val postCapture = pendingPostCapture
    if (postCapture != null) {
        PostCaptureSheet(
            state = state,
            event = postCapture,
            palette = chromePalette,
            showAi = aiUiVisible,
            onDismiss = { pendingPostCapture = null },
            onCreatePhotoNote = { folderPath, paths ->
                val stamp = SimpleDateFormat("MM-dd HH-mm", Locale.ROOT).format(Date())
                val baseName = suggestedPhotoNoteBaseName(stamp)
                val content = formatNewPhotoNoteMarkdown(paths)
                scope.launch {
                    val created = state.repo.createNote(folderPath, baseName, content)
                    val cur = state.page
                    if (cur != null && cur.currentPath == null) {
                        cur.open(created)
                    } else {
                        state.openTab(created)
                    }
                }
            },
            onRequestAi = { origin, paths, userIntent ->
                startPagePhotoAi.startOrganize(
                    paths = paths,
                    folderPath = origin.folderPath,
                    userIntent = userIntent,
                    onOpenSettings = { state.dialog = ShellDialog.AiSettings },
                )
            },
            onOpenAiSettings = { state.dialog = ShellDialog.AiSettings },
        )
    }
    if (viewImageDialog != null) {
        Box(Modifier.fillMaxSize().then(commandShortcutModifier).zIndex(30f)) {
            PhotoLightboxOverlay(
            repo = state.repo,
            dialog = viewImageDialog,
            palette = chromePalette,
            windowTheme = state.display.theme,
            windowWidth = windowWidth,
            aiOpen = aiUiVisible && photoAi.isOpen,
            aiInputFocused = photoAiPanelFocused,
            darkroomEnabled = lightboxDarkroom,
            onToggleDarkroom = { lightboxDarkroom = !lightboxDarkroom },
            useThemedBackdrop = state.comparing,
            onDismiss = {
                photoAi.close()
                state.page?.dialog = null
            },
            onOpenStandalone = { path, playlist ->
                photoAi.close()
                state.page?.dialog = null
                Fuan.openPhotoWindow(navigator, path, playlist)
            },
            onAskAi = if (aiUiVisible) toggleLightboxPhotoAi else null,
            onCurrentPathChanged = { path ->
                lightboxCurrentPath = path
                val nodeId = if (viewImageDialog.origin == PhotoLightboxOrigin.CANVAS) {
                    activePage?.takeIf { it.isCanvas }?.canvas?.doc?.visibleNodes
                        ?.firstOrNull { it.kind == CanvasItemKind.IMAGE && it.file == path }
                        ?.id
                } else null
                photoAi.onPathChanged(path, canvasNodeId = nodeId)
            },
            aiFallbackOverlay = if (aiUiVisible && photoAi.isOpen && (minimal || state.comparing)) {
                {
                    val fallbackW = (windowWidth - 28.dp).coerceIn(260.dp, 380.dp)
                    val fallbackH = (windowHeight - 96.dp).coerceAtLeast(240.dp)
                    Box(
                        Modifier
                            .width(fallbackW)
                            .heightIn(max = fallbackH)
                            .onFocusChanged { photoAiPanelFocused = it.hasFocus },
                    ) {
                        PhotoAiInspectorContent(
                            ai = photoAi,
                            palette = chromePalette,
                            isSubwindow = false,
                            onClose = { photoAi.close() },
                            onOpenAiSettings = { state.dialog = ShellDialog.AiSettings },
                            noteContainsCurrentImage = noteContainsCurrentPhoto,
                            onInsertToNote = onInsertPhotoAiToNote,
                            onInsertToCanvas = onInsertPhotoAiToCanvas,
                            onOrganizeAsNewNote = onOrganizePhotoToNewNote,
                        )
                    }
                }
            } else null,
        )
        }
    }
    if (previewModelDialog != null) {
        Box(Modifier.fillMaxSize().then(commandShortcutModifier).zIndex(30f)) {
            ModelPreviewOverlay(
                repo = state.repo,
                dialog = previewModelDialog,
                onDismiss = { state.page?.dialog = null },
            )
        }
    }
    state.page?.let { page ->
        PageDialogs(state, page)
        if (page.pendingNoteDeparture != null) {
            AlertDialog(
                onDismissRequest = { page.confirmNoteDeparture(false) },
                title = { Text("放弃未应用的草稿？") },
                content = { Text("可以留在当前笔记继续查看，或放弃草稿后离开。") },
                buttons = {
                    DialogButtonRow {
                        Button(onClick = { page.confirmNoteDeparture(false) }) { Text("留在当前笔记") }
                        Button(onClick = { page.confirmNoteDeparture(true) }) { Text("放弃并离开") }
                    }
                },
            )
        }
    }
    CloudAiConsentOverlay(
        onOpenAiSettings = {
            pendingPostCapture = null
            state.dialog = ShellDialog.AiSettings
        },
    )
}

/**
 * 调试开关（仅 Debuggable 构建生效；都在 `/tmp` 之外的手动验收里用，验收后 `setprop … '""'` 清掉）：
 * - `debug.fuan.shell.resize "宽x高"`（dp，默认关）：把本窗口改成这个尺寸，用来检查窄窗形态
 *   （`adb shell setprop debug.fuan.shell.resize 380x700`）。
 * - `debug.fuan.shell.blank 0|1`（默认 1）：拖拽期间是否清空窗口内容（空容器模式）。
 * 每秒读一次属性，值变了就应用一次；启动 90 秒后不再读。
 */
@Composable
private fun ResizeDebugHook(
    blankOnResize: MutableState<Boolean>,
    onCameraOpen: () -> Unit = {},
) {
    val context = LocalContext.current
    if (!DebugProps.isDebuggable(context)) return
    val density = LocalDensity.current.density
    val currentOnCameraOpen = rememberUpdatedState(onCameraOpen)
    LaunchedEffect(Unit) {
        var applied = ""
        var appliedBlank = ""
        var appliedCameraOpen = ""
        repeat(90) {
            val (value, blank, camOpen) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                Triple(
                    DebugProps.get(context, "debug.fuan.shell.resize"),
                    DebugProps.get(context, "debug.fuan.shell.blank"),
                    DebugProps.get(context, "debug.fuan.camera.open"),
                )
            }
            if (value.isNotEmpty() && value != applied) {
                val size = value.split("x").mapNotNull { it.trim().toIntOrNull() }
                if (size.size == 2) {
                    applied = value
                    kotlinx.coroutines.delay(400)
                    resizeWindow(context, density, size[0].dp, size[1].dp)
                }
            }
            if (blank.isNotEmpty() && blank != appliedBlank) {
                appliedBlank = blank
                blankOnResize.value = blank != "0"
            }
            if (camOpen == "1" && camOpen != appliedCameraOpen) {
                appliedCameraOpen = camOpen
                currentOnCameraOpen.value()
            } else if (camOpen != "1") {
                appliedCameraOpen = camOpen
            }
            kotlinx.coroutines.delay(1_000)
        }
    }
}

private fun Modifier.consumeAllPointers(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            event.changes.forEach { it.consume() }
        }
    }
}

/** 正文卡片：侧栏为独立 Subwindow，主窗始终由正文卡片占满，圆角与主窗 32 dp 对齐。 */
@Composable
private fun PageCard(
    state: ShellState,
    sidebarOpen: Boolean = false,
    minimal: Boolean = false,
    dimOverlayColor: Color = Color.Transparent,
    blankContent: Boolean = false,
    hiddenForLightbox: Boolean = false,
    onEscape: (() -> Unit)? = null,
    onStartPageCapture: () -> Unit = {},
) {
    val navigator = LocalSpatialNavigator.current
    val shape = RoundedCornerShape(ShellMetrics.WindowRadius)
    // 笔记、起始页与画布共用当前窗口的显示外观底色；毛玻璃不铺底，直接透出主窗系统原生 Material.Regular 玻璃。
    val palette = NotePalette.of(state.display.theme)
    val chromePalette = WindowChromePalette.of(state.display.theme)
    val fill = palette.background ?: Color.Transparent

    val hideContent = blankContent || hiddenForLightbox
    var visuallyHidden by remember { mutableStateOf(hideContent) }
    LaunchedEffect(hideContent) {
        if (hideContent) {
            visuallyHidden = true
        } else if (visuallyHidden) {
            withFrameNanos { }
            visuallyHidden = false
        }
    }

    val tab = state.current
    val activePage = tab?.page
    val activeNotePage = activePage?.takeIf { it.isNote && it.editor != null }
    val activeNoteCtrl = activeNotePage?.editor
    var hasOpenedNote by remember { mutableStateOf(false) }
    if (activeNoteCtrl != null) {
        hasOpenedNote = true
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .clip(shape)
            .background(fill, shape),
    ) {
        val cardMaxWidth = maxWidth
        // 1. 底层：常规单页单 WebView 复用宿主（位于 key(tab.id) 外，切标签/进出起始页或画布/拖拽缩放保活复用）
        if (hasOpenedNote) {
            val viewImageOpen = (state.page?.dialog is PageDialog.ViewImage) || (state.page?.dialog is PageDialog.PreviewModel)
            val pillsOpen = activeNotePage?.pills?.visible == true
            NoteWebViewHost(
                repo = state.repo,
                page = activeNotePage,
                ctrl = activeNoteCtrl,
                display = state.display,
                compact = minimal,
                onChangeFontSize = { delta ->
                    state.updateDisplay { it.withBodyFontSize(it.bodyFontSize + delta) }
                },
                hiddenForResize = hideContent,
                interactionLocked = viewImageOpen || pillsOpen,
                onEscape = onEscape,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // 2. 中层：起始页 / 画布 / 加载占位与笔记 Compose 叠层（仅拖拽隐藏期挂 graphicsLayer 避免干扰 3D 子视图）
        if (tab != null) {
            Box(
                Modifier
                    .fillMaxSize()
                    .then(if (visuallyHidden) Modifier.graphicsLayer { alpha = 0f } else Modifier),
            ) {
                when {
                    tab.page.currentPath == null -> key(tab.id) {
                        StartPage(state, sidebarOpen, minimal, palette, onCapture = onStartPageCapture)
                    }
                    tab.page.isCanvas -> key(tab.id) {
                        com.fuan.notes.ui.canvas.CanvasPage(tab.page, chromePalette)
                    }
                    tab.page.noteError != null -> Message(tab.page.noteError!!)
                    tab.page.editor == null -> Message("正在打开…")
                    else -> {
                        val ctrl = tab.page.editor!!
                        if (!tab.page.pills.visible) {
                            key(ctrl) {
                                NoteInlineReviewBar(
                                    ctrl = ctrl,
                                    palette = chromePalette,
                                    contentWidth = cardMaxWidth,
                                )
                            }
                        }
                        // 矩阵模式入口：在笔记显示面板激活矩阵入口后，红蓝药丸悬在正文前方
                        if (tab.page.isNote) {
                            key(tab.id) {
                                com.fuan.notes.ui.matrix.MatrixPillStage(
                                    tab.page.pills,
                                    onRed = {
                                        tab.page.currentPath?.let { path ->
                                            state.repo.flushAll()
                                            com.fuan.notes.ui.matrix.MatrixLauncher.enter(
                                                path = path,
                                                navigator = navigator,
                                                onFailure = { msg -> state.notify(msg, null, null) },
                                            )
                                        }
                                    },
                                    onBlue = {},
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. 拖拽隐藏期/灯箱开启期指针拦截层：防止误触隐藏正文
        if (hideContent || visuallyHidden) {
            Box(Modifier.fillMaxSize().consumeAllPointers())
        }

        // 4. 底栏弹层压暗层：显式置于 WebView 之上且保留 32dp 窗口圆角裁剪，完整拦截点击与滚动不穿透正文
        if (dimOverlayColor.alpha > 0f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .zIndex(20f)
                    .clip(shape)
                    .background(dimOverlayColor, shape)
                    .consumeAllPointers(),
            )
        }
    }
}

@Composable
internal fun PageContent(
    state: ShellState,
    page: PageState,
    compact: Boolean = false,
    minimal: Boolean = false,
    interactionLocked: Boolean = false,
    hiddenForLightbox: Boolean = false,
    onEscape: (() -> Unit)? = null,
    onUserInteract: (() -> Unit)? = null,
) {
    val ctrl = page.editor
    val display = state.display
    val palette = NotePalette.of(display.theme)
    val chromePalette = WindowChromePalette.of(display.theme)
    when {
        page.currentPath == null -> StartPage(state, sidebarOpen = false, minimal = minimal, palette = palette)
        page.isCanvas -> com.fuan.notes.ui.canvas.CanvasPage(page, chromePalette)
        page.noteError != null -> Message(page.noteError!!)
        ctrl == null -> Message("正在打开…")
        else -> {
            val changeFontSize: (Int) -> Unit = { delta ->
                state.updateDisplay { it.withBodyFontSize(it.bodyFontSize + delta) }
            }
            BoxWithConstraints(Modifier.fillMaxSize()) {
                NoteWebViewHost(
                    repo = state.repo,
                    page = page,
                    ctrl = ctrl,
                    display = display,
                    compact = compact,
                    onChangeFontSize = changeFontSize,
                    hiddenForResize = hiddenForLightbox,
                    interactionLocked = interactionLocked,
                    onEscape = onEscape,
                    onUserInteract = onUserInteract,
                    modifier = Modifier.fillMaxSize(),
                )
                NoteInlineReviewBar(
                    ctrl = ctrl,
                    palette = chromePalette,
                    contentWidth = maxWidth,
                )
            }
        }
    }
}

/** 起始页：一句提示，加「新建笔记」「新建画布」「拍照」，并在侧栏未打开且非窄窗/对照时提供「打开资源库」。 */
@Composable
private fun StartPage(
    state: ShellState,
    sidebarOpen: Boolean = false,
    minimal: Boolean = false,
    palette: NotePalette = NotePalette.of(state.display.theme),
    onCapture: () -> Unit = {},
) {
    val presentation = StartPagePresentation.resolve(
        sidebarOpen = sidebarOpen,
        comparing = state.comparing,
        minimal = minimal,
    )
    val reduceMotion = rememberReduceMotion()
    val isPaper = palette.background != null
    val buttonColors = when {
        palette.isDark -> ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.14f), contentColor = palette.text)
        isPaper -> ButtonDefaults.buttonColors(containerColor = palette.text.copy(alpha = 0.08f), contentColor = palette.text)
        else -> ButtonDefaults.buttonColors()
    }
    Column(
        Modifier
            .fillMaxSize()
            .then(if (isPaper) Modifier.vibrantEffect(Vibrant.None) else Modifier)
            .padding(40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            PicoIcons.Outlined.Article,
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = if (isPaper) palette.secondary else PicoTheme.colorScheme.labelTertiary,
        )
        Spacer(Modifier.height(16.dp))
        Text("选择一篇笔记", style = PicoTheme.typography.headlineSmall, color = if (isPaper) palette.text else PicoTheme.colorScheme.labelPrimary)
        Spacer(Modifier.height(8.dp))
        AnimatedContent(
            targetState = presentation.subtitle,
            transitionSpec = { FuanMotion.textCrossfade(reduceMotion) },
            contentAlignment = Alignment.Center,
            label = "startPageSubtitle",
        ) { subtitle ->
            Text(
                subtitle,
                color = if (isPaper) palette.secondary else PicoTheme.colorScheme.labelSecondary,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(18.dp))
        // 并排对照 5 篇时页宽约 445 dp，按钮换行不挤成竖排；用对称子项外边距替代 spacedBy，避免隐藏项末帧撤距导致其余按钮跳动
        FlowRow(
            horizontalArrangement = Arrangement.Center,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(Modifier.padding(horizontal = 6.dp, vertical = 6.dp)) {
                Button(
                    onClick = { state.createNoteHere(state.sidebar.folder) },
                    colors = buttonColors,
                    leadingIcon = { Icon(FuanIcons.Compose, null, Modifier.size(18.dp)) },
                    modifier = Modifier.semantics { contentDescription = "新建笔记" },
                ) { Text("新建笔记") }
            }
            Box(Modifier.padding(horizontal = 6.dp, vertical = 6.dp)) {
                Button(
                    onClick = { state.createCanvas(state.sidebar.folder) },
                    colors = buttonColors,
                    leadingIcon = { Icon(FuanIcons.CanvasGrid, null, Modifier.size(18.dp)) },
                    modifier = Modifier.semantics { contentDescription = "新建画布" },
                ) { Text("新建画布") }
            }
            Box(Modifier.padding(horizontal = 6.dp, vertical = 6.dp)) {
                Button(
                    onClick = onCapture,
                    colors = buttonColors,
                    leadingIcon = { Icon(FuanIcons.Camera, null, Modifier.size(18.dp)) },
                    modifier = Modifier.semantics { contentDescription = "拍照" },
                ) { Text("拍照") }
            }
            Box(Modifier.padding(horizontal = 6.dp, vertical = 6.dp)) {
                Button(
                    onClick = { state.openStarMap(null) },
                    colors = buttonColors,
                    leadingIcon = { Icon(FuanIcons.Sparkles, null, Modifier.size(18.dp)) },
                    modifier = Modifier.semantics { contentDescription = "星图" },
                ) { Text("星图") }
            }
            // 仅在侧栏关闭且非并排对照/最小窄窗时显示「打开资源库」，隐藏时以 L2 微动效收拢占位
            AnimatedVisibility(
                visible = presentation.showOpenLibraryButton,
                enter = FuanMotion.horizontalItemEnter(reduceMotion),
                exit = FuanMotion.horizontalItemExit(reduceMotion),
                label = "startPageOpenLibrary",
            ) {
                Box(Modifier.padding(horizontal = 6.dp, vertical = 6.dp)) {
                    Button(
                        onClick = { state.requestSidebar() },
                        enabled = presentation.showOpenLibraryButton,
                        colors = buttonColors,
                        leadingIcon = { Icon(FolderIcon, null, Modifier.size(18.dp)) },
                        modifier = Modifier.semantics { contentDescription = "打开资源库" },
                    ) { Text("打开资源库") }
                }
            }
        }
    }
}

/** 底部操作条：只放针对当前内容的操作。起始页没有底栏。
 * 笔记与画布底栏均居中于整个窗口宽度（与顶部标签栏同轴）；笔记仍按正文宽度判定档位，避免开关侧栏时按钮来回跳变。 */
@Composable
private fun BottomBar(
    state: ShellState,
    contentWidth: Dp,
    windowWidth: Dp,
    minimal: Boolean,
    palette: WindowChromePalette,
    onDimBackdropChange: (Boolean) -> Unit,
    onCapture: (CaptureEntryKind, String?, String) -> Unit,
) {
    val page = state.page ?: return
    if (page.isNote && page.editor != null) {
        // 插入面板里先列其他标签打开着的笔记
        val others = state.tabs.mapNotNull { it.page.currentPath }.filter { it != page.currentPath && FileKind.of(it) == FileKind.NOTE }.distinct()
        key(page.editor) {
            NoteToolbar(
                page = page,
                display = state.display,
                palette = palette,
                onUpdateDisplay = state::updateDisplay,
                onDimBackdropChange = onDimBackdropChange,
                preferredPaths = others,
                contentWidth = contentWidth,
                minimal = minimal,
                onLocate = { state.openStarMap(page.currentPath) },
                allowMatrix = !state.comparing,
                onCapture = {
                    val folder = page.currentPath?.let(VaultPaths::parent) ?: state.sidebar.folder
                    onCapture(CaptureEntryKind.NOTE_EDIT, page.currentPath, folder)
                },
            )
        }
    } else if (page.isCanvas) {
        page.canvas?.let {
            CanvasToolbar(
                state = it,
                windowWidth = windowWidth,
                palette = palette,
                onSelectTheme = { theme -> state.updateDisplay { d -> d.withTheme(theme) } },
                onCapture = {
                    val folder = page.currentPath?.let(VaultPaths::parent) ?: state.sidebar.folder
                    onCapture(CaptureEntryKind.CANVAS, page.currentPath, folder)
                },
            )
        }
    }
}

@Composable
private fun PostCaptureSheet(
    state: ShellState,
    event: CaptureCompletionEvent,
    palette: WindowChromePalette,
    showAi: Boolean = true,
    onDismiss: () -> Unit,
    onCreatePhotoNote: (folderPath: String, savedPaths: List<String>) -> Unit,
    onRequestAi: (CaptureOrigin, List<String>, String?) -> Unit,
    onOpenAiSettings: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val paths = event.savedPaths
    val firstPath = paths.firstOrNull() ?: return
    val preview by produceState<ImageBitmap?>(null, firstPath) {
        value = loadBitmap(state.repo.files.file(firstPath), 320)
    }
    val preferDocument by produceState(false, paths, showAi) {
        value = if (!showAi) false else withContext(Dispatchers.IO) {
            paths.any { StereoDisplayCache.inspectCached(state.repo.files.file(it))?.metadata?.captureMode == StereoCaptureMode.DOCUMENT }
        }
    }
    var intentText by remember(paths) { mutableStateOf("") }
    val submitAi: (String?) -> Unit = { explicitIntent ->
        val raw = explicitIntent ?: intentText
        val clean = raw.trim().ifEmpty { null }
        onDismiss()
        onRequestAi(event.origin, paths, clean)
    }
    val voice = remember(state.repo, event, showAi) {
        if (!showAi) null else InlineVoiceController(
            repo = state.repo,
            context = context,
            scope = scope,
            onUtterance = { spoken -> submitAi(spoken) },
            onNotice = { msg -> state.notify(msg, null, null) },
            onMissingSpeechConfig = {
                state.notify("请在设置 → AI 服务中配置语音识别", "去设置", onOpenAiSettings)
            },
        )
    }
    var voiceActive by remember(voice) { mutableStateOf(voice != null) }
    DisposableEffect(voice) {
        onDispose {
            voiceActive = false
            voice?.dispose()
        }
    }

    val targetDirLabel = event.origin.folderPath.trim('/').ifEmpty { "仓库根目录" }
    val quickIntents = remember(preferDocument, showAi) {
        if (!showAi) emptyList() else photoQuickIntents(PhotoIntentContext.START_PAGE, preferDocument)
    }

    Sheet(onDismissRequest = onDismiss, title = { Text("如何使用本次拍摄的照片？") }) {
        Column(
            modifier = Modifier.width(460.dp).padding(vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(PicoTheme.colorScheme.labelPrimary.copy(alpha = 0.06f))
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 96.dp, height = 72.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    val bmp = preview
                    if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(FuanIcons.Camera, null, Modifier.size(24.dp))
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "已保存 ${paths.size} 张立体照片",
                        style = PicoTheme.typography.titleSmall,
                        color = PicoTheme.colorScheme.labelPrimary,
                    )
                    Text(
                        "将放入：$targetDirLabel · ${VaultPaths.fileName(firstPath)}",
                        style = PicoTheme.typography.bodySmall,
                        color = PicoTheme.colorScheme.labelSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (showAi && voice != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(PicoTheme.colorScheme.labelPrimary.copy(alpha = 0.05f))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(FuanIcons.Sparkles, null, Modifier.size(16.dp), tint = palette.accentLink)
                        Text(
                            "AI 读图（按你的要求整理为新笔记）",
                            style = PicoTheme.typography.titleSmall,
                            color = PicoTheme.colorScheme.labelPrimary,
                        )
                    }
                    PhotoIntentInputRow(
                        value = intentText,
                        onValueChange = { intentText = it },
                        voiceState = voice.runnerState,
                        voiceEndMode = voice.currentEndMode(),
                        busy = false,
                        placeholder = "说或写下想整理成什么，留空按默认整理…",
                        palette = palette,
                        onVoicePress = {
                            if (voice.runnerState == VoiceAgentRunner.State.IDLE) {
                                CloudAiConsent.runWithConsent(context) {
                                    if (voiceActive) voice.press()
                                }
                            } else {
                                voice.press()
                            }
                        },
                        onSubmit = { submitAi(null) },
                        allowEmptySubmit = true,
                    )
                    PhotoQuickIntentChips(
                        intents = quickIntents,
                        enabled = voice.runnerState == com.fuan.notes.core.ai.VoiceAgentRunner.State.IDLE,
                        palette = palette,
                        onSelect = { chip -> submitAi(chip.prompt) },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = {
                        onDismiss()
                        onCreatePhotoNote(event.origin.folderPath, paths)
                    },
                    modifier = Modifier.weight(1f).semantics { contentDescription = "直接新建笔记" },
                ) { Text("直接新建笔记", maxLines = 1) }
                Button(
                    onClick = {
                        onDismiss()
                        state.notify("已存入附件（${paths.size} 张）", null, null)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PicoTheme.colorScheme.labelPrimary.copy(alpha = 0.08f),
                        contentColor = PicoTheme.colorScheme.labelSecondary,
                    ),
                    modifier = Modifier.weight(1f).semantics { contentDescription = "仅存入附件" },
                ) { Text("仅存入附件", maxLines = 1) }
            }
        }
    }
}

// —— 弹层 ——

@Composable
private fun ShellDialogs(state: ShellState, windowWidth: Dp, windowHeight: Dp) {
    val dismiss = { state.dialog = null }
    when (val d = state.dialog) {
        null -> Unit
        is ShellDialog.Rename -> RenameDialog(state, d.path, dismiss)
        is ShellDialog.ConfirmTrash -> AlertDialog(
            onDismissRequest = dismiss,
            title = { Text("移到回收站？") },
            content = { Text("「${state.editableName(d.path)}」将移到仓库的回收站，可在提示中撤销。") },
            buttons = {
                DialogButtonRow {
                    Button(onClick = dismiss, modifier = Modifier.weight(1f)) { Text("取消") }
                    Button(onClick = { dismiss(); state.trash(d.path) }, modifier = Modifier.weight(1f)) {
                        Text("移到回收站", color = PicoTheme.colorScheme.error)
                    }
                }
            },
        )
        ShellDialog.Settings -> SettingsSheet(
            state = state,
            windowWidth = windowWidth,
            windowHeight = windowHeight,
            initialTab = SettingsTab.GENERAL,
            onDismiss = dismiss,
        )
        ShellDialog.AiSettings -> SettingsSheet(
            state = state,
            windowWidth = windowWidth,
            windowHeight = windowHeight,
            initialTab = SettingsTab.AI,
            onDismiss = dismiss,
        )
        ShellDialog.Trash -> TrashSheet(state, onDismiss = dismiss)
    }
}

@Composable
private fun RenameDialog(state: ShellState, path: String, dismiss: () -> Unit) {
    var name by remember(path) { mutableStateOf(state.editableName(path)) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(path) { runCatching { focus.requestFocus() } }
    val confirmRename: () -> Unit = {
        error = state.rename(path, name) { state.notify("操作未完成：$it", null, null) }
        if (error == null) dismiss()
    }
    Sheet(
        onDismissRequest = dismiss,
        title = { Text("重命名") },
    ) {
        Column(
            Modifier.width(420.dp).padding(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            TextField(
                value = name,
                onValueChange = { name = it; error = null },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focus)
                    .onPreviewKeyEvent { ev ->
                        if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when {
                            (ev.key == Key.Enter || ev.key == Key.NumPadEnter) && !ev.isShiftPressed && !ev.isAltPressed -> {
                                confirmRename()
                                true
                            }
                            ev.key == Key.Escape -> {
                                dismiss()
                                true
                            }
                            else -> false
                        }
                    }
                    .semantics { contentDescription = "名称" },
                placeholder = { Text("名称") },
                singleLine = true,
                isError = error != null,
                supportingText = error?.let { e -> { Text(e) } },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(
                    onClick = confirmRename,
                    modifier = Modifier.semantics { contentDescription = "确定" },
                ) { Text("确定") }
            }
        }
    }
}

@Composable
private fun PageDialogs(state: ShellState, page: PageState) {
    val dismiss = { page.dialog = null }
    when (val d = page.dialog) {
        null, is PageDialog.ViewImage, is PageDialog.PreviewModel -> Unit
        is PageDialog.AddToCanvas -> AddToCanvasSheet(state, page, d.notePath, dismiss)
    }
}

/** 加入画布（AVP `AddToCanvasSheet`）：所有画布按修改时间倒序，已包含这篇的带 ✓；最后一项「新建画布并加入」。 */
@Composable
private fun AddToCanvasSheet(state: ShellState, page: PageState, note: String, dismiss: () -> Unit) {
    val canvases = remember(state.repo.index) { state.repo.index.filesOf(FileKind.CANVAS).sortedByDescending { it.modified } }
    Sheet(onDismissRequest = dismiss, title = { Text("加入画布") }) {
        LazyColumn(
            modifier = Modifier.width(520.dp).heightIn(max = 480.dp),
            contentPadding = PaddingValues(vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(canvases, key = { it.path }) { file ->
                val contains = remember(state.repo, file.path, note) { state.repo.files.runCatching { readText(file.path).contains("\"$note\"") }.getOrDefault(false) }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(14.dp))
                        .semantics { contentDescription = PageState.canvasTitleOrNote(file.path) }
                        .spatialHoverEffect().clickable { dismiss(); page.addToCanvas(file.path, note) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(FileKind.CANVAS.icon(), null, Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(PageState.canvasTitleOrNote(file.path), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (contains) Icon(FuanIcons.Check, contentDescription = "已包含", modifier = Modifier.size(18.dp))
                }
            }
            item {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(14.dp))
                        .semantics { contentDescription = "新建画布并加入" }
                        .spatialHoverEffect().clickable { dismiss(); page.addToNewCanvas(note) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(PicoIcons.Outlined.Plus, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("新建画布并加入")
                }
            }
        }
    }
}

// —— 窗口生命周期 ——

/** 报告各标签正在显示的笔记，画布据此给笔记卡加「已打开」标记。 */
@Composable
private fun ReportShownNotes(state: ShellState) {
    val shown = state.tabs.mapNotNull { it.page.currentPath?.takeIf { p -> FileKind.of(p) == FileKind.NOTE } }
    DisposableEffect(state.repo, shown) {
        shown.forEach(state.repo::noteShown)
        onDispose { shown.forEach(state.repo::noteHidden) }
    }
}

/** 自动保存：窗口进入后台、关闭、失去焦点时立即保存。 */
@Composable
private fun WindowLifecycle(repo: VaultRepository) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, repo) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) repo.flushAll()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val focused by LocalSpatialContainerStateManager.current.isFocused
    LaunchedEffect(focused, repo) { if (!focused) repo.flushAll() }
}

/**
 * 星图打开时收起本窗口，退出前还原。收起与还原都只能在 Stage 打开期间调用：
 * Stage 刚打开时可能尚未就绪，所以短暂重试；退出时星图会等所有窗口还原后再关闭自己。
 */
@Composable
private fun MinimizeDuringStarMap(state: ShellState) {
    val navigator = LocalSpatialNavigator.current
    val scope = rememberCoroutineScope()
    DisposableEffect(navigator, state) {
        var minimized = false
        var cachedOnEnter = false
        val job = scope.launch {
            snapshotFlow { Fuan.fullSpaceStageOpen }.collect { open ->
                if (open && !cachedOnEnter) {
                    cachedOnEnter = true
                    state.tabs.forEach { it.page.editor?.webHost?.captureViewState() }
                    state.repo.flushAll()
                } else if (!open) {
                    cachedOnEnter = false
                }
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
}

@Composable
private fun AiRightPanelBody(
    route: RightAiRoute,
    photoAi: PhotoAiController,
    startPagePhotoAi: StartPagePhotoAiController,
    activeCanvasAi: com.fuan.notes.ui.canvas.CanvasAiController?,
    activeNoteAi: com.fuan.notes.ui.note.NoteAiController?,
    noteImagePaths: List<String>,
    canvasImageNodes: List<com.fuan.notes.core.canvas.CanvasNode>,
    activeCanvasState: com.fuan.notes.ui.canvas.CanvasState?,
    noteContainsCurrentPhoto: Boolean,
    palette: WindowChromePalette,
    isSubwindow: Boolean,
    hasPhysicalKeyboard: Boolean,
    onOpenAiSettings: () -> Unit,
    onInsertToNote: ((String) -> Unit)?,
    onInsertToCanvas: ((String) -> Unit)?,
    onOrganizeToNewNote: (PhotoAiTurn) -> Unit,
    onOpenNote: (String) -> Unit,
) {
    when (route) {
        RightAiRoute.PHOTO_AI -> PhotoAiInspectorContent(
            ai = photoAi,
            palette = palette,
            isSubwindow = isSubwindow,
            onClose = { photoAi.close() },
            onOpenAiSettings = onOpenAiSettings,
            noteContainsCurrentImage = noteContainsCurrentPhoto,
            onInsertToNote = onInsertToNote,
            onInsertToCanvas = onInsertToCanvas,
            onOrganizeAsNewNote = onOrganizeToNewNote,
        )
        RightAiRoute.START_PAGE_PHOTO_AI -> StartPagePhotoAiPanel(
            controller = startPagePhotoAi,
            palette = palette,
            isSubwindow = isSubwindow,
            onClose = { startPagePhotoAi.discard() },
            onOpenedNote = onOpenNote,
        )
        RightAiRoute.CANVAS_AI -> if (activeCanvasAi != null) CanvasAiInspectorContent(
            ai = activeCanvasAi,
            palette = palette,
            isSubwindow = isSubwindow,
            hasPhysicalKeyboard = hasPhysicalKeyboard,
            hasCanvasImages = canvasImageNodes.isNotEmpty(),
            onOpenPhotoIntent = {
                val selectedIds = activeCanvasState?.selectedNodeIds.orEmpty()
                val chosen = canvasImageNodes.filter { it.id in selectedIds }.ifEmpty { canvasImageNodes }
                activeCanvasAi.openPhotoIntent(
                    paths = chosen.mapNotNull { it.file },
                    nodeIds = chosen.map { it.id },
                )
            },
            onClose = {
                if (activeCanvasAi.confirmRequest != null) activeCanvasAi.answerConfirm(false)
                else activeCanvasAi.inspectorOpen = false
            },
        )
        RightAiRoute.NOTE_AI -> if (activeNoteAi != null) NoteAiInspectorContent(
            ai = activeNoteAi,
            palette = palette,
            isSubwindow = isSubwindow,
            hasPhysicalKeyboard = hasPhysicalKeyboard,
            hasNoteImages = noteImagePaths.isNotEmpty(),
            onOpenPhotoIntent = {
                val targets = activeNoteAi.recentCapturedImages.filter { it in noteImagePaths }.ifEmpty { noteImagePaths }
                activeNoteAi.openPhotoIntent(targets)
            },
            onClose = { activeNoteAi.inspectorOpen = false },
        )
    }
}

@Composable
internal fun Message(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, color = PicoTheme.colorScheme.labelSecondary)
    }
}
