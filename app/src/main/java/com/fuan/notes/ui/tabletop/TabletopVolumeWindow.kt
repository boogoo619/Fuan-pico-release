package com.fuan.notes.ui.tabletop

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.fuan.notes.app.DebugProps
import com.fuan.notes.app.Fuan
import com.fuan.notes.core.ai.AiDefaults
import com.fuan.notes.core.ai.Model3dPreset
import com.fuan.notes.core.canvas.CanvasColors
import com.fuan.notes.ui.theme.FuanColors
import com.fuan.notes.core.canvas.CanvasDrawTool
import com.fuan.notes.core.canvas.CanvasNode
import com.fuan.notes.core.canvas.CanvasTabletopKind
import com.fuan.notes.core.canvas.TabletopEdits
import com.fuan.notes.core.canvas.TabletopMath
import com.fuan.notes.core.canvas.TabletopModelSpec
import com.fuan.notes.core.canvas.TabletopPose
import com.fuan.notes.core.canvas.TabletopPresetModel
import com.fuan.notes.core.canvas.TabletopStroke
import com.fuan.notes.core.canvas.TabletopStrokeKind
import com.fuan.notes.core.canvas.TabletopView
import com.fuan.notes.core.canvas.tabletopElevation
import com.fuan.notes.core.canvas.tabletopKind
import com.fuan.notes.core.canvas.tabletopModel
import com.fuan.notes.core.canvas.tabletopModelRenameInitial
import com.fuan.notes.core.canvas.tabletopModelScale
import com.fuan.notes.core.canvas.tabletopModelSource
import com.fuan.notes.core.canvas.tabletopNodes
import com.fuan.notes.core.canvas.tabletopPose
import com.fuan.notes.core.canvas.tabletopStrokes
import com.fuan.notes.core.canvas.tabletopYaw
import com.fuan.notes.core.settings.CanvasTheme
import com.fuan.notes.core.settings.NoteTheme
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.data.CanvasDocument
import com.fuan.notes.data.CanvasDrawPrefs
import com.fuan.notes.data.VaultRepository
import com.fuan.notes.data.ai.AiServices
import com.fuan.notes.data.ai.Model3dGenerationManager
import com.fuan.notes.data.ai.Model3dJobProgress
import com.fuan.notes.ui.canvas.CanvasDrawingToolbar
import com.fuan.notes.ui.canvas.CanvasPalette
import com.fuan.notes.ui.canvas.PickerWindow
import com.fuan.notes.ui.common.FuanIcons
import com.fuan.notes.ui.common.DialogButtonRow
import com.fuan.notes.ui.common.FloatingToolbarIsland
import com.fuan.notes.ui.common.FloatingToolbarTokens
import com.fuan.notes.ui.common.SpatialBackHandler
import com.fuan.notes.ui.matrix.MatrixWindowHook
import com.fuan.notes.ui.note.AppearanceThemeSegments
import com.fuan.notes.ui.note.PopoverAbove
import com.fuan.notes.ui.note.PopoverToggle
import com.fuan.notes.ui.note.ThemedSegments
import com.fuan.notes.ui.note.ToolbarPopoverFrame
import com.fuan.notes.ui.note.WindowChromePalette
import com.pico.spatial.core.ecs.AttachmentPanelComponent
import com.pico.spatial.core.ecs.ViewCoordinateSpace
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.HorizontalDivider
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.IconButtonDefaults
import com.pico.spatial.ui.design.LocalDisableAlpha
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.SegmentControl
import com.pico.spatial.ui.design.SegmentItem
import com.pico.spatial.ui.design.Switch
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.design.TextFieldDefaults
import com.pico.spatial.ui.design.ToggleButton
import com.pico.spatial.ui.design.ToggleButtonDefaults
import com.pico.spatial.ui.design.VerticalDivider
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.ArrowDown
import com.pico.spatial.ui.design.icons.outlined.ArrowLeft
import com.pico.spatial.ui.design.icons.outlined.ArrowRight
import com.pico.spatial.ui.design.icons.outlined.ArrowUp
import com.pico.spatial.ui.design.icons.outlined.Collapse
import com.pico.spatial.ui.design.icons.outlined.Cube
import com.pico.spatial.ui.design.icons.outlined.Delete
import com.pico.spatial.ui.design.icons.outlined.Edit
import com.pico.spatial.ui.design.icons.outlined.Folder
import com.pico.spatial.ui.design.icons.outlined.Grid
import com.pico.spatial.ui.design.icons.outlined.Info
import com.pico.spatial.ui.design.icons.outlined.Plus
import com.pico.spatial.ui.design.icons.outlined.Text as TextIcon
import com.pico.spatial.ui.design.icons.outlined.ZoomIn
import com.pico.spatial.ui.design.icons.outlined.ZoomOut
import com.pico.spatial.ui.design.windows.AlertDialog
import com.pico.spatial.ui.design.windows.LocalSnackbarHostState
import com.pico.spatial.ui.design.windows.Sheet
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.geometry.DpOffset3D
import com.pico.spatial.ui.foundation.geometry.NormalizedPoint3D
import com.pico.spatial.ui.foundation.geometry.Rotation3D
import com.pico.spatial.ui.foundation.geometry.RotationAxis3D
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.layout.IntSize3D
import com.pico.spatial.ui.foundation.layout.sizeIn3D
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.vibrantEffect
import com.pico.spatial.ui.foundation.window.Augment
import com.pico.spatial.ui.foundation.window.AugmentContentAlignment
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import com.pico.spatial.ui.platform.LocalSpatialContainerStateManager
import com.pico.spatial.ui.platform.Material
import com.pico.spatial.ui.platform.ViewPoint
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val TAG = "TabletopVolumeWindow"
private const val PANEL_0_ID = "tabletop_panel_0"
private const val PANEL_1_ID = "tabletop_panel_1"

private enum class TabletopPanel {
    VIEW,
    MODEL,
}

private data class PresetModelMeta(
    val preset: TabletopPresetModel,
    val displayName: String,
)

private val PRESET_MODEL_ITEMS = listOf(
    PresetModelMeta(TabletopPresetModel.PAWN, "兵"),
    PresetModelMeta(TabletopPresetModel.ROOK, "车"),
    PresetModelMeta(TabletopPresetModel.CUBE, "立方体"),
    PresetModelMeta(TabletopPresetModel.CYLINDER, "圆柱"),
    PresetModelMeta(TabletopPresetModel.CONE, "圆锥"),
    PresetModelMeta(TabletopPresetModel.SPHERE, "球体"),
    PresetModelMeta(TabletopPresetModel.PRISM, "三棱柱"),
)

/**
 * 桌面沙盘独立 Volumetric 窗口入口（SPEC §5, §6, §8 M4）。
 *
 * - 全程仅使用 SpatialUI（`com.pico.spatial.ui.*`）与 `PicoTheme`；
 * - 与 2D 垂直画布共用同一 [CanvasDocument] 单例与撤销栈；
 * - 响应 `MatrixWindowHook()`、`Fuan.fullSpaceStageOpen`、`ON_PAUSE`/`ON_STOP` 落盘、
 *   仓库切换自动保存退出、文件重命名与磁盘删除事件。
 */
@Composable
fun TabletopVolumeWindow(
    path: String,
    onOpenNote: (String) -> Unit,
    onOpenPhoto: (String) -> Unit,
    onClose: () -> Unit,
) {
    PicoTheme {
        MatrixWindowHook()
        val initialRepo = remember { Fuan.repository }
        val liveRepo = Fuan.repository
        val loadError = Fuan.loadError

        when {
            path.isBlank() -> {
                TabletopStatusCard(
                    message = "未指定要打开的画布路径",
                    actionLabel = "关闭窗口",
                    onAction = onClose,
                )
            }
            liveRepo == null && loadError != null -> {
                TabletopStatusCard(
                    message = "仓库加载失败：$loadError",
                    actionLabel = "关闭窗口",
                    onAction = onClose,
                )
            }
            liveRepo == null -> {
                TabletopStatusCard(
                    message = "正在打开仓库…",
                    actionLabel = "关闭窗口",
                    onAction = onClose,
                )
            }
            initialRepo != null && liveRepo !== initialRepo -> {
                LaunchedEffect(initialRepo, liveRepo) {
                    initialRepo.flushAll()
                    onClose()
                }
                TabletopStatusCard(
                    message = "正在切换仓库，已保存当前沙盘…",
                    actionLabel = "关闭窗口",
                    onAction = onClose,
                )
            }
            else -> {
                TabletopVolumeHost(
                    repo = liveRepo,
                    initialPath = path,
                    onOpenNote = onOpenNote,
                    onOpenPhoto = onOpenPhoto,
                    onClose = onClose,
                )
            }
        }
    }
}

@Composable
private fun TabletopVolumeHost(
    repo: VaultRepository,
    initialPath: String,
    onOpenNote: (String) -> Unit,
    onOpenPhoto: (String) -> Unit,
    onClose: () -> Unit,
) {
    var openedDoc by remember(repo, initialPath) { mutableStateOf<CanvasDocument?>(null) }
    var openError by remember(repo, initialPath) { mutableStateOf<String?>(null) }

    LaunchedEffect(repo, initialPath) {
        openError = null
        runCatching { repo.openCanvas(initialPath) }
            .onSuccess { doc -> openedDoc = doc }
            .onFailure { err -> openError = err.message ?: "无法打开画布" }
    }

    val doc = openedDoc
    if (openError != null) {
        TabletopStatusCard(
            message = "沙盘打开失败：$openError",
            actionLabel = "关闭窗口",
            onAction = onClose,
        )
        return
    }
    if (doc == null) {
        TabletopStatusCard(
            message = "正在载入沙盘「${VaultPaths.title(initialPath)}」…",
            actionLabel = "关闭窗口",
            onAction = onClose,
        )
        return
    }

    TabletopVolumeContent(
        repo = repo,
        document = doc,
        onOpenNote = onOpenNote,
        onOpenPhoto = onOpenPhoto,
        onClose = onClose,
    )
}

