package com.fuan.notes.ui.photo

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fuan.notes.core.settings.NoteTheme
import com.fuan.notes.core.stereo.ConvergencePreset
import com.fuan.notes.core.stereo.PhotoPlaylistExtractor
import com.fuan.notes.core.stereo.StereoPhotoInfo
import com.fuan.notes.core.stereo.StereoToneMode
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.data.VaultRepository
import com.fuan.notes.data.ai.CloudAiConsent
import com.fuan.notes.data.stereo.ComposedStereoDisplay
import com.fuan.notes.data.stereo.StereoDisplayCache
import com.fuan.notes.data.stereo.StereoDisplayCacheKey
import com.fuan.notes.ui.common.CloudAiConsentOverlay
import com.fuan.notes.ui.common.FuanIcons
import com.fuan.notes.ui.common.FloatingToolbarAugment
import com.fuan.notes.ui.common.FloatingToolbarIsland
import com.fuan.notes.ui.common.FloatingToolbarTokens
import com.fuan.notes.ui.common.loadBitmap
import com.fuan.notes.ui.note.WindowChromePalette
import com.fuan.notes.ui.theme.FuanColors
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.IconButtonDefaults
import com.pico.spatial.ui.design.LocalDisableAlpha
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.SegmentControl
import com.pico.spatial.ui.design.SegmentControlDefaults
import com.pico.spatial.ui.design.SegmentItem
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.ToggleButton
import com.pico.spatial.ui.design.ToggleButtonDefaults
import com.pico.spatial.ui.design.ToggleIconButton
import com.pico.spatial.ui.design.ToggleIconButtonDefaults
import com.pico.spatial.ui.design.VerticalDivider
import com.pico.spatial.ui.design.containerCornerRadius
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.filled.PlayerContrastRatio
import com.pico.spatial.ui.design.icons.outlined.Minus
import com.pico.spatial.ui.design.icons.outlined.Plus
import com.pico.spatial.ui.design.itemContentPadding
import com.pico.spatial.ui.design.stereoImage.StereoImage
import com.pico.spatial.ui.design.stereoImage.TextureLayout
import com.pico.spatial.ui.design.textStyle
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.vibrantEffect
import com.pico.spatial.ui.platform.Material
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.exp
import kotlin.math.roundToInt

private const val MAX_PLANE_IMAGE_SIDE = 2400
private const val MIN_PLANE_SCALE = 1f
private const val MAX_PLANE_SCALE = 4f
private const val DOUBLE_TAP_SCALE = 2.2f

/** 可选「暗室聚焦」观影衬底色（深炭不透明，压暗环境突出夜景/高对比立体照）。 */
internal val PhotoDarkroomBackdrop = FuanColors.DarkroomBackdrop

/**
 * 立体与 2D 照片全画幅查看核心舞台组件：
 * - 窗内沉浸灯箱（[PhotoLightboxOverlay]）与独立看图浮窗（[PhotoStandaloneWindow]）共用同一实现；
 * - 窗内顶部仅保留无框极简抬头，全部操作收口至底部同心悬浮胶囊 `FloatingToolbarAugment`，
 *   并与窗口三态外观（毛玻璃 / 雾白 / 曜石黑）及可选「暗室聚焦」开关联动。
 */
