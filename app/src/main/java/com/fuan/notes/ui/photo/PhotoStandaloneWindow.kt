package com.fuan.notes.ui.photo

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.fuan.notes.app.Fuan
import com.fuan.notes.core.stereo.PhotoPlaylistExtractor
import com.fuan.notes.data.VaultEvent
import com.fuan.notes.data.VaultRepository
import com.fuan.notes.data.ai.AiServices
import com.fuan.notes.data.ai.CloudAiConsent
import com.fuan.notes.ui.common.FuanMotion
import com.fuan.notes.ui.common.FuanToastHost
import com.fuan.notes.ui.common.FuanToastHostState
import com.fuan.notes.ui.common.SpatialBackHandler
import com.fuan.notes.ui.note.NotePalette
import com.fuan.notes.ui.note.WindowChromePalette
import com.fuan.notes.ui.shell.AiServicesSheet
import com.fuan.notes.ui.shell.ShellMetrics
import com.fuan.notes.ui.shell.ShellTiers
import com.fuan.notes.ui.shell.SubwindowGeometry
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.windows.Subwindow
import com.pico.spatial.ui.design.windows.SubwindowPlacement
import com.pico.spatial.ui.foundation.geometry.DpOffset3D
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.WindowContainerScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 独立看图浮窗：可从窗内灯箱一键拆出到旁侧独立空间窗口，
 * 支持完整立体播放、平面缩放与多图翻页，并响应星图收起/还原与仓库删除/重命名事件。
 */
@Composable
fun WindowContainerScope.PhotoStandaloneWindow(
    initialPath: String?,
    initialPlaylist: List<String>?,
    onAskAi: ((currentPath: String) -> Unit)? = null,
) {
    PicoTheme {
        val navigator = LocalSpatialNavigator.current
        var initialRepo by remember { mutableStateOf(Fuan.repository) }
        val repo = Fuan.repository
        if (initialRepo == null && repo != null) {
            initialRepo = repo
        }
        val error = Fuan.loadError
        when {
            repo == null && error != null -> StandaloneMessage("仓库加载失败：$error")
            repo == null -> StandaloneMessage("正在打开仓库…")
            initialRepo != null && repo !== initialRepo -> {
                LaunchedEffect(initialRepo, repo) {
                    initialRepo?.flushAll()
                    navigator.closeWindowContainer()
                }
                StandaloneMessage("正在切换仓库…")
            }
            else -> key(repo) {
                PhotoStandaloneContent(
                    repo = repo,
                    initialPath = initialPath,
                    initialPlaylist = initialPlaylist,
                    onAskAi = onAskAi,
                )
            }
        }
    }
}