@Composable
private fun TabletopVolumeContent(
    repo: VaultRepository,
    document: CanvasDocument,
    onOpenNote: (String) -> Unit,
    onOpenPhoto: (String) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val lengthConverter = LocalPhysicalLengthConverter.current
    val snack = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()
    remember { AiServices.init(context) }
    val aiUiVisible = AiServices.isUiVisible
    val model3dJobs by Model3dGenerationManager.jobs.collectAsState()

    val state = remember(repo, document) {
        TabletopState(
            document = document,
            repo = repo,
            coroutineScope = scope,
            initialTheme = repo.settings.canvasTheme,
        )
    }
    val scene = remember(repo, document) {
        TabletopScene(coroutineScope = scope)
    }

    val notify: (String) -> Unit = remember(scope, snack) {
        { msg ->
            scope.launch { snack.show(msg) }
        }
    }

    LaunchedEffect(repo, state.path) {
        AiServices.init(context)
        Model3dGenerationManager.resumePendingForCanvas(
            repo = repo,
            canvasPath = state.path,
            doc = state.doc,
            config = AiServices.config,
            onNotice = notify,
        )
    }

    val gestureHandler = remember(state, scene, context, density, lengthConverter) {
        TabletopGestureHandler(
            state = state,
            scene = scene,
            context = context,
            density = density,
            lengthConverter = lengthConverter,
            onOpenNode = { node ->
                val rel = node.file.orEmpty()
                when (node.tabletopKind) {
                    CanvasTabletopKind.FILE -> {
                        if (rel.isNotEmpty() && repo.index.notes[rel] != null) {
                            onOpenNote(rel)
                        } else {
                            notify("找不到笔记：$rel")
                        }
                    }
                    CanvasTabletopKind.IMAGE -> {
                        if (rel.isNotEmpty() && repo.files.file(rel).isFile) {
                            onOpenPhoto(rel)
                        } else {
                            notify("找不到图片：$rel")
                        }
                    }
                    else -> Unit
                }
            },
        )
    }

    // 释放共享文档与三维 ECS/纹理/网格资源
    DisposableEffect(repo, document, state, scene) {
        onDispose {
            runCatching { repo.flushAll() }
            runCatching { repo.releaseCanvas(document) }
            state.dispose()
            scene.dispose()
        }
    }

    // 生命周期与失焦自动写盘（含 tableView）
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, repo) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                repo.flushAll()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val containerFocused by LocalSpatialContainerStateManager.current.isFocused
    val keyboardInput = remember(state) { TabletopKeyboardInput() }
    val rootFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { rootFocus.requestFocus() } }
    LaunchedEffect(containerFocused, repo) {
        if (!containerFocused) {
            keyboardInput.clearModifiers()
            gestureHandler.modifierMultiSelect = false
            repo.flushAll()
        }
    }

    // 全空间 Stage（星图 / 相机取景场）打开时自动收起本沙盘窗口，退出后还原
    MinimizeDuringFullSpaceStage(repo)

    // 同步仓库画布外观设置
    LaunchedEffect(repo.settings.canvasTheme) {
        state.syncTheme(repo.settings.canvasTheme)
    }
    LaunchedEffect(repo.settings.canvasDotGrid) {
        state.syncDotGrid(repo.settings.canvasDotGrid)
    }

    // 交互态面板 / 多选模式 / 就近胶囊微调展开 / 绘制记忆 / AI 与重命名弹窗状态
    var openPanel by remember { mutableStateOf<TabletopPanel?>(null) }
    var multiSelectMode by remember { mutableStateOf(false) }
    var selectionAdjustExpanded by remember { mutableStateOf(false) }
    var showAiPlaceholderDialog by remember { mutableStateOf(false) }
    LaunchedEffect(aiUiVisible) {
        if (!aiUiVisible) {
            showAiPlaceholderDialog = false
        }
    }
    var aiPromptDraft by remember { mutableStateOf("") }
    var renamingModelId by remember { mutableStateOf<String?>(null) }
    var renameModelDraft by remember { mutableStateOf("") }
    var scalingModelIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var scaleInputDraft by remember { mutableStateOf("") }
    var scaleInputError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(state.selectedNodeIds, state.editingNodeId, state.toolMode) {
        selectionAdjustExpanded = false
    }
    LaunchedEffect(state.aiLocked, state.deletedFromDisk) {
        if (state.aiLocked || state.deletedFromDisk) {
            openPanel = null
            state.toolMode = CanvasDrawTool.SELECT
            state.draftStroke = null
            renamingModelId = null
            scalingModelIds = emptyList()
            scaleInputError = null
        }
    }

    val enterDrawMode: (CanvasDrawTool) -> Unit = { mode ->
        if (!state.aiLocked && mode.isDrawing) {
            if (mode != CanvasDrawTool.ERASE) {
                CanvasDrawPrefs.setLastTool(context, mode)
            }
            openPanel = null
            state.cancelEditNode()
            state.toolMode = mode
            state.drawPanMode = false
            state.draftStroke = null
            multiSelectMode = false
            state.clearSelection()
            selectionAdjustExpanded = false
        }
    }
    val exitDrawMode: () -> Unit = {
        state.toolMode = CanvasDrawTool.SELECT
        state.drawPanMode = false
        state.draftStroke = null
    }
    val ensureSelectMode: () -> Unit = {
        if (state.toolMode != CanvasDrawTool.SELECT) {
            state.toolMode = CanvasDrawTool.SELECT
            state.drawPanMode = false
            state.draftStroke = null
        }
    }

    // 结合 TabletopGestureHandler 单击的多选累加协调（多选开关打开时，点中节点切换加入/移出多选集合）
    val multiAccumulator = remember(state) { ArrayList<String>() }
    var suppressMultiSync by remember { mutableStateOf(false) }
    LaunchedEffect(multiSelectMode) {
        multiAccumulator.clear()
        if (multiSelectMode) {
            multiAccumulator.addAll(
                state.selectedNodeIds.filter { state.doc.node(it)?.tabletopKind?.isContent == true },
            )
        }
    }
    LaunchedEffect(state, multiSelectMode) {
        snapshotFlow { state.selectedNodeIds }
            .distinctUntilChanged()
            .collect { current ->
                if (!multiSelectMode) return@collect
                if (suppressMultiSync) {
                    suppressMultiSync = false
                    return@collect
                }
                multiAccumulator.retainAll { state.doc.node(it)?.tabletopKind?.isContent == true }
                if (current.isEmpty()) {
                    multiAccumulator.clear()
                    return@collect
                }
                if (current.size == 1 && current != multiAccumulator.toSet()) {
                    val tapped = current.single()
                    val kind = state.doc.node(tapped)?.tabletopKind
                    if (kind?.isContent == true) {
                        if (tapped in multiAccumulator) {
                            multiAccumulator.remove(tapped)
                        } else {
                            multiAccumulator.add(tapped)
                        }
                        val nextSet = multiAccumulator.toSet()
                        if (nextSet != current) {
                            suppressMultiSync = true
                            state.selectedNodeIds = nextSet
                        }
                    }
                }
            }
    }

    // 读取调试属性（debug.fuan.tabletop.tilt / debug.fuan.tabletop.bounds / debug.fuan.tabletop.steps）
    LaunchedEffect(state, scene) {
        if (!DebugProps.isDebuggable(context)) return@LaunchedEffect
        val (tiltProp, boundsProp, stepsProp) = withContext(Dispatchers.IO) {
            Triple(
                DebugProps.get(context, "debug.fuan.tabletop.tilt"),
                DebugProps.get(context, "debug.fuan.tabletop.bounds"),
                DebugProps.get(context, "debug.fuan.tabletop.steps"),
            )
        }
        if (boundsProp == "1" || boundsProp.equals("true", ignoreCase = true)) {
            scene.showVolumeBoundsWireframe = true
        }
        if (tiltProp.isNotEmpty()) {
            tiltProp.toFloatOrNull()?.let { deg ->
                state.localTiltOverride = TabletopView.normalizeTilt(deg.toDouble()).toFloat()
            }
        }
        if (stepsProp.isNotEmpty()) {
            snapshotFlow { scene.content != null }.first { it }
            runTabletopDebugSteps(
                spec = stepsProp,
                state = state,
                scene = scene,
                repo = repo,
                notify = notify,
            )
        }
    }

    val chromePalette = WindowChromePalette.of(state.theme.toNoteTheme())
    val barPalette = chromePalette.forAugmentBar()
    val metersPerDp = remember(density, lengthConverter) {
        runCatching {
            with(density) { lengthConverter.dpToLength(1.dp, LengthUnit.Meters) }
        }.getOrDefault(0.0005f).takeIf { it.isFinite() && it > 0f } ?: 0.0005f
    }

    val importModelsFromPicker: () -> Unit = {
        openPanel = null
        runCatching {
            PickerWindow.openModels(
                context = context,
                onRejected = { rejections ->
                    val summary = rejections.joinToString("；") { it.reason }
                    notify(summary)
                },
                onPicked = { uris ->
                    importModelUris(
                        context = context,
                        repo = repo,
                        state = state,
                        scope = scope,
                        uris = uris,
                        notify = notify,
                    )
                },
            )
        }.onFailure {
            notify("无法打开模型文件选择器")
        }
    }

    val hasBlockingSheet = showAiPlaceholderDialog || renamingModelId != null || scalingModelIds.isNotEmpty()
    val hasDismissibleLayer = state.editingNodeId != null ||
        hasBlockingSheet ||
        openPanel != null ||
        state.toolMode.isDrawing ||
        multiSelectMode ||
        state.selectedNodeIds.isNotEmpty()

    val dismissTopLayer: () -> Boolean = {
        when {
            state.editingNodeId != null -> {
                state.cancelEditNode()
                runCatching { rootFocus.requestFocus() }
                true
            }
            showAiPlaceholderDialog -> {
                showAiPlaceholderDialog = false
                runCatching { rootFocus.requestFocus() }
                true
            }
            renamingModelId != null -> {
                renamingModelId = null
                runCatching { rootFocus.requestFocus() }
                true
            }
            scalingModelIds.isNotEmpty() -> {
                scalingModelIds = emptyList()
                scaleInputError = null
                runCatching { rootFocus.requestFocus() }
                true
            }
            openPanel != null -> {
                openPanel = null
                true
            }
            state.toolMode.isDrawing -> {
                exitDrawMode()
                true
            }
            multiSelectMode -> {
                multiSelectMode = false
                true
            }
            state.selectedNodeIds.isNotEmpty() -> {
                state.clearSelection()
                true
            }
            else -> false
        }
    }

    SpatialBackHandler(enabled = hasDismissibleLayer) {
        dismissTopLayer()
    }

    // —— 主空间视口（3D 沙盘内容） ——
    Box(
        Modifier
            .fillMaxSize()
            .focusRequester(rootFocus)
            .focusable()
            .onPreviewKeyEvent { e ->
                val handled = keyboardInput.handleKey(
                    state = state,
                    key = e.key,
                    type = e.type,
                    repeatCount = e.nativeKeyEvent.repeatCount,
                    ctrlOrMeta = e.isCtrlPressed || e.isMetaPressed,
                    shift = e.isShiftPressed,
                    alt = e.isAltPressed,
                    hasBlockingDialog = hasBlockingSheet,
                    onSelectDrawTool = enterDrawMode,
                    onDismissLayer = dismissTopLayer,
                )
                gestureHandler.modifierMultiSelect = keyboardInput.isModifierHeld
                handled
            },
    ) {
        TabletopSpatialViewport(
            state = state,
            scene = scene,
            gestureHandler = gestureHandler,
            metersPerDp = metersPerDp,
            palette = chromePalette,
            barPalette = barPalette,
            multiSelectMode = multiSelectMode,
            selectionAdjustExpanded = selectionAdjustExpanded,
            model3dJobs = model3dJobs,
            onToggleSelectionAdjust = { selectionAdjustExpanded = !selectionAdjustExpanded },
            onOpenNote = onOpenNote,
            onOpenPhoto = onOpenPhoto,
            onRequestRenameModel = { node ->
                renameModelDraft = node.tabletopModelRenameInitial
                renamingModelId = node.id
            },
            onRequestScaleInput = { ids, currentPercent ->
                scalingModelIds = ids
                scaleInputDraft = currentPercent.toString()
                scaleInputError = null
            },
            onRetryAiModel = { node ->
                AiServices.init(context)
                if (!AiServices.isUiVisible) {
                    notify("请在设置 → AI 服务中开启 AI 后再重试")
                } else {
                    Model3dGenerationManager.retryGeneration(
                        repo = repo,
                        canvasPath = state.path,
                        node = node,
                        config = AiServices.config,
                        onNotice = notify,
                    )
                }
            },
            onGroupCreated = {
                multiSelectMode = false
                selectionAdjustExpanded = false
            },
            notify = notify,
        )

        if (state.deletedFromDisk) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center,
            ) {
                TabletopStatusCard(
                    message = "画布「${state.title}」已从磁盘删除",
                    actionLabel = "关闭窗口",
                    onAction = onClose,
                )
            }
        }
    }

    // —— 顶部非遮挡状态提示（AI 运行锁定） ——
    if (state.aiLocked && !state.deletedFromDisk) {
        Augment(
            anchor = NormalizedPoint3D.TopFront,
            alignment = AugmentContentAlignment.Center,
            offset = DpOffset3D(0.dp, 0.dp, FloatingToolbarTokens.ForwardOffset),
            enableMaterialBackground = false,
            cornerRadius = 0.dp,
        ) {
            Row(
                Modifier
                    .clip(CircleShape)
                    .background(Color.Transparent, CircleShape)
                    .backgroundMaterial(style = Material.Thick)
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .semantics { contentDescription = "画布 AI 运行中，沙盘编辑已锁定" },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    PicoIcons.Outlined.Info,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = PicoTheme.colorScheme.interaction,
                )
                Text(
                    "画布 AI 运行中，沙盘编辑已锁定",
                    style = PicoTheme.typography.titleSmall,
                    color = barPalette.primary,
                    maxLines = 1,
                )
            }
        }
    }

    // —— 前下方斜仰控制台 Augment（单层双岛，绕 +X 上仰 +35° + ViewPoint.All 四面跟随） ——
    if (!state.deletedFromDisk) {
        TabletopToolbarAugment {
            if (state.toolMode.isDrawing && !state.aiLocked) {
                CanvasDrawingToolbar(
                    tool = state.toolMode,
                    strokeColor = state.strokeColor,
                    strokeWidth = state.strokeWidth,
                    smoothing = state.strokeSmoothing,
                    tone = state.tone,
                    barPalette = barPalette,
                    popupPalette = chromePalette,
                    editable = true,
                    hasStrokes = state.doc.tabletopStrokes.isNotEmpty(),
                    canUndo = state.canUndo,
                    canRedo = state.canRedo,
                    panMode = state.drawPanMode,
                    onTogglePanMode = { state.drawPanMode = !state.drawPanMode },
                    onSelectTool = enterDrawMode,
                    onSelectColor = { CanvasDrawPrefs.setColor(context, it) },
                    onSelectWidth = { CanvasDrawPrefs.setWidth(context, it) },
                    onSelectSmoothing = { CanvasDrawPrefs.setSmoothing(context, it) },
                    onClearStrokes = {
                        if (state.clearStrokes()) notify("已清空地面笔迹")
                    },
                    onUndo = { state.undo() },
                    onRedo = { state.redo() },
                    onExitDrawMode = exitDrawMode,
                )
            } else {
                TabletopBottomToolbar(
                    state = state,
                    repo = repo,
                    barPalette = barPalette,
                    popupPalette = chromePalette,
                    openPanel = openPanel,
                    onOpenPanelChange = { next ->
                        if (next == TabletopPanel.MODEL) ensureSelectMode()
                        openPanel = next
                    },
                    onEnterDrawMode = { enterDrawMode(CanvasDrawPrefs.lastTool) },
                    onEnsureSelectMode = ensureSelectMode,
                    multiSelectMode = multiSelectMode,
                    onToggleMultiSelect = {
                        val next = !multiSelectMode
                        multiSelectMode = next
                        if (next) {
                            ensureSelectMode()
                            openPanel = null
                        } else if (state.selectedNodeIds.size > 1) {
                            state.primarySelectedId?.let { state.selectNode(it, multi = false) }
                        }
                    },
                    onImportModels = importModelsFromPicker,
                    onOpenAiPlaceholder = {
                        openPanel = null
                        aiPromptDraft = ""
                        showAiPlaceholderDialog = true
                    },
                )
            }
        }
    }

    // —— AI 生成 3D 模型弹窗（PICO Sheet，始终走用户自备 Tripo API） ——
    if (aiUiVisible && showAiPlaceholderDialog) {
        AiServices.init(context)
        val aiCfg = AiServices.config
        var selectedPreset by remember(showAiPlaceholderDialog, aiCfg.model3dPreset) {
            mutableStateOf(aiCfg.model3dPreset)
        }
        val isModel3dReady = aiCfg.isModel3dReady
        val canSubmit = !state.aiLocked && aiPromptDraft.trim().isNotEmpty() && isModel3dReady

        Sheet(
            onDismissRequest = { showAiPlaceholderDialog = false },
            title = { Text("AI 生成 3D 模型") },
        ) {
            Column(
                Modifier.width(440.dp).padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (isModel3dReady) {
                    Text(
                        "当前通道：Tripo 自定义 API（${aiCfg.model3dRegion.label}），生成期间可继续编辑沙盘。",
                        style = PicoTheme.typography.bodySmall,
                        color = PicoTheme.colorScheme.labelSecondary,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "生成档位",
                            style = PicoTheme.typography.labelMedium,
                            color = PicoTheme.colorScheme.labelSecondary,
                        )
                        SegmentControl(modifier = Modifier.fillMaxWidth()) {
                            Model3dPreset.entries.forEach { preset ->
                                SegmentItem(
                                    selected = selectedPreset == preset,
                                    onClick = { selectedPreset = preset },
                                    modifier = Modifier.weight(1f).semantics { contentDescription = "3D 生成档位：${preset.label}" },
                                    title = { Text(preset.label) },
                                )
                            }
                        }
                        Text(
                            "${selectedPreset.hint} · 输出约 3000 面自包含 .glb",
                            style = PicoTheme.typography.bodySmall,
                            color = PicoTheme.colorScheme.labelTertiary,
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            if (aiCfg.isCloud) {
                                AiDefaults.MODEL3D_CLOUD_UNAVAILABLE_NOTICE
                            } else {
                                "尚未配置个人 Tripo API Key，配置后即可在沙盘中直接生成低模 .glb。"
                            },
                            style = PicoTheme.typography.bodySmall,
                            color = PicoTheme.colorScheme.labelSecondary,
                        )
                        Text(
                            "请前往主窗口「设置 → AI 服务」配置 Tripo API。",
                            style = PicoTheme.typography.bodySmall,
                            color = PicoTheme.colorScheme.labelTertiary,
                        )
                    }
                }
                val submitAiPlaceholder: () -> Unit = {
                    val prompt = aiPromptDraft.trim()
                    val presetOverride = selectedPreset
                    val endpoint = aiCfg.effectiveModel3dEndpoint(presetOverride)
                    if (prompt.isNotEmpty() && endpoint != null) {
                        showAiPlaceholderDialog = false
                        multiSelectMode = false
                        val addedId = state.addAiPlaceholder(
                            prompt = prompt,
                            status = TabletopModelSpec.STATUS_GENERATING,
                            channel = endpoint.channelId,
                            preset = endpoint.preset.raw,
                        )
                        if (addedId != null) {
                            Model3dGenerationManager.startGeneration(
                                repo = repo,
                                canvasPath = state.path,
                                nodeId = addedId,
                                prompt = prompt,
                                config = aiCfg,
                                presetOverride = presetOverride,
                                onNotice = notify,
                            )
                            notify("已提交「$prompt」3D 生成任务，可继续编辑沙盘")
                        } else {
                            notify("画布 AI 正在运行，暂时无法添加模型")
                        }
                    }
                    runCatching { rootFocus.requestFocus() }
                }
                TextField(
                    value = aiPromptDraft,
                    onValueChange = { aiPromptDraft = it },
                    enabled = isModel3dReady,
                    modifier = Modifier
                        .fillMaxWidth()
                        .onPreviewKeyEvent { e ->
                            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (e.key) {
                                Key.Escape -> {
                                    showAiPlaceholderDialog = false
                                    runCatching { rootFocus.requestFocus() }
                                    true
                                }
                                Key.Enter, Key.NumPadEnter -> if (canSubmit && !e.isShiftPressed) {
                                    submitAiPlaceholder()
                                    true
                                } else false
                                else -> false
                            }
                        }
                        .semantics { contentDescription = "提示词" },
                    placeholder = {
                        Text(
                            if (isModel3dReady) "输入 3D 模型提示词（例如：未来感灯塔）"
                            else "配置 Tripo API 后即可输入提示词",
                        )
                    },
                    singleLine = true,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Button(
                        onClick = submitAiPlaceholder,
                        enabled = canSubmit,
                        modifier = Modifier.semantics { contentDescription = "开始生成" },
                    ) { Text("开始生成") }
                }
            }
        }
    }

    // —— 重命名模型弹窗（PICO Sheet） ——
    val activeRenameId = renamingModelId
    val renamingNode = activeRenameId?.let { state.doc.node(it) }
    if (activeRenameId != null && renamingNode != null && renamingNode.tabletopKind == CanvasTabletopKind.MODEL) {
        val isFileModel = renamingNode.tabletopModelSource == TabletopModelSpec.SOURCE_FILE
        val focus = remember(activeRenameId) { FocusRequester() }
        LaunchedEffect(activeRenameId) { runCatching { focus.requestFocus() } }
        Sheet(
            onDismissRequest = { renamingModelId = null },
            title = { Text("重命名模型") },
        ) {
            Column(
                Modifier.width(420.dp).padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (isFileModel) {
                    Text(
                        "仅修改此沙盘中的显示名称，不改动仓库模型文件名。",
                        style = PicoTheme.typography.bodySmall,
                        color = PicoTheme.colorScheme.labelSecondary,
                    )
                }
                val submitRename = {
                    state.renameModel(activeRenameId, renameModelDraft)
                    renamingModelId = null
                    runCatching { rootFocus.requestFocus() }
                    Unit
                }
                TextField(
                    value = renameModelDraft,
                    onValueChange = { renameModelDraft = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focus)
                        .onPreviewKeyEvent { e ->
                            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (e.key) {
                                Key.Escape -> {
                                    renamingModelId = null
                                    runCatching { rootFocus.requestFocus() }
                                    true
                                }
                                Key.Enter, Key.NumPadEnter -> if (!state.aiLocked && !e.isShiftPressed) {
                                    submitRename()
                                    true
                                } else false
                                else -> false
                            }
                        }
                        .semantics { contentDescription = "模型名称" },
                    placeholder = {
                        Text(if (isFileModel) "输入显示名称（留空隐藏标牌）" else "输入模型名称")
                    },
                    singleLine = true,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Button(
                        onClick = submitRename,
                        enabled = !state.aiLocked,
                        modifier = Modifier.semantics { contentDescription = "确定" },
                    ) { Text("确定") }
                }
            }
        }
    }

    // —— 设置模型大小弹窗（PICO Sheet） ——
    val hasValidScaleTargets = scalingModelIds.any { id ->
        state.doc.node(id)?.tabletopKind == CanvasTabletopKind.MODEL && id !in state.modelLoadErrors
    }
    if (scalingModelIds.isNotEmpty() && hasValidScaleTargets) {
        val focusKey = scalingModelIds.joinToString(",")
        val focus = remember(focusKey) { FocusRequester() }
        LaunchedEffect(focusKey) { runCatching { focus.requestFocus() } }
        Sheet(
            onDismissRequest = {
                scalingModelIds = emptyList()
                scaleInputError = null
            },
            title = { Text("设置模型大小") },
        ) {
            Column(
                Modifier.width(420.dp).padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    "输入缩放百分比（25% – 300%），例如 150",
                    style = PicoTheme.typography.bodySmall,
                    color = PicoTheme.colorScheme.labelSecondary,
                )
                val submitScale = {
                    val parsed = TabletopModelSpec.parseScalePercentInput(scaleInputDraft)
                    if (parsed == null) {
                        scaleInputError = "请输入 25–300 之间的数字"
                    } else {
                        state.setSelectedModelsScale(parsed)
                        scalingModelIds = emptyList()
                        scaleInputError = null
                        runCatching { rootFocus.requestFocus() }
                    }
                    Unit
                }
                TextField(
                    value = scaleInputDraft,
                    onValueChange = {
                        scaleInputDraft = it
                        if (scaleInputError != null) scaleInputError = null
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focus)
                        .onPreviewKeyEvent { e ->
                            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (e.key) {
                                Key.Escape -> {
                                    scalingModelIds = emptyList()
                                    scaleInputError = null
                                    runCatching { rootFocus.requestFocus() }
                                    true
                                }
                                Key.Enter, Key.NumPadEnter -> if (!state.aiLocked && !e.isShiftPressed) {
                                    submitScale()
                                    true
                                } else false
                                else -> false
                            }
                        }
                        .semantics { contentDescription = "缩放百分比" },
                    placeholder = { Text("例如 100") },
                    singleLine = true,
                )
                scaleInputError?.let { err ->
                    Text(
                        err,
                        style = PicoTheme.typography.bodySmall,
                        color = PicoTheme.colorScheme.error,
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Button(
                        onClick = submitScale,
                        enabled = !state.aiLocked,
                        modifier = Modifier.semantics { contentDescription = "确定" },
                    ) { Text("确定") }
                }
            }
        }
    }
}