@Composable
fun StereoPhotoStageView(
    repo: VaultRepository,
    initialPath: String,
    playlist: List<String>,
    isStandaloneWindow: Boolean,
    palette: WindowChromePalette,
    windowWidth: Dp,
    aiOpen: Boolean,
    aiInputFocused: Boolean = false,
    darkroomEnabled: Boolean,
    onToggleDarkroom: () -> Unit,
    onClose: () -> Unit,
    onOpenStandalone: ((currentPath: String, playlist: List<String>) -> Unit)? = null,
    onAskAi: ((currentPath: String) -> Unit)? = null,
    onCurrentPathChanged: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val (resolvedList, resolvedInitialIndex) = remember(initialPath, playlist) {
        PhotoPlaylistExtractor.resolveInitialIndex(initialPath, playlist)
    }
    var currentIndex by remember(resolvedList, resolvedInitialIndex) {
        mutableIntStateOf(resolvedInitialIndex)
    }
    val currentPath = resolvedList.getOrElse(currentIndex) { initialPath }
    LaunchedEffect(currentPath) {
        onCurrentPathChanged?.invoke(currentPath)
    }
    val currentFile = remember(repo, currentPath) { repo.files.file(currentPath) }
    val indexedModified = repo.index.files[currentPath]?.modified
    val fileExists = currentFile.isFile
    val fileModified = if (fileExists) currentFile.lastModified() else 0L
    val fileSize = if (fileExists) currentFile.length() else 0L

    // 探测是否为立体照片，立体态固定以智能窗 AUTO 播放
    var inspectionReady by remember(currentPath, indexedModified, fileModified, fileSize) {
        mutableStateOf(false)
    }
    var stereoInfo by remember(currentPath, indexedModified, fileModified, fileSize) {
        mutableStateOf<StereoPhotoInfo?>(null)
    }
    var stereoMode by remember(currentPath) { mutableStateOf(true) }

    LaunchedEffect(currentPath, indexedModified, fileModified, fileSize) {
        if (!fileExists) {
            stereoInfo = null
            stereoMode = false
            inspectionReady = true
            return@LaunchedEffect
        }
        val info = withContext(Dispatchers.IO) {
            StereoDisplayCache.inspectCached(currentFile)
        }
        stereoInfo = info
        stereoMode = info != null
        inspectionReady = true
    }

    // 后台预热相邻上一张 / 下一张立体照，保证左右翻页零等待
    LaunchedEffect(currentIndex, resolvedList) {
        if (resolvedList.size <= 1) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            val neighbors = listOf(currentIndex - 1, currentIndex + 1)
                .filter { it in resolvedList.indices && it != currentIndex }
            for (idx in neighbors) {
                val neighborFile = repo.files.file(resolvedList[idx])
                if (!neighborFile.isFile) continue
                StereoDisplayCache.inspectCached(neighborFile) ?: continue
                val key = StereoDisplayCacheKey(
                    filePath = neighborFile.absolutePath,
                    lastModifiedMs = neighborFile.lastModified(),
                    fileSizeBytes = neighborFile.length(),
                    convergence = ConvergencePreset.AUTO,
                    toneMode = StereoToneMode.SRGB_LIFT,
                    swapEyes = false,
                    softEdge = true,
                )
                StereoDisplayCache.getOrComposeDisplayResult(neighborFile, key)
            }
        }
    }

    val isStereo = stereoInfo != null
    val activeStereo = isStereo && stereoMode

    // 立体展示缓存：先同步读 LRU，命中即 0 ms 渲染，绝不闪现未处理暗色原图 SBS
    val displayKey = if (activeStereo && fileExists) {
        StereoDisplayCacheKey(
            filePath = currentFile.absolutePath,
            lastModifiedMs = fileModified,
            fileSizeBytes = fileSize,
            convergence = ConvergencePreset.AUTO,
            toneMode = StereoToneMode.SRGB_LIFT,
            swapEyes = false,
            softEdge = true,
        )
    } else {
        null
    }
    val syncCachedResult = displayKey?.let { StereoDisplayCache.getCachedDisplayResult(it) }
    var asyncStereoResult by remember(displayKey) { mutableStateOf<ComposedStereoDisplay?>(syncCachedResult) }
    var stereoComposeFailed by remember(displayKey) { mutableStateOf(false) }

    LaunchedEffect(displayKey) {
        if (displayKey == null) {
            asyncStereoResult = null
            stereoComposeFailed = false
            return@LaunchedEffect
        }
        if (syncCachedResult != null) {
            asyncStereoResult = syncCachedResult
            stereoComposeFailed = false
            return@LaunchedEffect
        }
        stereoComposeFailed = false
        val composed = StereoDisplayCache.getOrComposeDisplayResult(currentFile, displayKey)
        asyncStereoResult = composed
        if (composed == null) {
            stereoComposeFailed = true
        }
    }

    val stereoResult = syncCachedResult ?: asyncStereoResult
    val stereoBitmap = stereoResult?.bitmap

    // 2D 平面图（普通 2D 图片、立体照切至「平面」态，或立体合成未命中期间的左眼柔过渡占位）
    val needPlaneBitmap = fileExists && (!activeStereo || stereoBitmap == null)
    var planeBitmap by remember(currentPath, fileModified, fileSize) { mutableStateOf<ImageBitmap?>(null) }
    var planeLoadFinished by remember(currentPath, fileModified, fileSize) { mutableStateOf(false) }

    LaunchedEffect(currentPath, fileModified, fileSize, needPlaneBitmap) {
        if (!needPlaneBitmap || planeBitmap != null) return@LaunchedEffect
        val maxSide = if (activeStereo) 1600 else MAX_PLANE_IMAGE_SIDE
        val loaded = loadBitmap(currentFile, maxSide)
        planeBitmap = loaded
        planeLoadFinished = true
    }

    // 2D 缩放与平移状态（切换图片或切回立体态时归零）
    var scale by remember(currentPath, activeStereo) { mutableFloatStateOf(MIN_PLANE_SCALE) }
    var panOffset by remember(currentPath, activeStereo) { mutableStateOf(Offset.Zero) }
    var viewportWidthPx by remember { mutableFloatStateOf(0f) }
    var viewportHeightPx by remember { mutableFloatStateOf(0f) }

    val applyPlaneScale: (Float) -> Unit = { targetScale ->
        val clamped = targetScale.coerceIn(MIN_PLANE_SCALE, MAX_PLANE_SCALE)
        scale = clamped
        val bmp = planeBitmap
        panOffset = if (bmp != null) {
            clampPlaneOffset(panOffset, clamped, viewportWidthPx, viewportHeightPx, bmp.width, bmp.height)
        } else {
            Offset.Zero
        }
    }

    val canPrev = resolvedList.size > 1 && currentIndex > 0
    val canNext = resolvedList.size > 1 && currentIndex < resolvedList.lastIndex
    val goPrev: () -> Unit = { if (canPrev) currentIndex-- }
    val goNext: () -> Unit = { if (canNext) currentIndex++ }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    val stagePalette = remember(palette, darkroomEnabled) {
        if (darkroomEnabled) WindowChromePalette.forPaperTheme(NoteTheme.DARK) else palette
    }
    val barPalette = palette.forAugmentBar()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                if (event.key == Key.Escape) {
                    return@onPreviewKeyEvent if (!isStandaloneWindow) {
                        onClose()
                        true
                    } else {
                        false
                    }
                }
                if (aiInputFocused) return@onPreviewKeyEvent false
                val hasMod = event.isCtrlPressed || event.isMetaPressed || event.isAltPressed
                when (event.key) {
                    Key.DirectionLeft -> if (!hasMod) {
                        if (canPrev) {
                            goPrev()
                            true
                        } else {
                            resolvedList.size > 1
                        }
                    } else false
                    Key.DirectionRight -> if (!hasMod) {
                        if (canNext) {
                            goNext()
                            true
                        } else {
                            resolvedList.size > 1
                        }
                    } else false
                    Key.Equals, Key.Plus, Key.NumPadAdd -> if (!activeStereo && !event.isAltPressed) {
                        applyPlaneScale(scale * 1.25f)
                        true
                    } else false
                    Key.Minus, Key.NumPadSubtract -> if (!activeStereo && !event.isAltPressed) {
                        applyPlaneScale(scale / 1.25f)
                        true
                    } else false
                    Key.Zero, Key.NumPad0 -> if (!activeStereo && !event.isAltPressed) {
                        applyPlaneScale(MIN_PLANE_SCALE)
                        true
                    } else false
                    Key.S -> if (!hasMod && isStereo) {
                        stereoMode = !stereoMode
                        true
                    } else false
                    Key.D -> if (!hasMod) {
                        onToggleDarkroom()
                        true
                    } else false
                    Key.O -> if (!hasMod && !isStandaloneWindow && onOpenStandalone != null) {
                        onOpenStandalone(currentPath, resolvedList)
                        true
                    } else false
                    else -> false
                }
            },
    ) {
        PhotoStageHeader(
            fileName = VaultPaths.fileName(currentPath),
            isStereo = isStereo,
            playlistSize = resolvedList.size,
            currentIndex = currentIndex,
            palette = stagePalette,
        )

        // 主视窗区：柔边态外层容器必须保持 Color.Transparent，底部预留空间避开骑跨胶囊
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, bottom = 44.dp)
                .background(Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            when {
                !fileExists -> {
                    StageStatusPlaceholder(
                        title = "图片不存在或已删除",
                        subtitle = currentPath,
                        palette = stagePalette,
                        darkroomEnabled = darkroomEnabled,
                    )
                }

                !inspectionReady -> {
                    StageStatusPlaceholder(
                        title = "正在载入…",
                        palette = stagePalette,
                        darkroomEnabled = darkroomEnabled,
                    )
                }

                activeStereo && stereoResult != null && stereoBitmap != null && !stereoComposeFailed -> {
                    val eyeAspect = ((stereoBitmap.width / 2f) / stereoBitmap.height.toFloat()).coerceAtLeast(0.1f)
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Transparent),
                        contentAlignment = Alignment.Center,
                    ) {
                        val containerAspect = if (maxHeight > 0.dp) maxWidth / maxHeight else 1f
                        val stereoSizeModifier = if (containerAspect > eyeAspect) {
                            Modifier.fillMaxHeight().aspectRatio(eyeAspect)
                        } else {
                            Modifier.fillMaxWidth().aspectRatio(eyeAspect)
                        }
                        StereoImage(
                            bitmap = stereoBitmap.asImageBitmap(),
                            textureLayout = TextureLayout.SideBySide,
                            deviceCrop = null,
                            modifier = stereoSizeModifier
                                .vibrantEffect(Vibrant.None)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {},
                                ),
                        )
                    }
                }

                activeStereo && !stereoComposeFailed -> {
                    // 后台首次合成立体帧期间：展示干净的单眼左眼柔过渡，绝不闪现暗色原图 SBS
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Transparent),
                        contentAlignment = Alignment.Center,
                    ) {
                        planeBitmap?.let { preview ->
                            Image(
                                bitmap = preview,
                                contentDescription = VaultPaths.fileName(currentPath),
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer { alpha = 0.72f },
                            )
                        }
                        StageLoadingBadge(
                            text = "正在合成空间立体视图…",
                            palette = stagePalette,
                            darkroomEnabled = darkroomEnabled,
                        )
                    }
                }

                else -> {
                    val latestPlaneBitmap by rememberUpdatedState(planeBitmap)
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(20.dp))
                            .clipToBounds()
                            .pointerInput(currentPath, activeStereo, isStandaloneWindow) {
                                if (activeStereo) return@pointerInput
                                detectTapGestures(
                                    onTap = { tapPos ->
                                        if (!isStandaloneWindow && scale <= MIN_PLANE_SCALE + 0.01f) {
                                            val bmp = latestPlaneBitmap
                                            if (bmp == null || isTapOutsideFittedImage(
                                                    tap = tapPos,
                                                    viewportW = size.width.toFloat(),
                                                    viewportH = size.height.toFloat(),
                                                    imgW = bmp.width,
                                                    imgH = bmp.height,
                                                )
                                            ) {
                                                onClose()
                                            }
                                        }
                                    },
                                    onDoubleTap = { tapPos ->
                                        val bmp = latestPlaneBitmap ?: return@detectTapGestures
                                        if (scale > 1.05f) {
                                            scale = MIN_PLANE_SCALE
                                            panOffset = Offset.Zero
                                        } else {
                                            val center = Offset(size.width / 2f, size.height / 2f)
                                            val fromCenter = tapPos - center
                                            val raw = -fromCenter * (DOUBLE_TAP_SCALE - 1f)
                                            scale = DOUBLE_TAP_SCALE
                                            panOffset = clampPlaneOffset(
                                                raw = raw,
                                                scale = DOUBLE_TAP_SCALE,
                                                viewportW = size.width.toFloat(),
                                                viewportH = size.height.toFloat(),
                                                imgW = bmp.width,
                                                imgH = bmp.height,
                                            )
                                        }
                                    },
                                )
                            }
                            .pointerInput(currentPath, activeStereo) {
                                if (activeStereo) return@pointerInput
                                detectTransformGestures { centroid, pan, zoom, _ ->
                                    val bmp = latestPlaneBitmap ?: return@detectTransformGestures
                                    val oldScale = scale
                                    val newScale = (oldScale * zoom).coerceIn(MIN_PLANE_SCALE, MAX_PLANE_SCALE)
                                    val factor = if (oldScale > 0f) newScale / oldScale else 1f
                                    val center = Offset(size.width / 2f, size.height / 2f)
                                    val fromCenter = centroid - center
                                    val raw = if (newScale <= 1.001f) {
                                        Offset.Zero
                                    } else {
                                        (panOffset - fromCenter) * factor + fromCenter + pan
                                    }
                                    scale = newScale
                                    panOffset = clampPlaneOffset(
                                        raw = raw,
                                        scale = newScale,
                                        viewportW = size.width.toFloat(),
                                        viewportH = size.height.toFloat(),
                                        imgW = bmp.width,
                                        imgH = bmp.height,
                                    )
                                }
                            }
                            .pointerInput(currentPath, activeStereo) {
                                if (activeStereo) return@pointerInput
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        if (event.type != PointerEventType.Scroll) continue
                                        if (latestPlaneBitmap == null) continue
                                        val change = event.changes.firstOrNull() ?: continue
                                        val dy = change.scrollDelta.y
                                        if (dy != 0f) {
                                            applyPlaneScale(scale * exp(-dy * 0.12f))
                                            change.consume()
                                        }
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        viewportWidthPx = constraints.maxWidth.toFloat()
                        viewportHeightPx = constraints.maxHeight.toFloat()
                        val bmp = planeBitmap
                        when {
                            bmp != null -> Image(
                                bitmap = bmp,
                                contentDescription = VaultPaths.fileName(currentPath),
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        scaleX = scale
                                        scaleY = scale
                                        translationX = panOffset.x
                                        translationY = panOffset.y
                                    },
                            )
                            planeLoadFinished -> StageStatusPlaceholder(
                                title = "无法读取图片",
                                subtitle = currentPath,
                                palette = stagePalette,
                                darkroomEnabled = darkroomEnabled,
                            )
                            else -> StageStatusPlaceholder(
                                title = "正在载入…",
                                palette = stagePalette,
                                darkroomEnabled = darkroomEnabled,
                            )
                        }
                    }
                }
            }

            if (resolvedList.size > 1) {
                PlaylistNavButton(
                    icon = FuanIcons.ChevronLeft,
                    label = "上一张",
                    enabled = canPrev,
                    palette = stagePalette,
                    darkroomEnabled = darkroomEnabled,
                    onClick = goPrev,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 4.dp),
                )
                PlaylistNavButton(
                    icon = FuanIcons.ChevronRight,
                    label = "下一张",
                    enabled = canNext,
                    palette = stagePalette,
                    darkroomEnabled = darkroomEnabled,
                    onClick = goNext,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 4.dp),
                )
            }
        }
    }

    PhotoStageBottomBar(
        windowWidth = windowWidth,
        isStereo = isStereo,
        stereoMode = activeStereo,
        scale = scale,
        isStandaloneWindow = isStandaloneWindow,
        aiOpen = aiOpen,
        darkroomEnabled = darkroomEnabled,
        barPalette = barPalette,
        onStereoModeChange = { stereoMode = it },
        onZoomOut = { applyPlaneScale(scale / 1.35f) },
        onResetZoom = { applyPlaneScale(MIN_PLANE_SCALE) },
        onZoomIn = { applyPlaneScale(scale * 1.35f) },
        onAskAi = onAskAi?.let { cb ->
            {
                if (aiOpen) {
                    cb(currentPath)
                } else {
                    CloudAiConsent.runWithConsent(context) { cb(currentPath) }
                }
            }
        },
        onOpenStandalone = if (!isStandaloneWindow && onOpenStandalone != null) {
            { onOpenStandalone(currentPath, resolvedList) }
        } else {
            null
        },
        onToggleDarkroom = onToggleDarkroom,
        onClose = onClose,
    )

    if (isStandaloneWindow) {
        CloudAiConsentOverlay()
    }
}