@Composable
private fun WindowContainerScope.PhotoStandaloneContent(
    repo: VaultRepository,
    initialPath: String?,
    initialPlaylist: List<String>?,
    onAskAi: ((currentPath: String) -> Unit)?,
) {
    MinimizePhotoWindowDuringStarMap()

    val seedPath = initialPath?.takeIf { it.isNotBlank() }
    if (seedPath == null) {
        StandaloneMessage("未指定图片")
        return
    }

    val (normalizedList, _) = remember(seedPath, initialPlaylist) {
        PhotoPlaylistExtractor.resolveInitialIndex(seedPath, initialPlaylist.orEmpty())
    }
    var activePath by remember(seedPath) { mutableStateOf(seedPath) }
    var activePlaylist by remember(normalizedList) { mutableStateOf(normalizedList) }
    var deletedAll by remember(seedPath) { mutableStateOf(false) }

    LaunchedEffect(repo, seedPath) {
        repo.events.collect { event ->
            when (event) {
                is VaultEvent.Renamed -> {
                    val remap: (String) -> String = { p ->
                        when {
                            p == event.oldPath -> event.newPath
                            p.startsWith(event.oldPath + "/") -> event.newPath + p.removePrefix(event.oldPath)
                            else -> p
                        }
                    }
                    activePath = remap(activePath)
                    activePlaylist = activePlaylist.map(remap).distinct()
                }
                is VaultEvent.Deleted -> {
                    val matches: (String) -> Boolean = { p ->
                        p == event.path || p.startsWith(event.path + "/")
                    }
                    val oldList = activePlaylist
                    val oldIndex = oldList.indexOf(activePath).coerceAtLeast(0)
                    val remaining = oldList.filterNot(matches)
                    if (matches(activePath)) {
                        if (remaining.isEmpty()) {
                            activePlaylist = emptyList()
                            deletedAll = true
                        } else {
                            val nextIndex = oldIndex.coerceAtMost(remaining.lastIndex)
                            activePlaylist = remaining
                            activePath = remaining[nextIndex]
                        }
                    } else if (remaining.size != oldList.size) {
                        activePlaylist = remaining
                    }
                }
            }
        }
    }

    val navigator = LocalSpatialNavigator.current
    val context = LocalContext.current
    remember { AiServices.init(context) }
    val aiUiVisible = AiServices.isUiVisible
    val scope = rememberCoroutineScope()
    val toastHost = remember(scope) { FuanToastHostState(scope) }
    DisposableEffect(toastHost) {
        onDispose { toastHost.clear() }
    }
    val density = LocalDensity.current
    val converter = LocalPhysicalLengthConverter.current
    val viewDistanceDp = remember(converter) {
        val measured = runCatching {
            converter.lengthToDp(SubwindowGeometry.DefaultViewDistanceMeters, LengthUnit.Meters).value
        }.getOrDefault(0f)
        SubwindowGeometry.resolveViewDistanceDp(measured)
    }

    var windowWidth by remember { mutableStateOf(1040.dp) }
    var windowHeight by remember { mutableStateOf(740.dp) }
    val minimalHolder = remember { mutableStateOf(false) }
    val minimal = ShellTiers.isMinimal(windowWidth, minimalHolder.value)
    LaunchedEffect(windowWidth) {
        minimalHolder.value = ShellTiers.isMinimal(windowWidth, minimalHolder.value)
    }

    val photoAi = remember(repo) {
        PhotoAiController(
            repo = repo,
            context = context,
            scope = scope,
            notify = { msg, action, onAction -> toastHost.show(message = msg, actionLabel = action, onAction = onAction) },
            isStandaloneWindow = true,
        )
    }
    val noteOrganizer = remember(repo) {
        StartPagePhotoAiController(
            repo = repo,
            context = context,
            scope = scope,
            notify = { msg, action, onAction -> toastHost.show(message = msg, actionLabel = action, onAction = onAction) },
        )
    }
    DisposableEffect(photoAi, noteOrganizer) {
        onDispose {
            photoAi.dispose()
            noteOrganizer.dispose()
        }
    }
    LaunchedEffect(aiUiVisible) {
        if (!aiUiVisible) {
            photoAi.close()
            noteOrganizer.discard()
            CloudAiConsent.dismiss()
        }
    }
    var showAiSettingsSheet by remember { mutableStateOf(false) }
    var darkroomEnabled by remember { mutableStateOf(false) }
    var aiPanelFocused by remember { mutableStateOf(false) }
    val rootFocus = remember { FocusRequester() }
    val handleStandaloneBack: () -> Unit = {
        when {
            showAiSettingsSheet -> {
                showAiSettingsSheet = false
                photoAi.refreshConfigStatus()
            }
            noteOrganizer.isOpen -> noteOrganizer.discard()
            photoAi.isOpen -> photoAi.close()
            else -> navigator.closeWindowContainer()
        }
    }
    SpatialBackHandler(enabled = true, onBack = handleStandaloneBack)
    val chromePalette = WindowChromePalette.of(repo.settings.theme)
    val notePalette = NotePalette.of(repo.settings.theme)
    val windowShape = RoundedCornerShape(ShellMetrics.WindowRadius)
    val animatedWindowBg by animateColorAsState(
        targetValue = if (darkroomEnabled) PhotoDarkroomBackdrop else (notePalette.background ?: Color.Transparent),
        animationSpec = FuanMotion.standardFadeSpec(),
        label = "standalonePhotoBackdrop",
    )
    val startOrganizeFromTurn: (PhotoAiTurn) -> Unit = { turn ->
        photoAi.close()
        noteOrganizer.startOrganize(
            paths = listOf(turn.path),
            folderPath = "",
            userIntent = turn.question,
            onOpenSettings = { showAiSettingsSheet = true },
            fallbackVisionResult = turn.visionResult,
            fallbackQuestion = turn.question,
            fallbackOcrOnly = turn.isOcrOnly,
        )
    }

    if (deletedAll) {
        StandaloneMessage("图片已删除")
        return
    }

    val standaloneKeyModifier = Modifier.onPreviewKeyEvent { e ->
        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        if (e.key == Key.Escape) {
            handleStandaloneBack()
            return@onPreviewKeyEvent true
        }
        if (aiUiVisible && (e.isCtrlPressed || e.isMetaPressed) && e.key == Key.J) {
            if (photoAi.isOpen && photoAi.currentPath == activePath) {
                photoAi.close()
            } else {
                photoAi.openFor(activePath)
            }
            return@onPreviewKeyEvent true
        }
        false
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(standaloneKeyModifier)
            .focusRequester(rootFocus)
            .focusable()
            .onSizeChanged {
                windowWidth = with(density) { it.width.toDp() }
                windowHeight = with(density) { it.height.toDp() }
            }
            .clip(windowShape)
            .background(animatedWindowBg, windowShape),
        contentAlignment = Alignment.Center,
    ) {
        StereoPhotoStageView(
            repo = repo,
            initialPath = activePath,
            playlist = activePlaylist,
            isStandaloneWindow = true,
            palette = chromePalette,
            windowWidth = windowWidth,
            aiOpen = aiUiVisible && (photoAi.isOpen || noteOrganizer.isOpen),
            aiInputFocused = aiPanelFocused,
            darkroomEnabled = darkroomEnabled,
            onToggleDarkroom = { darkroomEnabled = !darkroomEnabled },
            onClose = handleStandaloneBack,
            onOpenStandalone = null,
            onAskAi = if (aiUiVisible) {
                onAskAi ?: { path ->
                    if (photoAi.isOpen && photoAi.currentPath == path) {
                        photoAi.close()
                    } else {
                        photoAi.openFor(path)
                    }
                }
            } else {
                null
            },
            onCurrentPathChanged = { path -> photoAi.onPathChanged(path) },
            modifier = Modifier.fillMaxSize(),
        )

        if (aiUiVisible && (photoAi.isOpen || noteOrganizer.isOpen) && minimal) {
            val fallbackW = (windowWidth - 28.dp).coerceIn(260.dp, 380.dp)
            val fallbackH = (windowHeight - 96.dp).coerceAtLeast(240.dp)
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .width(fallbackW)
                    .heightIn(max = fallbackH)
                    .onFocusChanged { aiPanelFocused = it.hasFocus }
                    .zIndex(25f),
            ) {
                if (noteOrganizer.isOpen) {
                    StartPagePhotoAiPanel(
                        controller = noteOrganizer,
                        palette = chromePalette,
                        isSubwindow = false,
                        onClose = { noteOrganizer.discard() },
                        onOpenedNote = { createdPath ->
                            Fuan.openNoteWindow(navigator, createdPath)
                        },
                    )
                } else {
                    PhotoAiInspectorContent(
                        ai = photoAi,
                        palette = chromePalette,
                        isSubwindow = false,
                        onClose = { photoAi.close() },
                        onOpenAiSettings = { showAiSettingsSheet = true },
                        onOrganizeAsNewNote = startOrganizeFromTurn,
                    )
                }
            }
        }
    }

    val targetDegree = SubwindowGeometry.adaptiveDegrees(windowWidth, viewDistanceDp)
    val animatedDegree by animateFloatAsState(
        targetValue = targetDegree,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "standalonePhotoAiAngle",
    )
    if (aiUiVisible && (photoAi.isOpen || noteOrganizer.isOpen) && !minimal) {
        Subwindow(
            placement = SubwindowPlacement.Right,
            offset = DpOffset3D(SubwindowGeometry.Gap, 0.dp, 0.dp),
            rotation3D = SubwindowGeometry.rotationForRightSubwindow(animatedDegree),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .then(standaloneKeyModifier)
                    .onFocusChanged { aiPanelFocused = it.hasFocus },
            ) {
                if (noteOrganizer.isOpen) {
                    StartPagePhotoAiPanel(
                        controller = noteOrganizer,
                        palette = chromePalette,
                        isSubwindow = true,
                        onClose = { noteOrganizer.discard() },
                        onOpenedNote = { createdPath ->
                            Fuan.openNoteWindow(navigator, createdPath)
                        },
                    )
                } else {
                    PhotoAiInspectorContent(
                        ai = photoAi,
                        palette = chromePalette,
                        isSubwindow = true,
                        onClose = { photoAi.close() },
                        onOpenAiSettings = { showAiSettingsSheet = true },
                        onOrganizeAsNewNote = startOrganizeFromTurn,
                    )
                }
            }
        }
    }

    FuanToastHost(state = toastHost, windowWidth = windowWidth)

    if (showAiSettingsSheet) {
        AiServicesSheet(
            windowWidth = windowWidth,
            windowHeight = windowHeight,
            onDismiss = {
                showAiSettingsSheet = false
                photoAi.refreshConfigStatus()
            },
        )
    }
}

@Composable
private fun MinimizePhotoWindowDuringStarMap() {
    val navigator = LocalSpatialNavigator.current
    val scope = rememberCoroutineScope()
    DisposableEffect(navigator) {
        var minimized = false
        val job = scope.launch {
            snapshotFlow { Fuan.fullSpaceStageOpen }.collect { open ->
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

@Composable
private fun StandaloneMessage(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, color = PicoTheme.colorScheme.labelSecondary)
    }
}