/**
 * 独立的 3D 视口容器：隔离高频手势拖拽预览状态（`liveDragPreview` / `draftStroke`）的重组范围，
 * 避免 60–90 FPS 拖动物体/画线时反复重组底部 `Augment` 与弹层。
 */
@Composable
private fun TabletopSpatialViewport(
    state: TabletopState,
    scene: TabletopScene,
    gestureHandler: TabletopGestureHandler,
    metersPerDp: Float,
    palette: WindowChromePalette,
    barPalette: WindowChromePalette,
    multiSelectMode: Boolean,
    selectionAdjustExpanded: Boolean,
    model3dJobs: Map<String, Model3dJobProgress>,
    onToggleSelectionAdjust: () -> Unit,
    onOpenNote: (String) -> Unit,
    onOpenPhoto: (String) -> Unit,
    onRequestRenameModel: (CanvasNode) -> Unit,
    onRequestScaleInput: (List<String>, Int) -> Unit,
    onRetryAiModel: (CanvasNode) -> Unit,
    onGroupCreated: () -> Unit,
    notify: (String) -> Unit,
) {
    var viewportSizePx by remember { mutableStateOf(IntSize3D.Zero) }
    val activeContent = scene.content
    LaunchedEffect(viewportSizePx, activeContent) {
        val content = activeContent ?: return@LaunchedEffect
        if (viewportSizePx.width <= 0 || viewportSizePx.height <= 0) return@LaunchedEffect
        val depthPx = if (viewportSizePx.depth > 0) viewportSizePx.depth else viewportSizePx.height
        val sizeM = content.convertSize(
            Vector3(
                viewportSizePx.width.toFloat(),
                viewportSizePx.height.toFloat(),
                depthPx.toFloat(),
            ),
            ViewCoordinateSpace.Local,
            content.localSpatialCoordinateSpace,
        )
        if (sizeM.x.isFinite() && sizeM.y.isFinite() && sizeM.z.isFinite() &&
            sizeM.x > 0.15f && sizeM.y > 0.15f && sizeM.z > 0.15f
        ) {
            Log.d(
                TAG,
                "Volume size synced: px=${viewportSizePx.width}x${viewportSizePx.height}x$depthPx -> m=${sizeM.x}x${sizeM.y}x${sizeM.z}",
            )
            state.updateVolumeBounds(TabletopMath.VolumeBounds(sizeM.x, sizeM.y, sizeM.z))
        }
    }

    SpatialView(
        modifier = gestureHandler.attach(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned { coords ->
                    val s3d = coords.sizeIn3D
                    if (s3d.width > 0 && s3d.height > 0 && s3d != viewportSizePx) {
                        viewportSizePx = s3d
                    }
                },
        ),
        attachments = {
            AttachmentPanel(id = PANEL_0_ID) {
                TabletopInlineEditorAttachment(state = state, palette = palette)
            }
            AttachmentPanel(
                id = PANEL_1_ID,
                alignment = AttachmentPanelComponent.Alignment.BOTTOM_CENTER,
            ) {
                TabletopSelectionAttachment(
                    state = state,
                    palette = barPalette,
                    multiSelectMode = multiSelectMode,
                    adjustExpanded = selectionAdjustExpanded,
                    onToggleAdjust = onToggleSelectionAdjust,
                    onOpenNote = onOpenNote,
                    onOpenPhoto = onOpenPhoto,
                    onRequestRenameModel = onRequestRenameModel,
                    onRequestScaleInput = onRequestScaleInput,
                    onRetryAiModel = onRetryAiModel,
                    onGroupCreated = onGroupCreated,
                    notify = notify,
                )
            }
        },
        initial = { content, attachments ->
            val slots = listOfNotNull(
                attachments.entity(PANEL_0_ID),
                attachments.entity(PANEL_1_ID),
            )
            scene.attach(content, slots, dpToMeters = metersPerDp)
            scene.sync(state, selectionAdjustExpanded = selectionAdjustExpanded, model3dProgress = model3dJobs)
        },
        update = { _, _ ->
            // 读取全部会影响三维场景的状态，保证任意状态更新时增量同步 ECS 树
            state.doc
            state.view
            state.localTiltOverride
            state.volumeBounds
            state.theme
            state.dotGrid
            state.toolMode
            state.selectedNodeIds
            state.editingNodeId
            state.liveDragPreview
            state.draftStroke
            state.activeHandle
            state.rasterRevision
            state.modelLoadErrors
            scene.sync(state, selectionAdjustExpanded = selectionAdjustExpanded, model3dProgress = model3dJobs)
        },
    )
}