@Composable
private fun PhotoStageHeader(
    fileName: String,
    isStereo: Boolean,
    playlistSize: Int,
    currentIndex: Int,
    palette: WindowChromePalette,
) {
    val metaText = when {
        isStereo && playlistSize > 1 -> "空间照片 · ${currentIndex + 1} / $playlistSize"
        isStereo -> "空间照片"
        playlistSize > 1 -> "${currentIndex + 1} / $playlistSize"
        else -> null
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 28.dp, end = 28.dp, top = 20.dp, bottom = 6.dp)
            .then(if (palette.isPaper) Modifier.vibrantEffect(Vibrant.None) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = fileName,
            style = PicoTheme.typography.titleMedium,
            color = palette.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (metaText != null) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(palette.controlFill, CircleShape)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    text = metaText,
                    style = PicoTheme.typography.labelMedium,
                    color = palette.secondary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun PhotoStageBottomBar(
    windowWidth: Dp,
    isStereo: Boolean,
    stereoMode: Boolean,
    scale: Float,
    isStandaloneWindow: Boolean,
    aiOpen: Boolean,
    darkroomEnabled: Boolean,
    barPalette: WindowChromePalette,
    onStereoModeChange: (Boolean) -> Unit,
    onZoomOut: () -> Unit,
    onResetZoom: () -> Unit,
    onZoomIn: () -> Unit,
    onAskAi: (() -> Unit)?,
    onOpenStandalone: (() -> Unit)?,
    onToggleDarkroom: () -> Unit,
    onClose: () -> Unit,
) {
    val layout = PhotoToolbarMetrics.layoutFor(
        windowWidth = windowWidth,
        isStereo = isStereo,
        stereoMode = stereoMode,
        isStandaloneWindow = isStandaloneWindow,
        hasAskAi = onAskAi != null,
        hasStandalone = onOpenStandalone != null,
        hasDarkroom = true,
    )
    val showZoom = (!isStereo || !stereoMode) && layout.showZoomStepper
    val hasIsland1 = isStereo || showZoom

    FloatingToolbarAugment {
        Row(
            horizontalArrangement = Arrangement.spacedBy(FloatingToolbarTokens.IslandGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (hasIsland1) {
                FloatingToolbarIsland(barPalette) {
                    if (isStereo) {
                        val regular = SegmentControlDefaults.Regular
                        val segColors = if (barPalette.isPaper) {
                            SegmentControlDefaults.colors(
                                itemBackgroundColor = Color.Transparent,
                                itemContentColor = barPalette.segmentUnselectedText,
                                selectedItemBackgroundColor = barPalette.segmentSelectedFill,
                                selectedItemContentColor = barPalette.segmentSelectedText,
                            )
                        } else {
                            SegmentControlDefaults.colors()
                        }
                        val segTrack = if (barPalette.isPaper) {
                            barPalette.segmentTrack
                        } else {
                            SegmentControlDefaults.backgroundColor
                        }
                        SegmentControl(
                            modifier = Modifier
                                .width(layout.segmentWidth)
                                .height(FloatingToolbarTokens.ActionHeight),
                            backgroundColor = segTrack,
                            cornerRadius = regular.containerCornerRadius(),
                        ) {
                            SegmentItem(
                                selected = stereoMode,
                                onClick = { onStereoModeChange(true) },
                                textStyle = regular.textStyle(),
                                colors = segColors,
                                contentPadding = regular.itemContentPadding(),
                                modifier = Modifier.semantics { contentDescription = "立体模式" },
                                title = {
                                    Text(
                                        "立体",
                                        maxLines = 1,
                                        color = if (barPalette.isPaper) {
                                            if (stereoMode) barPalette.segmentSelectedText else barPalette.segmentUnselectedText
                                        } else {
                                            Color.Unspecified
                                        },
                                    )
                                },
                            )
                            SegmentItem(
                                selected = !stereoMode,
                                onClick = { onStereoModeChange(false) },
                                textStyle = regular.textStyle(),
                                colors = segColors,
                                contentPadding = regular.itemContentPadding(),
                                modifier = Modifier.semantics { contentDescription = "平面模式" },
                                title = {
                                    Text(
                                        "平面",
                                        maxLines = 1,
                                        color = if (barPalette.isPaper) {
                                            if (!stereoMode) barPalette.segmentSelectedText else barPalette.segmentUnselectedText
                                        } else {
                                            Color.Unspecified
                                        },
                                    )
                                },
                            )
                        }
                    }

                    if (isStereo && showZoom) {
                        VerticalDivider(
                            modifier = Modifier
                                .height(24.dp)
                                .padding(horizontal = 4.dp),
                            color = barPalette.divider,
                        )
                    }

                    if (showZoom) {
                        val canZoomOut = scale > MIN_PLANE_SCALE + 0.01f
                        val canZoomIn = scale < MAX_PLANE_SCALE - 0.01f
                        IconButton(
                            onClick = onZoomOut,
                            enabled = canZoomOut,
                            size = IconButtonDefaults.iconButtonSize(FloatingToolbarTokens.ActionHeight),
                            shape = CircleShape,
                            colors = IconButtonDefaults.iconButtonColors(
                                containerColor = Color.Transparent,
                                contentColor = if (canZoomOut) barPalette.primary else barPalette.disabled,
                            ),
                            modifier = Modifier.semantics { contentDescription = "缩小" },
                        ) {
                            Icon(
                                PicoIcons.Outlined.Minus,
                                contentDescription = null,
                                modifier = Modifier.size(FloatingToolbarTokens.IconSize),
                                tint = if (canZoomOut) barPalette.primary else barPalette.disabled,
                            )
                        }
                        if (layout.showZoomPercentButton) {
                            Button(
                                onClick = onResetZoom,
                                size = ButtonDefaults.Regular,
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color.Transparent,
                                    contentColor = barPalette.primary,
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp),
                                modifier = Modifier.semantics { contentDescription = "重置缩放" },
                            ) {
                                Text("${(scale * 100).roundToInt()}%", maxLines = 1, color = barPalette.primary)
                            }
                        }
                        IconButton(
                            onClick = onZoomIn,
                            enabled = canZoomIn,
                            size = IconButtonDefaults.iconButtonSize(FloatingToolbarTokens.ActionHeight),
                            shape = CircleShape,
                            colors = IconButtonDefaults.iconButtonColors(
                                containerColor = Color.Transparent,
                                contentColor = if (canZoomIn) barPalette.primary else barPalette.disabled,
                            ),
                            modifier = Modifier.semantics { contentDescription = "放大" },
                        ) {
                            Icon(
                                PicoIcons.Outlined.Plus,
                                contentDescription = null,
                                modifier = Modifier.size(FloatingToolbarTokens.IconSize),
                                tint = if (canZoomIn) barPalette.primary else barPalette.disabled,
                            )
                        }
                    }
                }
            }

            FloatingToolbarIsland(barPalette) {
                if (onAskAi != null) {
                    val aiColors = ToggleButtonDefaults.toggleButtonColors(
                        checkedContainerColor = barPalette.activePillFill,
                        checkedContentColor = barPalette.activePillContent,
                        uncheckedContainerColor = Color.Transparent,
                        uncheckedContentColor = barPalette.primary,
                    )
                    if (layout.showActionLabels) {
                        ToggleButton(
                            checked = aiOpen,
                            onCheckedChange = { onAskAi() },
                            // 绕过 ToggleButtonDefaults.Regular 误指向 Min 的已知 SDK 问题
                            size = ButtonDefaults.Regular,
                            shape = CircleShape,
                            colors = aiColors,
                            contentPadding = PaddingValues(horizontal = FloatingToolbarTokens.LabelHorizontalPadding),
                            modifier = Modifier.semantics { contentDescription = "AI 读图" },
                        ) {
                            Icon(
                                FuanIcons.Sparkles,
                                contentDescription = null,
                                modifier = Modifier.size(FloatingToolbarTokens.LabelIconSize),
                            )
                            Spacer(Modifier.width(FloatingToolbarTokens.LabelIconGap))
                            Text("AI 读图", maxLines = 1)
                        }
                    } else {
                        ToggleIconButton(
                            checked = aiOpen,
                            onCheckedChange = { onAskAi() },
                            size = ToggleIconButtonDefaults.toggleIconButtonSize(FloatingToolbarTokens.ActionHeight),
                            shape = CircleShape,
                            colors = aiColors,
                            modifier = Modifier.semantics { contentDescription = "AI 读图" },
                        ) {
                            Icon(
                                FuanIcons.Sparkles,
                                contentDescription = null,
                                modifier = Modifier.size(FloatingToolbarTokens.IconSize),
                            )
                        }
                    }
                }

                if (!isStandaloneWindow && onOpenStandalone != null && layout.showStandaloneButton) {
                    if (layout.showActionLabels) {
                        Button(
                            onClick = onOpenStandalone,
                            size = ButtonDefaults.Regular,
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.Transparent,
                                contentColor = barPalette.primary,
                            ),
                            contentPadding = PaddingValues(horizontal = FloatingToolbarTokens.LabelHorizontalPadding),
                            modifier = Modifier.semantics { contentDescription = "在独立窗口打开" },
                        ) {
                            Icon(
                                FuanIcons.NewWindow,
                                contentDescription = null,
                                modifier = Modifier.size(FloatingToolbarTokens.LabelIconSize),
                                tint = barPalette.primary,
                            )
                            Spacer(Modifier.width(FloatingToolbarTokens.LabelIconGap))
                            Text("独立窗口", maxLines = 1, color = barPalette.primary)
                        }
                    } else {
                        IconButton(
                            onClick = onOpenStandalone,
                            size = IconButtonDefaults.iconButtonSize(FloatingToolbarTokens.ActionHeight),
                            shape = CircleShape,
                            colors = IconButtonDefaults.iconButtonColors(
                                containerColor = Color.Transparent,
                                contentColor = barPalette.primary,
                            ),
                            modifier = Modifier.semantics { contentDescription = "在独立窗口打开" },
                        ) {
                            Icon(
                                FuanIcons.NewWindow,
                                contentDescription = null,
                                modifier = Modifier.size(FloatingToolbarTokens.IconSize),
                                tint = barPalette.primary,
                            )
                        }
                    }
                }

                val darkroomColors = ToggleButtonDefaults.toggleButtonColors(
                    checkedContainerColor = barPalette.activePillFill,
                    checkedContentColor = barPalette.activePillContent,
                    uncheckedContainerColor = Color.Transparent,
                    uncheckedContentColor = barPalette.primary,
                )
                val darkroomDesc = if (darkroomEnabled) "关闭暗室聚焦" else "开启暗室聚焦"
                if (layout.showActionLabels) {
                    ToggleButton(
                        checked = darkroomEnabled,
                        onCheckedChange = { onToggleDarkroom() },
                        size = ButtonDefaults.Regular,
                        shape = CircleShape,
                        colors = darkroomColors,
                        contentPadding = PaddingValues(horizontal = FloatingToolbarTokens.LabelHorizontalPadding),
                        modifier = Modifier.semantics { contentDescription = darkroomDesc },
                    ) {
                        Icon(
                            PicoIcons.Filled.PlayerContrastRatio,
                            contentDescription = null,
                            modifier = Modifier.size(FloatingToolbarTokens.LabelIconSize),
                        )
                        Spacer(Modifier.width(FloatingToolbarTokens.LabelIconGap))
                        Text("暗室", maxLines = 1)
                    }
                } else {
                    ToggleIconButton(
                        checked = darkroomEnabled,
                        onCheckedChange = { onToggleDarkroom() },
                        size = ToggleIconButtonDefaults.toggleIconButtonSize(FloatingToolbarTokens.ActionHeight),
                        shape = CircleShape,
                        colors = darkroomColors,
                        modifier = Modifier.semantics { contentDescription = darkroomDesc },
                    ) {
                        Icon(
                            PicoIcons.Filled.PlayerContrastRatio,
                            contentDescription = null,
                            modifier = Modifier.size(FloatingToolbarTokens.IconSize),
                        )
                    }
                }
            }

            if (!isStandaloneWindow) {
                FloatingToolbarIsland(barPalette) {
                    IconButton(
                        onClick = onClose,
                        size = IconButtonDefaults.iconButtonSize(FloatingToolbarTokens.ActionHeight),
                        shape = CircleShape,
                        colors = IconButtonDefaults.iconButtonColors(
                            containerColor = Color.Transparent,
                            contentColor = barPalette.primary,
                        ),
                        modifier = Modifier.semantics { contentDescription = "关闭灯箱" },
                    ) {
                        Icon(
                            FuanIcons.Close,
                            contentDescription = null,
                            modifier = Modifier.size(FloatingToolbarTokens.IconSize),
                            tint = barPalette.primary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistNavButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    palette: WindowChromePalette,
    darkroomEnabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val surface = when {
        darkroomEnabled -> Modifier
            .clip(CircleShape)
            .background(palette.popupSurface ?: palette.controlFill, CircleShape)
            .border(1.dp, palette.popupBorder, CircleShape)
            .vibrantEffect(Vibrant.None)
        palette.isPaper -> Modifier
            .clip(CircleShape)
            .background(palette.barSurface ?: palette.controlFill, CircleShape)
            .border(1.dp, palette.barBorder, CircleShape)
            .vibrantEffect(Vibrant.None)
        else -> Modifier
            .clip(CircleShape)
            .background(Color.Transparent, CircleShape)
            .backgroundMaterial(style = Material.Thick)
    }
    val fg = if (enabled) palette.primary else palette.disabled
    CompositionLocalProvider(LocalDisableAlpha provides 1f) {
        Box(modifier = modifier.size(48.dp).then(surface), contentAlignment = Alignment.Center) {
            IconButton(
                onClick = onClick,
                enabled = enabled,
                size = IconButtonDefaults.iconButtonSize(48.dp),
                shape = CircleShape,
                colors = IconButtonDefaults.iconButtonColors(
                    containerColor = Color.Transparent,
                    contentColor = fg,
                ),
                modifier = Modifier.semantics { contentDescription = label },
            ) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = fg)
            }
        }
    }
}

@Composable
private fun StageLoadingBadge(
    text: String,
    palette: WindowChromePalette,
    darkroomEnabled: Boolean,
) {
    val surface = stageSurfaceModifier(palette, darkroomEnabled, CircleShape)
    Box(
        modifier = Modifier
            .then(surface)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(text, style = PicoTheme.typography.bodySmall, color = palette.primary)
    }
}

@Composable
private fun StageStatusPlaceholder(
    title: String,
    subtitle: String? = null,
    palette: WindowChromePalette,
    darkroomEnabled: Boolean,
) {
    val shape = RoundedCornerShape(18.dp)
    val surface = stageSurfaceModifier(palette, darkroomEnabled, shape)
    Column(
        modifier = Modifier
            .then(surface)
            .padding(horizontal = 24.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(title, style = PicoTheme.typography.titleSmall, color = palette.primary)
        if (!subtitle.isNullOrEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                subtitle,
                style = PicoTheme.typography.bodySmall,
                color = palette.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun stageSurfaceModifier(
    palette: WindowChromePalette,
    darkroomEnabled: Boolean,
    shape: androidx.compose.ui.graphics.Shape,
): Modifier = when {
    darkroomEnabled -> Modifier
        .clip(shape)
        .background(palette.popupSurface ?: palette.controlFill, shape)
        .border(1.dp, palette.popupBorder, shape)
        .vibrantEffect(Vibrant.None)
    palette.isPaper -> Modifier
        .clip(shape)
        .background(palette.popupSurface ?: palette.cardFill, shape)
        .border(1.dp, palette.popupBorder, shape)
        .vibrantEffect(Vibrant.None)
    else -> Modifier
        .clip(shape)
        .background(Color.Transparent, shape)
        .backgroundMaterial(style = Material.Thick)
}

private fun fittedImageSize(
    viewportW: Float,
    viewportH: Float,
    imgW: Int,
    imgH: Int,
): Pair<Float, Float> {
    if (viewportW <= 0f || viewportH <= 0f || imgW <= 0 || imgH <= 0) return 0f to 0f
    val imgAspect = imgW.toFloat() / imgH.toFloat()
    val viewAspect = viewportW / viewportH
    return if (viewAspect > imgAspect) {
        val fitH = viewportH
        fitH * imgAspect to fitH
    } else {
        val fitW = viewportW
        fitW to fitW / imgAspect
    }
}

private fun isTapOutsideFittedImage(
    tap: Offset,
    viewportW: Float,
    viewportH: Float,
    imgW: Int,
    imgH: Int,
): Boolean {
    val (fitW, fitH) = fittedImageSize(viewportW, viewportH, imgW, imgH)
    if (fitW <= 0f || fitH <= 0f) return true
    val left = (viewportW - fitW) / 2f
    val right = (viewportW + fitW) / 2f
    val top = (viewportH - fitH) / 2f
    val bottom = (viewportH + fitH) / 2f
    return tap.x < left || tap.x > right || tap.y < top || tap.y > bottom
}

private fun clampPlaneOffset(
    raw: Offset,
    scale: Float,
    viewportW: Float,
    viewportH: Float,
    imgW: Int,
    imgH: Int,
): Offset {
    if (scale <= MIN_PLANE_SCALE + 0.001f) return Offset.Zero
    val (fitW, fitH) = fittedImageSize(viewportW, viewportH, imgW, imgH)
    if (fitW <= 0f || fitH <= 0f) return Offset.Zero
    val maxDx = ((fitW * scale - viewportW) / 2f).coerceAtLeast(0f)
    val maxDy = ((fitH * scale - viewportH) / 2f).coerceAtLeast(0f)
    return Offset(
        x = raw.x.coerceIn(-maxDx, maxDx),
        y = raw.y.coerceIn(-maxDy, maxDy),
    )
}