/**
 * 池化 `AttachmentPanel` 槽位 0：当节点进入编辑态（`editingNodeId != null`）时在节点上方展开实时编辑框；
 * 点击「完成」提交 1 步撤销并重新光栅化卡片贴图，「取消」放弃草稿并归还槽位。
 */
@Composable
private fun TabletopInlineEditorAttachment(
    state: TabletopState,
    palette: WindowChromePalette,
) {
    val editId = state.editingNodeId
    val node = editId?.let { state.doc.node(it) }
    if (editId == null || node == null) {
        Box(Modifier.size(1.dp))
        return
    }
    val focus = remember(editId) { FocusRequester() }
    LaunchedEffect(editId) {
        runCatching { focus.requestFocus() }
    }
    val isSticky = node.tabletopKind == CanvasTabletopKind.STICKY
    val shape = RoundedCornerShape(18.dp)
    val bgColor = if (isSticky) {
        CanvasPalette.stickyFill(node.color)
    } else if (palette.popupSurface != null) {
        palette.popupSurface
    } else {
        FuanColors.DarkFloatingSurface.copy(alpha = 0.94f)
    }
    val textColor = if (isSticky) CanvasPalette.stickyInk else FuanColors.LightInk
    val labelColor = if (isSticky) CanvasPalette.stickyInk.copy(alpha = 0.65f) else FuanColors.LightInk.copy(alpha = 0.72f)

    CompositionLocalProvider(LocalDisableAlpha provides 1f) {
        Column(
            modifier = Modifier
                .width(340.dp)
                .clip(shape)
                .background(bgColor, shape)
                .border(1.5.dp, PicoTheme.colorScheme.interaction, shape)
                .vibrantEffect(Vibrant.None)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = if (isSticky) "编辑便签" else "编辑文本",
                style = PicoTheme.typography.titleSmall,
                color = labelColor,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (isSticky) Color.White.copy(alpha = 0.42f) else Color.White.copy(alpha = 0.09f),
                        RoundedCornerShape(12.dp),
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                if (state.editingDraftText.isEmpty()) {
                    Text(
                        text = if (isSticky) "输入便签内容…" else "输入文本内容…",
                        style = PicoTheme.typography.bodyMedium,
                        color = labelColor,
                    )
                }
                BasicTextField(
                    value = state.editingDraftText,
                    onValueChange = state::updateEditDraft,
                    textStyle = TextStyle(
                        color = textColor,
                        fontSize = 18.sp,
                        lineHeight = 24.sp,
                    ),
                    cursorBrush = SolidColor(PicoTheme.colorScheme.interaction),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focus)
                        .onPreviewKeyEvent { e ->
                            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when {
                                e.key == Key.Escape -> {
                                    state.cancelEditNode()
                                    true
                                }
                                (e.key == Key.Enter || e.key == Key.NumPadEnter) &&
                                    (e.isCtrlPressed || e.isMetaPressed) && !state.aiLocked -> {
                                    state.commitEditNode(editId, state.editingDraftText)
                                    true
                                }
                                else -> false
                            }
                        }
                        .semantics { contentDescription = "沙盘文本编辑框" },
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                Button(
                    onClick = { state.cancelEditNode() },
                    size = ButtonDefaults.Regular,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isSticky) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.12f),
                        contentColor = textColor,
                    ),
                    modifier = Modifier.semantics { contentDescription = "取消" },
                ) { Text("取消", color = textColor) }
                Button(
                    onClick = { state.commitEditNode(editId, state.editingDraftText) },
                    enabled = !state.aiLocked,
                    size = ButtonDefaults.Regular,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PicoTheme.colorScheme.interaction,
                        contentColor = PicoTheme.colorScheme.labelPrimaryLight,
                    ),
                    modifier = Modifier.semantics { contentDescription = "完成" },
                ) { Text("完成", color = PicoTheme.colorScheme.labelPrimaryLight) }
            }
        }
    }
}

/**
 * 槽位 1 `AttachmentPanel`：浮于选中对象上方的就近操作胶囊。
 * - 默认单行仅展示高频动作（多选成组、平铺/立牌、微调、编辑/打开、解组/删组、删除/移除）；
 * - 点击「微调」后在主操作行上方就地展开高度与朝向步进区（配合 `BOTTOM_CENTER` 对齐，主行位置不跳动）。
 */
@Composable
private fun TabletopSelectionAttachment(
    state: TabletopState,
    palette: WindowChromePalette,
    multiSelectMode: Boolean,
    adjustExpanded: Boolean,
    onToggleAdjust: () -> Unit,
    onOpenNote: (String) -> Unit,
    onOpenPhoto: (String) -> Unit,
    onRequestRenameModel: (CanvasNode) -> Unit,
    onRequestScaleInput: (List<String>, Int) -> Unit,
    onRetryAiModel: (CanvasNode) -> Unit,
    onGroupCreated: () -> Unit,
    notify: (String) -> Unit,
) {
    if (state.editingNodeId != null || state.toolMode != CanvasDrawTool.SELECT) {
        Box(Modifier.size(1.dp))
        return
    }
    val selectedNodes = state.selectedNodeIds.mapNotNull { state.doc.node(it) }
    if (selectedNodes.isEmpty()) {
        Box(Modifier.size(1.dp))
        return
    }
    val primary = state.selectedNode ?: selectedNodes.last()
    val primaryKind = primary.tabletopKind
    val editable = !state.aiLocked
    val hasModelError = selectedNodes.size == 1 && primary.id in state.modelLoadErrors

    val canGroup = (multiSelectMode || selectedNodes.size > 1) && selectedNodes.any {
        it.tabletopKind?.isContent == true
    }
    val hasCard = selectedNodes.any {
        val k = it.tabletopKind
        k != null && k != CanvasTabletopKind.GROUP && k != CanvasTabletopKind.MODEL
    }
    val adjustableModelIds = selectedNodes.filter {
        it.tabletopKind == CanvasTabletopKind.MODEL && it.id !in state.modelLoadErrors
    }.map { it.id }
    val hasAdjustableModel = adjustableModelIds.isNotEmpty()
    val hasNonGroup = selectedNodes.any {
        val k = it.tabletopKind
        k != null && k != CanvasTabletopKind.GROUP && it.id !in state.modelLoadErrors
    }
    val showAdjust = adjustExpanded && hasNonGroup
    val elevMeters = primary.tabletopElevation.toFloat()
    val elevCm = (elevMeters * 100f).roundToInt()
    val yawDeg = primary.tabletopYaw.roundToInt()
    val modelScaleNode = if (primaryKind == CanvasTabletopKind.MODEL && primary.id !in state.modelLoadErrors) {
        primary
    } else {
        selectedNodes.lastOrNull { it.tabletopKind == CanvasTabletopKind.MODEL && it.id !in state.modelLoadErrors }
    }
    val modelScale = modelScaleNode?.tabletopModelScale ?: 1.0
    val scalePercent = (modelScale * 100.0).roundToInt()

    val shape = if (showAdjust) RoundedCornerShape(24.dp) else CircleShape
    val paper = palette.barSurface
    val surface = when {
        paper != null -> Modifier
            .clip(shape)
            .background(paper, shape)
            .border(1.dp, palette.barBorder, shape)
            .vibrantEffect(Vibrant.None)
        else -> Modifier
            .clip(shape)
            .background(Color.Transparent, shape)
            .backgroundMaterial(style = Material.Thick)
    }

    CompositionLocalProvider(LocalDisableAlpha provides 1f) {
        Column(
            modifier = surface.padding(FloatingToolbarTokens.BarPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (showAdjust) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(FloatingToolbarTokens.ItemGap),
                    ) {
                        Text(
                            text = "高度",
                            style = PicoTheme.typography.labelMedium,
                            color = palette.secondary,
                            modifier = Modifier.padding(horizontal = 6.dp),
                        )
                        CapsuleIconAction(
                            icon = PicoIcons.Outlined.ArrowUp,
                            description = "升高",
                            palette = palette,
                            enabled = editable && elevMeters < TabletopMath.MAX_ELEVATION_M - 0.001f,
                        ) { state.stepElevation(0.04f) }
                        Text(
                            text = "${elevCm}cm",
                            style = PicoTheme.typography.labelMedium,
                            color = palette.primary,
                            modifier = Modifier
                                .padding(horizontal = 4.dp)
                                .semantics { contentDescription = "高度 ${elevCm} 厘米" },
                        )
                        CapsuleIconAction(
                            icon = PicoIcons.Outlined.ArrowDown,
                            description = "降低",
                            palette = palette,
                            enabled = editable && elevMeters > 0.001f,
                        ) { state.stepElevation(-0.04f) }
                        CapsulePillButton(
                            icon = null,
                            label = "落地",
                            description = "落地",
                            palette = palette,
                            enabled = editable && elevMeters > 0.001f,
                        ) { state.landSelected() }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(FloatingToolbarTokens.ItemGap),
                    ) {
                        Text(
                            text = "朝向",
                            style = PicoTheme.typography.labelMedium,
                            color = palette.secondary,
                            modifier = Modifier.padding(horizontal = 6.dp),
                        )
                        CapsuleIconAction(
                            icon = PicoIcons.Outlined.ArrowLeft,
                            description = "左转 15°",
                            palette = palette,
                            enabled = editable,
                        ) { state.stepYaw(-15f) }
                        Text(
                            text = "${yawDeg}°",
                            style = PicoTheme.typography.labelMedium,
                            color = palette.primary,
                            modifier = Modifier
                                .padding(horizontal = 4.dp)
                                .semantics { contentDescription = "朝向 ${yawDeg} 度" },
                        )
                        CapsuleIconAction(
                            icon = PicoIcons.Outlined.ArrowRight,
                            description = "右转 15°",
                            palette = palette,
                            enabled = editable,
                        ) { state.stepYaw(15f) }
                        CapsulePillButton(
                            icon = null,
                            label = "回正 0°",
                            description = "回正 0°",
                            palette = palette,
                            enabled = editable && abs(primary.tabletopYaw) > 0.1,
                        ) { state.resetSelectedYaw() }
                    }

                    if (hasAdjustableModel) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(FloatingToolbarTokens.ItemGap),
                        ) {
                            Text(
                                text = "大小",
                                style = PicoTheme.typography.labelMedium,
                                color = palette.secondary,
                                modifier = Modifier.padding(horizontal = 6.dp),
                            )
                            CapsulePillButton(
                                icon = PicoIcons.Outlined.Edit,
                                label = "$scalePercent%",
                                description = "输入模型大小",
                                palette = palette,
                                enabled = editable,
                            ) { onRequestScaleInput(adjustableModelIds, scalePercent) }
                            CapsulePillButton(
                                icon = null,
                                label = "重置 100%",
                                description = "重置大小",
                                palette = palette,
                                enabled = editable && abs(modelScale - 1.0) > 0.001,
                            ) { state.resetSelectedModelScale() }
                        }
                    }
                }
                HorizontalDivider(
                    modifier = Modifier.width(if (hasAdjustableModel) 290.dp else 260.dp),
                    color = palette.divider,
                )
            }

            Row(
                modifier = Modifier.height(FloatingToolbarTokens.ActionHeight),
                horizontalArrangement = Arrangement.spacedBy(FloatingToolbarTokens.ItemGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                var hasPreviousGroup = false

                if (canGroup) {
                    CapsulePillButton(
                        icon = FuanIcons.Group,
                        label = "成组",
                        description = "成组",
                        palette = palette,
                        enabled = editable,
                    ) {
                        if (state.groupSelected() != null) {
                            onGroupCreated()
                        }
                    }
                    hasPreviousGroup = true
                }

                if (hasCard || hasNonGroup) {
                    if (hasPreviousGroup) CapsuleDivider(palette)
                    if (hasCard) {
                        val isUpright = primary.tabletopPose == TabletopPose.UPRIGHT
                        CapsulePillButton(
                            icon = if (isUpright) PicoIcons.Outlined.Collapse else FuanIcons.Stage,
                            label = if (isUpright) "平铺" else "立牌",
                            description = "平铺 / 立牌",
                            palette = palette,
                            enabled = editable,
                            active = isUpright,
                        ) { state.toggleSelectedPose() }
                    }
                    if (hasNonGroup) {
                        CapsulePillButton(
                            icon = FuanIcons.Resize,
                            label = "微调",
                            description = if (hasAdjustableModel) "高度、朝向与大小微调" else "高度与朝向微调",
                            palette = palette,
                            enabled = editable,
                            active = showAdjust,
                        ) { onToggleAdjust() }
                    }
                    hasPreviousGroup = true
                }

                if (selectedNodes.size == 1) {
                    when (primaryKind) {
                        CanvasTabletopKind.STICKY, CanvasTabletopKind.LABEL, CanvasTabletopKind.TEXT -> {
                            if (hasPreviousGroup) CapsuleDivider(palette)
                            CapsulePillButton(
                                icon = PicoIcons.Outlined.Edit,
                                label = "编辑",
                                description = "编辑",
                                palette = palette,
                                enabled = editable,
                            ) { state.beginEditNode(primary.id) }
                            hasPreviousGroup = true
                        }
                        CanvasTabletopKind.FILE -> {
                            if (hasPreviousGroup) CapsuleDivider(palette)
                            CapsulePillButton(
                                icon = FuanIcons.OpenAside,
                                label = "打开",
                                description = "打开",
                                palette = palette,
                                enabled = true,
                            ) {
                                val rel = primary.file.orEmpty()
                                if (rel.isNotEmpty() && state.repo.index.notes[rel] != null) onOpenNote(rel)
                                else notify("找不到笔记：$rel")
                            }
                            hasPreviousGroup = true
                        }
                        CanvasTabletopKind.IMAGE -> {
                            if (hasPreviousGroup) CapsuleDivider(palette)
                            CapsulePillButton(
                                icon = FuanIcons.OpenAside,
                                label = "打开",
                                description = "打开",
                                palette = palette,
                                enabled = true,
                            ) {
                                val rel = primary.file.orEmpty()
                                if (rel.isNotEmpty() && state.repo.files.file(rel).isFile) onOpenPhoto(rel)
                                else notify("找不到图片：$rel")
                            }
                            hasPreviousGroup = true
                        }
                        CanvasTabletopKind.MODEL -> {
                            val isFailedAi = primary.tabletopModelSource == TabletopModelSpec.SOURCE_AI_PLACEHOLDER &&
                                primary.tabletopModel?.status == TabletopModelSpec.STATUS_FAILED
                            if (isFailedAi) {
                                if (hasPreviousGroup) CapsuleDivider(palette)
                                CapsulePillButton(
                                    icon = FuanIcons.Sync,
                                    label = "重试",
                                    description = "重试生成",
                                    palette = palette,
                                    enabled = editable,
                                ) { onRetryAiModel(primary) }
                                hasPreviousGroup = true
                            }
                            if (!hasModelError) {
                                if (hasPreviousGroup) CapsuleDivider(palette)
                                CapsulePillButton(
                                    icon = PicoIcons.Outlined.Edit,
                                    label = "重命名",
                                    description = "重命名",
                                    palette = palette,
                                    enabled = editable,
                                ) { onRequestRenameModel(primary) }
                                hasPreviousGroup = true
                            }
                        }
                        CanvasTabletopKind.GROUP -> {
                            if (hasPreviousGroup) CapsuleDivider(palette)
                            CapsulePillButton(
                                icon = FuanIcons.Duplicate,
                                label = "复制",
                                description = "复制",
                                palette = palette,
                                enabled = editable,
                            ) { state.duplicateSelected() }
                            CapsulePillButton(
                                icon = FuanIcons.Group,
                                label = "解组",
                                description = "解组",
                                palette = palette,
                                enabled = editable,
                            ) { state.ungroupSelected() }
                            CapsulePillButton(
                                icon = PicoIcons.Outlined.Delete,
                                label = "删组",
                                description = "删组",
                                palette = palette,
                                enabled = editable,
                                destructive = true,
                            ) { state.deleteNode(primary.id) }
                            hasPreviousGroup = true
                        }
                        else -> Unit
                    }
                }

                if (!hasModelError && (selectedNodes.size > 1 || primaryKind != CanvasTabletopKind.GROUP)) {
                    if (selectedNodes.size > 1 && hasPreviousGroup) {
                        CapsuleDivider(palette)
                    }
                    CapsulePillButton(
                        icon = FuanIcons.Duplicate,
                        label = "复制",
                        description = "复制",
                        palette = palette,
                        enabled = editable,
                    ) { state.duplicateSelected() }
                    hasPreviousGroup = true
                }

                if (selectedNodes.size > 1 || primaryKind != CanvasTabletopKind.GROUP) {
                    if (hasPreviousGroup) CapsuleDivider(palette)
                    if (hasModelError) {
                        CapsulePillButton(
                            icon = PicoIcons.Outlined.Delete,
                            label = "移除",
                            description = "移除",
                            palette = palette,
                            enabled = editable,
                            destructive = true,
                        ) { state.deleteSelected() }
                    } else {
                        CapsuleIconAction(
                            icon = PicoIcons.Outlined.Delete,
                            description = "删除",
                            palette = palette,
                            enabled = editable,
                            destructive = true,
                        ) { state.deleteSelected() }
                    }
                }
            }
        }
    }
}

/**
 * 桌面沙盘前下方斜仰控制台 Augment（方案 B）：
 * - 锚定 Volume 前下缘 `BottomFront`、居中对齐并前浮 `24 dp`（在官方 `<= 32 dp` 规范内，同时确保上仰后不穿插桌面）；
 * - 真机实测 SpatialUI `Augment` 的 `RotationAxis3D.X` 与 Android `View.rotationX` 同向（Y 向下），
 *   须绕 `+X` 旋转 **正角 `+35°`** 才使正面向上仰起迎向俯视用户的视线（负角会朝地面倾斜）；
 * - `followViewpoints = ViewPoint.All` 启用 PICO 系统四面视角自动跟随。
 */
@Composable
private fun TabletopToolbarAugment(content: @Composable () -> Unit) {
    Augment(
        anchor = NormalizedPoint3D.BottomFront,
        alignment = AugmentContentAlignment.Center,
        offset = DpOffset3D(0.dp, 0.dp, 24.dp),
        rotation3D = Rotation3D(
            degree = 35f,
            axis = RotationAxis3D.X,
            pivot = NormalizedPoint3D.Center,
        ),
        followViewpoints = ViewPoint.All,
        enableMaterialBackground = false,
        cornerRadius = 0.dp,
        content = content,
    )
}

@Composable
private fun TabletopBottomToolbar(
    state: TabletopState,
    repo: VaultRepository,
    barPalette: WindowChromePalette,
    popupPalette: WindowChromePalette,
    openPanel: TabletopPanel?,
    onOpenPanelChange: (TabletopPanel?) -> Unit,
    onEnterDrawMode: () -> Unit,
    onEnsureSelectMode: () -> Unit,
    multiSelectMode: Boolean,
    onToggleMultiSelect: () -> Unit,
    onImportModels: () -> Unit,
    onOpenAiPlaceholder: () -> Unit,
) {
    val editable = !state.aiLocked

    Row(
        horizontalArrangement = Arrangement.spacedBy(FloatingToolbarTokens.IslandGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 左岛：视图与外观、新建便签/文本/模型、绘制
        FloatingToolbarIsland(barPalette) {
            PopoverAbove(
                open = openPanel == TabletopPanel.VIEW,
                onDismiss = { if (openPanel == TabletopPanel.VIEW) onOpenPanelChange(null) },
                gap = FloatingToolbarTokens.PopupAboveButtonGap,
                toggleKey = TabletopPanel.VIEW,
                palette = popupPalette,
                anchor = {
                    CapsulePillButton(
                        icon = PicoIcons.Outlined.ZoomIn,
                        label = "视图",
                        description = "沙盘视图",
                        palette = barPalette,
                        active = openPanel == TabletopPanel.VIEW,
                    ) {
                        if (!PopoverToggle.justDismissed(TabletopPanel.VIEW)) {
                            onOpenPanelChange(if (openPanel == TabletopPanel.VIEW) null else TabletopPanel.VIEW)
                        }
                    }
                },
            ) {
                TabletopViewAndAppearancePanel(
                    state = state,
                    repo = repo,
                    palette = popupPalette,
                    onDismiss = { onOpenPanelChange(null) },
                )
            }

            CapsuleDivider(barPalette)

            CapsuleIconAction(
                icon = FuanIcons.Sticky,
                description = "便签",
                palette = barPalette,
                enabled = editable,
            ) {
                onEnsureSelectMode()
                onOpenPanelChange(null)
                state.addSticky()
            }

            CapsuleIconAction(
                icon = PicoIcons.Outlined.TextIcon,
                description = "文本",
                palette = barPalette,
                enabled = editable,
            ) {
                onEnsureSelectMode()
                onOpenPanelChange(null)
                state.addText()
            }

            PopoverAbove(
                open = openPanel == TabletopPanel.MODEL,
                onDismiss = { if (openPanel == TabletopPanel.MODEL) onOpenPanelChange(null) },
                gap = FloatingToolbarTokens.PopupAboveButtonGap,
                toggleKey = TabletopPanel.MODEL,
                palette = popupPalette,
                anchor = {
                    CapsulePillButton(
                        icon = PicoIcons.Outlined.Cube,
                        label = "模型",
                        description = "模型",
                        palette = barPalette,
                        enabled = editable,
                        active = openPanel == TabletopPanel.MODEL,
                    ) {
                        if (!PopoverToggle.justDismissed(TabletopPanel.MODEL)) {
                            onOpenPanelChange(if (openPanel == TabletopPanel.MODEL) null else TabletopPanel.MODEL)
                        }
                    }
                },
            ) {
                TabletopModelPanel(
                    state = state,
                    palette = popupPalette,
                    onDismiss = { onOpenPanelChange(null) },
                    onImportModels = onImportModels,
                    onOpenAiPlaceholder = onOpenAiPlaceholder,
                )
            }

            CapsulePillButton(
                icon = PicoIcons.Outlined.Edit,
                label = "绘制",
                description = "绘制",
                palette = barPalette,
                enabled = editable,
            ) {
                onOpenPanelChange(null)
                onEnterDrawMode()
            }
        }

        // 右岛：多选、撤销、重做
        FloatingToolbarIsland(barPalette) {
            val multiColors = ToggleButtonDefaults.toggleButtonColors(
                checkedContainerColor = PicoTheme.colorScheme.interaction,
                checkedContentColor = PicoTheme.colorScheme.labelPrimaryLight,
                uncheckedContainerColor = Color.Transparent,
                uncheckedContentColor = barPalette.primary,
            )
            // PICO SpatialUI 6.3.4 中 ToggleButtonDefaults.Regular 指向 Min，需显式传 ButtonDefaults.Regular
            ToggleButton(
                checked = multiSelectMode,
                onCheckedChange = { onToggleMultiSelect() },
                size = ButtonDefaults.Regular,
                shape = CircleShape,
                colors = multiColors,
                contentPadding = PaddingValues(horizontal = 12.dp),
                modifier = Modifier
                    .then(if (multiSelectMode) Modifier.vibrantEffect(Vibrant.None) else Modifier)
                    .semantics { contentDescription = "多选" },
            ) {
                Icon(FuanIcons.MultiSelect, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("多选", maxLines = 1)
            }

            CapsuleIconAction(
                icon = FuanIcons.Undo,
                description = "撤销",
                palette = barPalette,
                enabled = state.canUndo,
            ) { state.undo() }

            CapsuleIconAction(
                icon = FuanIcons.Redo,
                description = "重做",
                palette = barPalette,
                enabled = state.canRedo,
            ) { state.redo() }
        }
    }
}

@Composable
private fun TabletopViewAndAppearancePanel(
    state: TabletopState,
    repo: VaultRepository,
    palette: WindowChromePalette,
    onDismiss: () -> Unit,
) {
    val zoomPercent = "${(state.view.zoom * 100.0).roundToInt()}%"
    val isTilted = abs(state.tiltDeg - TabletopView.TILT_ANGLE.toFloat()) < 1f
    val tiltLabel = if (isTilted) "25° 绘图桌" else "0° 沙盘"

    ToolbarPopoverFrame(
        title = "沙盘视图",
        subtitle = "缩放 $zoomPercent · $tiltLabel",
        width = 380.dp,
        palette = palette,
        onDismiss = onDismiss,
        closeDescription = "关闭沙盘视图",
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PopupActionButton(
                icon = FuanIcons.FitAll,
                label = "适应全部",
                palette = palette,
                modifier = Modifier.weight(1f),
            ) { state.fitAll() }
            PopupActionButton(
                icon = PicoIcons.Outlined.ZoomIn,
                label = "放大",
                palette = palette,
                modifier = Modifier.weight(1f),
            ) { state.zoomBy(1.25f) }
            PopupActionButton(
                icon = PicoIcons.Outlined.ZoomOut,
                label = "缩小",
                palette = palette,
                modifier = Modifier.weight(1f),
            ) { state.zoomBy(1f / 1.25f) }
        }

        HorizontalDivider(color = palette.divider)

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("桌面倾角", style = PicoTheme.typography.titleSmall, color = palette.primary)
            ThemedSegments(
                labels = listOf("0° 沙盘", "25° 绘图桌"),
                selected = if (isTilted) 1 else 0,
                palette = palette,
                onSelect = { index ->
                    val target = if (index == 1) {
                        TabletopView.TILT_ANGLE.toFloat()
                    } else {
                        TabletopView.TILT_FLAT.toFloat()
                    }
                    if (abs(state.tiltDeg - target) >= 1f) {
                        state.setTilt(target)
                    }
                },
            )
        }

        HorizontalDivider(color = palette.divider)

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("窗口外观", style = PicoTheme.typography.titleSmall, color = palette.primary)
            AppearanceThemeSegments(
                selectedTheme = state.theme.toNoteTheme(),
                palette = palette,
                onSelect = { nextTheme: NoteTheme ->
                    repo.updateSettings { it.copy(theme = nextTheme, canvasTheme = nextTheme.toCanvasTheme()) }
                },
            )
        }

        HorizontalDivider(color = palette.divider)

        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                PicoIcons.Outlined.Grid,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = palette.primary,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "点阵",
                style = PicoTheme.typography.titleSmall,
                color = palette.primary,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = repo.settings.canvasDotGrid,
                onCheckedChange = { on -> repo.updateSettings { it.copy(canvasDotGrid = on) } },
                modifier = Modifier.semantics { contentDescription = "点阵" },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TabletopModelPanel(
    state: TabletopState,
    palette: WindowChromePalette,
    onDismiss: () -> Unit,
    onImportModels: () -> Unit,
    onOpenAiPlaceholder: () -> Unit,
) {
    val aiUiVisible = AiServices.isUiVisible
    var selectedColor by remember { mutableStateOf("1") }
    var customLabel by remember { mutableStateOf("") }
    val fieldColors = if (palette.isPaper) {
        TextFieldDefaults.textFieldColors(
            textColor = palette.primary,
            backgroundColor = palette.fieldBackground,
            focusedColor = palette.fieldFocused,
            placeholderColor = palette.tertiary,
            errorColor = PicoTheme.colorScheme.error,
        )
    } else {
        TextFieldDefaults.textFieldColors()
    }

    ToolbarPopoverFrame(
        title = "模型与棋子",
        subtitle = if (aiUiVisible) "预设几何棋子、导入 .glb/.usdz 或 AI 生成 3D 模型" else "预设几何棋子或导入 .glb/.usdz",
        width = 420.dp,
        palette = palette,
        onDismiss = onDismiss,
        closeDescription = "关闭模型面板",
    ) {
        // 颜色选择与可选短标签
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            Text("预设色", style = PicoTheme.typography.labelLarge, color = palette.secondary, modifier = Modifier.padding(end = 4.dp))
            for (c in CanvasColors.presets) {
                val raw = CanvasPalette.raw(c) ?: Color.Gray
                val active = selectedColor == c
                val name = CanvasColors.name(c) ?: c
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .spatialHoverEffect()
                        .semantics { contentDescription = "预设颜色 $name" }
                        .clickable { selectedColor = c },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(raw, CircleShape)
                            .border(
                                width = if (active) 2.5.dp else 1.dp,
                                color = if (active) PicoTheme.colorScheme.interaction else palette.divider,
                                shape = CircleShape,
                            )
                            .vibrantEffect(Vibrant.None),
                    )
                }
            }
        }

        TextField(
            value = customLabel,
            onValueChange = { customLabel = it },
            colors = fieldColors,
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = "短标签" },
            placeholder = { Text("短标签（可选，默认使用模型名）", color = palette.tertiary) },
            singleLine = true,
        )

        // 7 种预设棋子与几何体
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (item in PRESET_MODEL_ITEMS) {
                Button(
                    onClick = {
                        val label = customLabel.trim().ifEmpty { item.displayName }
                        state.addPresetModel(item.preset, color = selectedColor, label = label)
                        onDismiss()
                    },
                    enabled = !state.aiLocked,
                    size = ButtonDefaults.Regular,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.controlFill,
                        contentColor = palette.primary,
                    ),
                    modifier = Modifier.semantics { contentDescription = item.displayName },
                ) {
                    Icon(
                        PicoIcons.Outlined.Cube,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = CanvasPalette.raw(selectedColor) ?: palette.primary,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(item.displayName, color = palette.primary, maxLines = 1)
                }
            }
        }

        HorizontalDivider(color = palette.divider)

        // 导入本地 .glb / .usdz 与 AI 生成 3D 模型入口
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = onImportModels,
                enabled = !state.aiLocked,
                size = ButtonDefaults.Regular,
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.controlFill,
                    contentColor = palette.primary,
                ),
                modifier = Modifier
                    .weight(1f)
                    .semantics { contentDescription = "导入模型 (.glb/.usdz)" },
            ) {
                Icon(PicoIcons.Outlined.Folder, contentDescription = null, modifier = Modifier.size(18.dp), tint = palette.primary)
                Spacer(Modifier.width(6.dp))
                Text("导入模型 (.glb/.usdz)", color = palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (aiUiVisible) {
                Button(
                    onClick = onOpenAiPlaceholder,
                    enabled = !state.aiLocked,
                    size = ButtonDefaults.Regular,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.activePillFill,
                        contentColor = palette.activePillContent,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .semantics { contentDescription = "AI 生成 3D 模型" },
                ) {
                    Icon(FuanIcons.Sparkles, contentDescription = null, modifier = Modifier.size(18.dp), tint = palette.activePillContent)
                    Spacer(Modifier.width(6.dp))
                    Text("AI 生成 3D 模型", color = palette.activePillContent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun CapsuleIconAction(
    icon: ImageVector,
    description: String,
    palette: WindowChromePalette,
    enabled: Boolean = true,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val foreground = when {
        !enabled -> palette.disabled
        destructive -> PicoTheme.colorScheme.error
        else -> palette.primary
    }
    IconButton(
        onClick = onClick,
        enabled = enabled,
        size = IconButtonDefaults.iconButtonSize(FloatingToolbarTokens.ActionHeight),
        shape = CircleShape,
        colors = IconButtonDefaults.iconButtonColors(containerColor = Color.Transparent, contentColor = foreground),
        modifier = Modifier.semantics { contentDescription = description },
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(FloatingToolbarTokens.IconSize), tint = foreground)
    }
}

@Composable
private fun CapsulePillButton(
    icon: ImageVector?,
    label: String,
    description: String,
    palette: WindowChromePalette,
    enabled: Boolean = true,
    active: Boolean = false,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val container = if (active) palette.activePillFill else Color.Transparent
    val foreground = when {
        !enabled -> palette.disabled
        destructive -> PicoTheme.colorScheme.error
        active -> palette.activePillContent
        else -> palette.primary
    }
    Button(
        onClick = onClick,
        enabled = enabled,
        size = ButtonDefaults.Regular,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = foreground),
        contentPadding = PaddingValues(horizontal = 12.dp),
        modifier = Modifier.semantics { contentDescription = description },
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(FloatingToolbarTokens.LabelIconSize), tint = foreground)
            Spacer(Modifier.width(FloatingToolbarTokens.LabelIconGap))
        }
        Text(label, maxLines = 1, color = foreground)
    }
}

@Composable
private fun PopupActionButton(
    icon: ImageVector,
    label: String,
    palette: WindowChromePalette,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        size = ButtonDefaults.Regular,
        colors = ButtonDefaults.buttonColors(containerColor = palette.controlFill, contentColor = palette.primary),
        contentPadding = PaddingValues(horizontal = 10.dp),
        modifier = modifier.semantics { contentDescription = label },
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp), tint = palette.primary)
        Spacer(Modifier.width(4.dp))
        Text(label, color = palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun CapsuleDivider(palette: WindowChromePalette) {
    VerticalDivider(
        Modifier
            .height(26.dp)
            .padding(horizontal = 4.dp),
        color = palette.divider,
    )
}

@Composable
private fun TabletopStatusCard(
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .width(360.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color.Transparent, RoundedCornerShape(24.dp))
                .backgroundMaterial(style = Material.Thick)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = message,
                style = PicoTheme.typography.titleMedium,
                color = PicoTheme.colorScheme.labelPrimary,
                textAlign = TextAlign.Center,
            )
            Button(
                onClick = onAction,
                size = ButtonDefaults.Regular,
                modifier = Modifier.semantics { contentDescription = actionLabel },
            ) {
                Text(actionLabel)
            }
        }
    }
}

/** 全空间 Stage（星图 / 相机取景场）打开时收起本 Volumetric 窗口，退出时还原。 */
@Composable
private fun MinimizeDuringFullSpaceStage(repo: VaultRepository) {
    val navigator = LocalSpatialNavigator.current
    val scope = rememberCoroutineScope()
    DisposableEffect(navigator, repo) {
        var minimized = false
        var flushedOnEnter = false
        val job = scope.launch {
            snapshotFlow { Fuan.fullSpaceStageOpen }.collect { open ->
                if (open && !flushedOnEnter) {
                    flushedOnEnter = true
                    repo.flushAll()
                } else if (!open) {
                    flushedOnEnter = false
                }
                if (open && !minimized) {
                    repeat(10) {
                        if (minimized || !Fuan.fullSpaceStageOpen) return@repeat
                        minimized = runCatching { navigator.minimizeWindowContainer() }.getOrDefault(false)
                        if (minimized) Fuan.minimizedWindows++ else delay(200)
                    }
                } else if (!open && minimized) {
                    runCatching { navigator.restoreWindowContainer() }
                    minimized = false
                    Fuan.minimizedWindows = (Fuan.minimizedWindows - 1).coerceAtLeast(0)
                }
            }
        }
        onDispose {
            job.cancel()
            if (minimized) {
                Fuan.minimizedWindows = (Fuan.minimizedWindows - 1).coerceAtLeast(0)
            }
        }
    }
}

// —— 本地 .glb / .usdz 模型导入 ——

private fun importModelUris(
    context: Context,
    repo: VaultRepository,
    state: TabletopState,
    scope: CoroutineScope,
    uris: List<Uri>,
    notify: (String) -> Unit,
): Job? {
    if (uris.isEmpty() || state.aiLocked) return null
    return scope.launch {
        val importedNames = ArrayList<String>(uris.size)
        var failed = 0
        var lastError: String? = null
        for (uri in uris) {
            try {
                val vaultPath = copyModelUriToVault(context, repo, uri)
                if (state.addLocalModel(vaultPath) != null) {
                    importedNames += VaultPaths.fileName(vaultPath)
                } else {
                    failed++
                    lastError = "画布 AI 运行中，未能插入模型"
                }
            } catch (t: Throwable) {
                failed++
                lastError = t.message
                Log.w(TAG, "导入模型失败: $uri", t)
            }
        }
        when {
            importedNames.isNotEmpty() && failed == 0 ->
                notify("已导入模型：${importedNames.joinToString("、")}")
            importedNames.isNotEmpty() ->
                notify("已导入 ${importedNames.size} 个模型，$failed 个失败")
            else ->
                notify("导入模型失败：${lastError ?: "无法读取文件"}")
        }
    }
}

private suspend fun copyModelUriToVault(
    context: Context,
    repo: VaultRepository,
    uri: Uri,
): String {
    val resolver = context.contentResolver
    val (displayName, bytes) = withContext(Dispatchers.IO) {
        val name = PickerWindow.resolveDisplayName(context, uri)
        val data = resolver.openInputStream(uri)?.use { it.readBytes() } ?: error("无法读取模型文件")
        name to data
    }
    val rejection = PickerWindow.validateModelFileName(displayName)
    if (rejection != null) error(rejection.reason)
    val leaf = displayName.substringAfterLast('/')
    val ext = leaf.substringAfterLast('.', "").lowercase()
    val rawBase = leaf.substringBeforeLast('.', leaf)
    val base = rawBase.replace(Regex("[\\\\/:*?\"<>|#^\\[\\]]"), " ").trim()
        .ifBlank { "模型 " + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date()) }
    return repo.addAttachment(base, ext, bytes)
}

// —— 调试与模拟器自动化指令（debug.fuan.tabletop.tilt / debug.fuan.tabletop.steps） ——

private suspend fun runTabletopDebugSteps(
    spec: String,
    state: TabletopState,
    scene: TabletopScene,
    repo: VaultRepository,
    notify: (String) -> Unit,
) {
    val steps = spec.split(',').mapNotNull { raw ->
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return@mapNotNull null
        val at = trimmed.substringAfterLast('@', "").toDoubleOrNull() ?: return@mapNotNull null
        val body = trimmed.substringBeforeLast('@')
        val name = body.substringBefore(':').lowercase()
        val arg = body.substringAfter(':', "")
        Triple(name, arg, at)
    }.sortedBy { it.third }
    if (steps.isEmpty()) return

    val startMs = SystemClock.uptimeMillis()
    for ((name, arg, atSec) in steps) {
        val elapsedSec = (SystemClock.uptimeMillis() - startMs) / 1000.0
        val waitMs = ((atSec - elapsedSec) * 1000.0).toLong()
        if (waitMs > 0L) delay(waitMs)
        Log.i(TAG, "自动化步骤：$name${if (arg.isNotEmpty()) ":$arg" else ""}")
        runCatching {
            executeDebugStep(name, arg, state, repo, notify)
            scene.sync(state)
        }.onFailure { err ->
            Log.w(TAG, "自动化步骤失败：$name:$arg", err)
        }
    }
}

private fun executeDebugStep(
    name: String,
    arg: String,
    state: TabletopState,
    repo: VaultRepository,
    notify: (String) -> Unit,
) {
    val parts = if (arg.isEmpty()) emptyList() else arg.split(':')
    when (name) {
        "tilt" -> {
            val deg = parts.firstOrNull()?.toFloatOrNull() ?: TabletopView.TILT_ANGLE.toFloat()
            state.setTilt(deg)
        }
        "pan" -> {
            val dx = parts.getOrNull(0)?.toFloatOrNull() ?: 80f
            val dz = parts.getOrNull(1)?.toFloatOrNull() ?: 40f
            val scale = (TabletopMath.BASE_METERS_PER_UNIT * state.view.zoom).toFloat()
            state.panBy(dx * scale, dz * scale)
        }
        "zoom" -> {
            val factor = parts.firstOrNull()?.toFloatOrNull() ?: 1.25f
            state.zoomBy(factor)
        }
        "fit", "fitall" -> state.fitAll()
        "select" -> {
            val target = resolveDebugNode(state, parts.firstOrNull()) { it.tabletopKind != null }
            if (target != null) state.selectNode(target.id, multi = false)
        }
        "pose" -> {
            val target = resolveDebugNode(state, parts.firstOrNull()) {
                val k = it.tabletopKind
                k != null && k != CanvasTabletopKind.GROUP && k != CanvasTabletopKind.MODEL
            } ?: return
            state.selectNode(target.id, multi = false)
            val explicit = parts.getOrNull(1)?.lowercase()
            when (explicit) {
                "flat" -> state.setSelectedPose(TabletopPose.FLAT)
                "upright" -> state.setSelectedPose(TabletopPose.UPRIGHT)
                else -> state.toggleSelectedPose()
            }
        }
        "elevate" -> {
            val target = resolveDebugNode(state, parts.getOrNull(0)) {
                val k = it.tabletopKind
                k != null && k != CanvasTabletopKind.GROUP
            } ?: return
            val meters = parts.getOrNull(1)?.toFloatOrNull() ?: 0.16f
            state.selectNode(target.id, multi = false)
            state.startElevationDrag(target.id)
            state.updateElevationDrag(meters)
            state.commitElevationDrag()
        }
        "yaw" -> {
            val target = resolveDebugNode(state, parts.getOrNull(0)) {
                val k = it.tabletopKind
                k != null && k != CanvasTabletopKind.GROUP
            } ?: return
            val deg = parts.getOrNull(1)?.toFloatOrNull() ?: 45f
            state.selectNode(target.id, multi = false)
            state.startYawDrag(target.id)
            state.updateYawDrag(deg)
            state.commitYawDrag()
        }
        "groupdrag" -> {
            val target = resolveDebugNode(state, parts.getOrNull(0)) {
                it.tabletopKind == CanvasTabletopKind.GROUP
            } ?: resolveDebugNode(state, parts.getOrNull(0)) {
                it.tabletopKind?.isContent == true
            } ?: return
            val dx = parts.getOrNull(1)?.toDoubleOrNull() ?: 60.0
            val dz = parts.getOrNull(2)?.toDoubleOrNull() ?: 40.0
            state.selectNode(target.id, multi = false)
            state.startNodeDrag(target.id)
            state.updateNodeDrag(dx, dz)
            state.commitNodeDrag()
        }
        "drag" -> {
            val target = resolveDebugNode(state, parts.getOrNull(0)) {
                it.tabletopKind?.isContent == true
            } ?: return
            val dx = parts.getOrNull(1)?.toDoubleOrNull() ?: 60.0
            val dz = parts.getOrNull(2)?.toDoubleOrNull() ?: 40.0
            state.selectNode(target.id, multi = false)
            state.startNodeDrag(target.id)
            state.updateNodeDrag(dx, dz)
            state.commitNodeDrag()
        }
        "stroke" -> {
            val kind = TabletopStrokeKind.of(parts.firstOrNull()?.lowercase()) ?: TabletopStrokeKind.FREEHAND
            val cx = state.view.cx
            val cz = state.view.cz
            val pts = buildSampleStrokePoints(kind, cx, cz)
            state.commitStroke(
                TabletopStroke(
                    id = TabletopEdits.newStrokeId(state.doc),
                    kind = kind,
                    color = state.strokeColor,
                    width = state.strokeWidth,
                    points = pts,
                ),
            )
        }
        "erase" -> {
            val last = state.doc.tabletopStrokes.lastOrNull() ?: return
            val mid = last.points[last.points.size / 2]
            state.eraseStrokeAt(mid.first, mid.second)
        }
        "clearstrokes" -> state.clearStrokes()
        "preset" -> {
            val preset = TabletopPresetModel.of(parts.firstOrNull()?.lowercase()) ?: TabletopPresetModel.PAWN
            val item = PRESET_MODEL_ITEMS.firstOrNull { it.preset == preset }
            state.addPresetModel(preset, label = item?.displayName ?: preset.label)
        }
        "aiplaceholder" -> {
            val prompt = arg.ifBlank { "rocket" }
            state.addAiPlaceholder(prompt)
            notify("已生成「$prompt」AI 占位模型")
        }
        "sticky" -> state.addSticky(arg)
        "text" -> state.addText(arg)
        "edit" -> {
            val target = resolveDebugNode(state, parts.getOrNull(0)) { it.tabletopKind?.isText == true } ?: return
            val newText = parts.drop(1).joinToString(":").ifBlank { "沙盘更新文本" }
            if (state.beginEditNode(target.id)) {
                state.commitEditNode(target.id, newText)
            }
        }
        "group" -> state.groupSelected()
        "ungroup" -> state.ungroupSelected()
        "duplicate" -> state.duplicateSelected()
        "scale" -> {
            val target = resolveDebugNode(state, parts.getOrNull(0)) {
                it.tabletopKind == CanvasTabletopKind.MODEL
            } ?: return
            val nextScale = parts.getOrNull(1)?.toDoubleOrNull() ?: 1.5
            state.selectNode(target.id, multi = false)
            state.setModelScale(target.id, nextScale)
        }
        "rename" -> {
            val target = resolveDebugNode(state, parts.getOrNull(0)) {
                it.tabletopKind == CanvasTabletopKind.MODEL
            } ?: return
            val nextName = parts.drop(1).joinToString(":").ifBlank { "模型副本" }
            state.selectNode(target.id, multi = false)
            state.renameModel(target.id, nextName)
        }
        "delete" -> state.deleteSelected()
        "undo" -> state.undo()
        "redo" -> state.redo()
        "theme" -> {
            val next = when (parts.firstOrNull()?.lowercase()) {
                "light" -> NoteTheme.LIGHT
                "dark" -> NoteTheme.DARK
                else -> NoteTheme.GLASS
            }
            repo.updateSettings { it.copy(theme = next, canvasTheme = next.toCanvasTheme()) }
            state.syncTheme(next.toCanvasTheme())
        }
        "grid" -> {
            val on = parts.firstOrNull() != "0"
            repo.updateSettings { it.copy(canvasDotGrid = on) }
            state.syncDotGrid(on)
        }
    }
}

private fun resolveDebugNode(
    state: TabletopState,
    token: String?,
    predicate: (CanvasNode) -> Boolean,
): CanvasNode? {
    val nodes = state.doc.tabletopNodes
    if (token.isNullOrBlank() || token.equals("first", ignoreCase = true)) {
        return nodes.firstOrNull(predicate)
    }
    return state.doc.node(token)?.takeIf(predicate) ?: nodes.firstOrNull(predicate)
}

private fun buildSampleStrokePoints(
    kind: TabletopStrokeKind,
    cx: Double,
    cz: Double,
): List<Pair<Double, Double>> = when (kind) {
    TabletopStrokeKind.FREEHAND -> List(12) { i ->
        val t = (i - 5.5) / 5.5
        (cx + t * 140.0) to (cz + sin(t * PI) * 45.0)
    }
    TabletopStrokeKind.CIRCLE -> listOf(
        cx to cz,
        (cx + 80.0) to cz,
    )
    TabletopStrokeKind.ARROW -> listOf(
        (cx - 120.0) to (cz + 70.0),
        (cx - 30.0) to (cz + 15.0),
        (cx + 60.0) to (cz - 30.0),
        (cx + 130.0) to (cz - 75.0),
    )
}
