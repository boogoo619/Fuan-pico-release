package com.fuan.notes.ui.canvas

import android.content.Context
import android.util.Log
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.fuan.notes.app.Fuan
import com.fuan.notes.core.canvas.CanvasContrast
import com.fuan.notes.core.canvas.CanvasCurve
import com.fuan.notes.core.canvas.CanvasDrawTool
import com.fuan.notes.core.canvas.CanvasGeometry
import com.fuan.notes.core.canvas.CanvasItemKind
import com.fuan.notes.core.canvas.CanvasNode
import com.fuan.notes.core.canvas.CanvasPoint
import com.fuan.notes.core.canvas.CanvasRect
import com.fuan.notes.core.canvas.CanvasSide
import com.fuan.notes.core.canvas.CanvasSize
import com.fuan.notes.core.canvas.CanvasTone
import com.fuan.notes.core.canvas.CanvasUse
import com.fuan.notes.core.canvas.LiveStrokeFilter
import com.fuan.notes.core.canvas.StrokeDrawing
import com.fuan.notes.core.canvas.TabletopEdits
import com.fuan.notes.core.canvas.TabletopMath
import com.fuan.notes.core.canvas.TabletopStroke
import com.fuan.notes.core.canvas.TabletopStrokeKind
import com.fuan.notes.core.canvas.tabletopModelDisplayName
import com.fuan.notes.core.canvas.tabletopStrokes
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.ui.common.FuanIcons
import com.fuan.notes.ui.common.FuanMotion
import com.fuan.notes.ui.common.onSecondaryClick
import com.fuan.notes.ui.common.rememberReduceMotion
import com.fuan.notes.ui.note.WindowChromePalette
import com.fuan.notes.ui.page.PageState
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.Article
import com.pico.spatial.ui.design.icons.outlined.Cube
import com.pico.spatial.ui.design.icons.outlined.ExclamationMark
import com.pico.spatial.ui.design.icons.outlined.Text as TextIcon
import com.pico.spatial.ui.foundation.gesture.SpatialScaleValue
import com.pico.spatial.ui.foundation.gesture.detectSpatialScaleGesture
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.layout.zOffset
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.vibrantEffect
import com.pico.spatial.ui.graphics.SpatialHoverStyle
import com.pico.spatial.ui.platform.Material
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.CancellationException

// 画布页与画布面（AVP `CanvasPage.swift`、`CanvasSurface.swift`）。
// 分层：底色 → 点阵 → 空白处手势 → 内容层（分组框、连线、对象、选中装饰）→ 操作胶囊。
// 平移缩放进行中，内容层只套一层 graphicsLayer 变换，不重排；松手才把相机写回。

/** 标签里的画布页：加载中、文件损坏、画布本身三种情况。底栏（[CanvasToolbar]）由外壳挂。 */
@Composable
fun CanvasPage(page: PageState, palette: WindowChromePalette? = null) {
    val state = page.canvas
    val error = page.canvasError
    when {
        error != null -> CanvasMessage(error, page.currentPath.orEmpty(), palette)
        state == null -> CanvasMessage("正在打开画布…", null, palette)
        else -> key(state) { CanvasScreen(state, palette) }
    }
}

@Composable
private fun CanvasMessage(text: String, detail: String?, palette: WindowChromePalette? = null) {
    Column(
        Modifier.fillMaxSize().padding(40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (detail != null) {
            Icon(
                PicoIcons.Outlined.ExclamationMark,
                contentDescription = null,
                modifier = Modifier.size(40.dp),
                tint = palette?.tertiary ?: PicoTheme.colorScheme.labelTertiary,
            )
            Spacer(Modifier.height(12.dp))
        }
        Text(text, color = palette?.secondary ?: PicoTheme.colorScheme.labelSecondary)
        if (!detail.isNullOrEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(detail, style = PicoTheme.typography.bodySmall, color = palette?.tertiary ?: PicoTheme.colorScheme.labelTertiary)
        }
    }
}

@Composable
private fun CanvasScreen(state: CanvasState, palette: WindowChromePalette? = null) {
    val context = LocalContext.current
    val focus = remember { FocusRequester() }
    val window = LocalWindowInfo.current
    val keyboard = state.keyboardInput
    state.measurer = rememberTextMeasurer()
    state.density = LocalDensity.current
    state.focusCanvas = { runCatching { focus.requestFocus() } }
    Box(
        Modifier
            .fillMaxSize()
            // 按键修饰符要在焦点目标外层，子级（编辑中的文字框）有焦点时也先经过这里
            .onPreviewKeyEvent { event ->
                keyboard.handleKey(
                    state = state,
                    key = event.key,
                    type = event.type,
                    windowFocused = window.isWindowFocused,
                    repeatCount = event.nativeKeyEvent.repeatCount,
                    ctrlOrMeta = event.isCtrlPressed || event.isMetaPressed,
                    shift = event.isShiftPressed,
                    paste = { state.pasteFromClipboard(context) },
                )
            }
            .focusRequester(focus)
            .onFocusChanged { keyboard.setCanvasFocused(it.isFocused) }
            .focusable(),
    ) {
        CanvasSurface(state)
        val isEmpty = state.doc.visibleNodes.isEmpty() &&
            state.doc.tabletopStrokes.isEmpty() &&
            state.draftStroke == null &&
            state.editingId == null &&
            !state.isDrawing
        EmptyCanvas(state, visible = isEmpty, palette = palette)
        TabletopEntryPill(
            state = state,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 18.dp, end = 18.dp),
        )
    }
    CanvasDialogs(state)
    // 画布里的 AI：页面显示期间一个；切走、关标签时中断（已经生效的改动保留，撤销仍可用）
    DisposableEffect(state) {
        val c = CanvasAiController(state, context)
        state.ai = c
        onDispose {
            state.hideCanvas()
            c.dispose()
            if (state.ai === c) state.ai = null
        }
    }
    state.ai?.let { ai ->
        CanvasAiAutomation(state, ai)
    }
    // 进入画布时拿到键盘焦点：Ctrl+Z / Ctrl+Shift+Z / Ctrl+V 才能直接用
    LaunchedEffect(state) { runCatching { focus.requestFocus() } }
    LaunchedEffect(state, window) {
        snapshotFlow { window.isWindowFocused }.collect { if (!it) keyboard.clearPressedKeys() }
    }
    // 同一份文档可能还在另一扇窗打开，那里删除对象时也要更新此处的选区。
    LaunchedEffect(state) { snapshotFlow { state.doc }.collect { state.dropStaleSelection() } }
}

/** 垂直白板右上角「桌面沙盘」入口胶囊：与底层手势/底栏度量完全隔离。 */
@Composable
private fun TabletopEntryPill(state: CanvasState, modifier: Modifier = Modifier) {
    val navigator = LocalSpatialNavigator.current
    val path = state.document.path
    val palette = WindowChromePalette.of(state.theme.toNoteTheme())
    val shape = CircleShape
    val surface = palette.barSurface
    val pillModifier = if (surface != null) {
        Modifier
            .clip(shape)
            .background(surface, shape)
            .border(1.dp, palette.barBorder, shape)
            .vibrantEffect(Vibrant.None)
    } else {
        Modifier
            .clip(shape)
            .background(Color.Transparent, shape)
            .backgroundMaterial(style = Material.Thick)
    }
    Box(modifier.zOffset { 6.dp.toPx() }.then(pillModifier)) {
        Button(
            onClick = {
                state.repo.flushAll()
                Fuan.openTabletopWindow(navigator, path)
            },
            size = ButtonDefaults.Regular,
            shape = shape,
            colors = ButtonDefaults.buttonColors(
                containerColor = Color.Transparent,
                contentColor = palette.primary,
            ),
            leadingIcon = { Icon(PicoIcons.Outlined.Cube, contentDescription = null, modifier = Modifier.size(18.dp), tint = palette.primary) },
            modifier = Modifier.semantics { contentDescription = "桌面沙盘" },
        ) {
            Text("桌面沙盘", color = palette.primary, maxLines = 1)
        }
    }
}

/** 空画布：视图中心前浮主题卡片，展示图标徽章、提示与三个快速按钮（文本、便签、加入笔记）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyCanvas(
    state: CanvasState,
    visible: Boolean,
    palette: WindowChromePalette?,
) {
    val resolvedPalette = palette ?: WindowChromePalette.of(state.theme.toNoteTheme())
    val reduceMotion = rememberReduceMotion()
    val shape = RoundedCornerShape(28.dp)
    val enter = if (reduceMotion) {
        fadeIn(FuanMotion.standardFadeSpec(FuanMotion.DurationReducedFade))
    } else {
        fadeIn(FuanMotion.enterFadeSpec()) + scaleIn(
            animationSpec = FuanMotion.enterFadeSpec(),
            initialScale = FuanMotion.SubtleScale,
        )
    }
    val exit = if (reduceMotion) {
        fadeOut(FuanMotion.standardFadeSpec(FuanMotion.DurationReducedFade))
    } else {
        fadeOut(FuanMotion.exitFadeSpec()) + scaleOut(
            animationSpec = FuanMotion.exitFadeSpec(),
            targetScale = FuanMotion.SubtleScale,
        )
    }
    val surface = resolvedPalette.popupSurface?.let { bg ->
        val shadowElevation = if (resolvedPalette.isDark) 18.dp else 14.dp
        val ambientColor = Color.Black.copy(alpha = if (resolvedPalette.isDark) 0.45f else 0.14f)
        val spotColor = Color.Black.copy(alpha = if (resolvedPalette.isDark) 0.55f else 0.18f)
        Modifier
            .shadow(
                elevation = shadowElevation,
                shape = shape,
                clip = false,
                ambientColor = ambientColor,
                spotColor = spotColor,
            )
            .clip(shape)
            .background(bg, shape)
            .border(1.dp, resolvedPalette.popupBorder, shape)
            .vibrantEffect(Vibrant.None)
    } ?: Modifier
        .clip(shape)
        .background(Color.Transparent, shape)
        .backgroundMaterial(style = Material.Thick)

    val buttonColors = ButtonDefaults.buttonColors(
        containerColor = resolvedPalette.controlFill,
        contentColor = resolvedPalette.primary,
    )

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AnimatedVisibility(
            visible = visible,
            enter = enter,
            exit = exit,
            label = "emptyCanvasCard",
        ) {
            // 外侧留白确保纸张主题投影不被 zOffset SpaceRenderNode 边界裁切，且仅卡片区前浮不遮挡画布手势
            Box(
                Modifier
                    .padding(16.dp)
                    .zOffset { 20.dp.toPx() },
            ) {
                Column(
                    Modifier
                        .widthIn(max = 460.dp)
                        .then(surface)
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                    event.changes.forEach { if (!it.isConsumed) it.consume() }
                                }
                            }
                        }
                        .padding(horizontal = 32.dp, vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(resolvedPalette.controlFill, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            FuanIcons.CanvasGrid,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                            tint = resolvedPalette.primary,
                        )
                    }
                    Text(
                        "画布是空的",
                        style = PicoTheme.typography.headlineSmall,
                        color = resolvedPalette.primary,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        "新建便签、文本，或者把仓库里的笔记加进来。",
                        style = PicoTheme.typography.bodyMedium,
                        color = resolvedPalette.secondary,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                    ) {
                        Button(
                            onClick = { state.addText(CanvasItemKind.LABEL) },
                            size = ButtonDefaults.Regular,
                            colors = buttonColors,
                            leadingIcon = { Icon(PicoIcons.Outlined.TextIcon, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            modifier = Modifier.semantics { contentDescription = "新建文本" },
                        ) { Text("文本", maxLines = 1) }
                        Button(
                            onClick = { state.addText(CanvasItemKind.STICKY) },
                            size = ButtonDefaults.Regular,
                            colors = buttonColors,
                            leadingIcon = { Icon(FuanIcons.Sticky, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            modifier = Modifier.semantics { contentDescription = "新建便签" },
                        ) { Text("便签", maxLines = 1) }
                        Button(
                            onClick = { state.panel = CanvasPanel.NOTE },
                            size = ButtonDefaults.Regular,
                            colors = buttonColors,
                            leadingIcon = { Icon(PicoIcons.Outlined.Article, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            modifier = Modifier.semantics { contentDescription = "加入笔记" },
                        ) { Text("加入笔记", maxLines = 1) }
                    }
                }
            }
        }
    }
}

@Composable
private fun CanvasSurface(state: CanvasState) {
    val density = LocalDensity.current
    val context = LocalContext.current
    val accent = PicoTheme.colorScheme.interaction
    val spatialScale = remember(state) { CanvasSpatialScale() }
    val window = LocalWindowInfo.current
    val keyboard = state.keyboardInput
    Box(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { state.sizeChanged(CanvasSize(it.width / density.density.toDouble(), it.height / density.density.toDouble())) }
            .pointerInput(keyboard, window) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val modifiers = currentEvent.keyboardModifiers
                    keyboard.pointerDown(modifiers.isShiftPressed || modifiers.isCtrlPressed, window.isWindowFocused)
                }
            }
            .pointerInput(state) { wheelZoom(state) }
            .pointerInput(state) { middleMousePan(state) }
            // Initial 阶段依次读取 PICO 的缩放数据、处理整个画布的多指事件，然后才分发给对象和背景。
            .pointerInput(spatialScale, context) {
                try {
                    InitialPassPointerInput(this).detectSpatialScaleGesture(context) { spatialScale.update = it }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    Log.w("CanvasSurface", "PICO spatial scale failed; using Compose pointer positions", failure)
                }
            }
            .pointerInput(spatialScale) { pinchZoom(state, spatialScale) },
    ) {
        // 画布内容不套 PICO 的 vibrant 混色，彩色便签、连线保留原色
        Box(Modifier.fillMaxSize().vibrantEffect(Vibrant.None)) {
            val canvasBg = CanvasPalette.background(state.theme)
            if (canvasBg.alpha > 0f) Box(Modifier.fillMaxSize().background(canvasBg))
            if (state.repo.settings.canvasDotGrid) DotGrid(state)
            Box(
                Modifier
                    .fillMaxSize()
                    .semantics {
                        contentDescription = "画布空白处"
                        onClick(label = "取消选中") {
                            state.tapBackground(null, keyboard.extendsSemanticSelection(window.isWindowFocused))
                            true
                        }
                    }
                    .pointerInput(state) { backgroundGestures(state) },
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val w = state.viewSize.w
                        val h = state.viewSize.h
                        val s = state.liveScale.toFloat()
                        scaleX = s
                        scaleY = s
                        if (w > 0 && h > 0) transformOrigin = TransformOrigin((state.liveAnchor.x / w).toFloat(), (state.liveAnchor.y / h).toFloat())
                        translationX = (state.liveOffset.x * density.density).toFloat()
                        translationY = (state.liveOffset.y * density.density).toFloat()
                    },
            ) {
                ContentLayer(state, accent)
            }
            if (state.isDrawing && !state.locked) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(state) { drawGestures(state) },
                )
            } else if (state.keyboardInput.isSpacePanning) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(state) { panOnlyGestures(state) },
                )
            }
            val mStart = state.marqueeStart
            val mCur = state.marqueeCurrent
            if (mStart != null && mCur != null) {
                val leftDp = minOf(mStart.x, mCur.x).dp
                val topDp = minOf(mStart.y, mCur.y).dp
                val wDp = kotlin.math.abs(mCur.x - mStart.x).dp
                val hDp = kotlin.math.abs(mCur.y - mStart.y).dp
                Box(
                    Modifier
                        .offset(x = leftDp, y = topDp)
                        .size(wDp, hDp)
                        .background(accent.copy(alpha = 0.14f))
                        .border(1.5.dp, accent.copy(alpha = 0.85f)),
                )
            }
        }
        if (!state.gesturing && state.dragIds.isEmpty() && state.resizingId == null && state.linkDrag == null && !state.locked && !state.isDrawing) {
            CanvasCapsules(state)
        }
    }
}

// —— 手势 ——

private class CanvasSpatialScale {
    var update: SpatialScaleValue? = null
}

/** SDK 默认在 Main 阶段读事件，画布让它在子层的拖动和点按之前看到相同的数据。 */
@Suppress("ILLEGAL_RESTRICTED_SUSPENDING_FUNCTION_CALL") // 所有挂起调用仍在原 Compose 事件协程内，只改读取阶段。
private class InitialPassPointerInput(private val scope: PointerInputScope) : PointerInputScope by scope {
    override suspend fun <R> awaitPointerEventScope(block: suspend AwaitPointerEventScope.() -> R): R =
        scope.awaitPointerEventScope {
            val original = this
            val early = object : AwaitPointerEventScope by original {
                override suspend fun awaitPointerEvent(pass: PointerEventPass) =
                    original.awaitPointerEvent(if (pass == PointerEventPass.Main) PointerEventPass.Initial else pass)
            }
            early.block()
        }
}

/** 两指可落在不同子层。缩放与双指同步平移期间独占整组指针，直到全部松开。 */
private suspend fun PointerInputScope.pinchZoom(state: CanvasState, spatialScale: CanvasSpatialScale) {
    var pinching = false
    var anchorSet = false
    try {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val spatial = spatialScale.update
                spatialScale.update = null
                if (event.type == PointerEventType.Scroll) continue
                val pressed = event.changes.count { it.pressed }
                if (!pinching && pressed >= 2) {
                    pinching = true
                    state.cancelSinglePointerGesture()
                }
                if (!pinching) continue

                if (pressed >= 2) {
                    val spaceUpdate = spatial?.takeIf { it.scaleValue.isFinite() && it.scaleValue > 0f }
                    val zoom = spaceUpdate?.scaleValue ?: event.calculateZoom()
                    if (zoom.isFinite() && zoom > 0f && zoom != 1f) {
                        if (!anchorSet) {
                            state.liveAnchor = if (spaceUpdate != null) {
                                CanvasPoint(spaceUpdate.centroid.x * state.viewSize.w, spaceUpdate.centroid.y * state.viewSize.h)
                            } else {
                                val center = event.calculateCentroid(useCurrent = false)
                                CanvasPoint(center.x.toDp().value.toDouble(), center.y.toDp().value.toDouble())
                            }
                            anchorSet = true
                        }
                        state.scalePreview(zoom.toDouble())
                    }
                    val pan = event.calculatePan()
                    if (pan != Offset.Zero && pan.x.isFinite() && pan.y.isFinite()) {
                        state.panPreview(CanvasPoint(pan.x.toDp().value.toDouble(), pan.y.toDp().value.toDouble()))
                    }
                }
                event.changes.forEach { if (it.pressed || it.previousPressed) it.consume() }
                if (pressed == 0) {
                    if (anchorSet || state.liveOffset != CanvasPoint.ZERO) state.commitLive()
                    pinching = false
                    anchorSet = false
                }
            }
        }
    } finally {
        if (pinching) {
            state.liveScale = 1.0
            state.liveOffset = CanvasPoint.ZERO
        }
    }
}

/** 2D 绘制与擦除模式下的顶层单指手势捕获。 */
private suspend fun PointerInputScope.drawGestures(state: CanvasState) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = true)
        if (state.locked || !state.isDrawing || state.gesturing) return@awaitEachGesture
        state.panel = null
        state.menuFor = null

        if (state.drawPanMode || state.keyboardInput.isSpacePanning) {
            down.consume()
            var last = down.position
            var moved = false
            while (true) {
                val event = awaitPointerEvent()
                if (event.changes.count { it.pressed } >= 2 || state.locked || !state.isDrawing) break
                val active = event.changes.firstOrNull { it.id == down.id && it.pressed }
                    ?: event.changes.firstOrNull { it.pressed }
                    ?: break
                val delta = active.position - last
                last = active.position
                if (delta != Offset.Zero) {
                    moved = true
                    state.panPreview(CanvasPoint(delta.x.toDp().value.toDouble(), delta.y.toDp().value.toDouble()))
                }
                active.consume()
            }
            if (moved) state.commitLive()
            return@awaitEachGesture
        }

        fun toCanvas(pos: Offset): Pair<Double, Double> {
            val pt = state.canvas(CanvasPoint(pos.x.toDp().value.toDouble(), pos.y.toDp().value.toDouble()))
            return pt.x to pt.y
        }

        val startPt = toCanvas(down.position)
        val tool = state.drawTool
        if (tool == CanvasDrawTool.ERASE) {
            down.consume()
            state.eraseStrokeAt(startPt.first, startPt.second)
            var lastPt = startPt
            while (true) {
                val event = awaitPointerEvent()
                if (event.changes.any { it.isConsumed } ||
                    event.changes.count { it.pressed } >= 2 ||
                    state.locked ||
                    !state.isDrawing
                ) {
                    return@awaitEachGesture
                }
                val active = event.changes.firstOrNull { it.id == down.id && it.pressed }
                    ?: event.changes.firstOrNull { it.pressed }
                    ?: break
                val curPt = toCanvas(active.position)
                state.eraseAlongSegment(lastPt.first, lastPt.second, curPt.first, curPt.second)
                lastPt = curPt
                active.consume()
            }
            return@awaitEachGesture
        }

        val kind = tool.strokeKind ?: return@awaitEachGesture
        val strokeId = TabletopEdits.newStrokeId(state.doc)
        down.consume()

        if (kind == TabletopStrokeKind.CIRCLE) {
            var edgePt = startPt
            state.draftStroke = TabletopStroke(
                id = strokeId,
                kind = kind,
                color = state.strokeColor,
                width = state.strokeWidth,
                points = listOf(startPt, edgePt),
            )
            var cancelled = false
            while (true) {
                val event = awaitPointerEvent()
                if (event.changes.any { it.isConsumed } ||
                    event.changes.count { it.pressed } >= 2 ||
                    state.locked ||
                    !state.isDrawing
                ) {
                    cancelled = true
                    break
                }
                val active = event.changes.firstOrNull { it.id == down.id && it.pressed }
                    ?: event.changes.firstOrNull { it.pressed }
                    ?: break
                edgePt = toCanvas(active.position)
                state.draftStroke = TabletopStroke(
                    id = strokeId,
                    kind = kind,
                    color = state.strokeColor,
                    width = state.strokeWidth,
                    points = listOf(startPt, edgePt),
                )
                active.consume()
            }
            if (cancelled) {
                state.draftStroke = null
                return@awaitEachGesture
            }
            val minRadius = StrokeDrawing.minCircleRadiusForZoom(state.view.zoom)
            if (hypot(edgePt.first - startPt.first, edgePt.second - startPt.second) >= minRadius) {
                val sanitized = StrokeDrawing.sanitizeStrokePoints(listOf(startPt, edgePt))
                if (sanitized.size == 2) {
                    state.commitStroke(
                        TabletopStroke(
                            id = strokeId,
                            kind = TabletopStrokeKind.CIRCLE,
                            color = state.strokeColor,
                            width = state.strokeWidth,
                            points = sanitized,
                        ),
                    )
                } else {
                    state.draftStroke = null
                }
            } else {
                state.draftStroke = null
            }
            return@awaitEachGesture
        }

        val filter = LiveStrokeFilter(state.strokeSmoothing, state.view.zoom)
        filter.start(startPt, down.uptimeMillis)
        state.draftStroke = TabletopStroke(
            id = strokeId,
            kind = kind,
            color = state.strokeColor,
            width = state.strokeWidth,
            points = filter.previewPoints(),
        )
        var cancelled = false
        while (true) {
            val event = awaitPointerEvent()
            if (event.changes.any { it.isConsumed } ||
                event.changes.count { it.pressed } >= 2 ||
                state.locked ||
                !state.isDrawing
            ) {
                cancelled = true
                break
            }
            val active = event.changes.firstOrNull { it.id == down.id && it.pressed }
                ?: event.changes.firstOrNull { it.pressed }
                ?: break
            val curPt = toCanvas(active.position)
            if (filter.move(curPt, active.uptimeMillis)) {
                state.draftStroke = TabletopStroke(
                    id = strokeId,
                    kind = kind,
                    color = state.strokeColor,
                    width = state.strokeWidth,
                    points = filter.previewPoints(),
                )
            }
            active.consume()
        }
        if (cancelled) {
            state.draftStroke = null
            return@awaitEachGesture
        }
        val finalPts = filter.finish()
        val valid = when (kind) {
            TabletopStrokeKind.FREEHAND -> finalPts.size >= 2
            TabletopStrokeKind.ARROW -> finalPts.size >= 2 &&
                TabletopMath.arrowGeometry(finalPts, state.strokeWidth) != null
            TabletopStrokeKind.CIRCLE -> false
        }
        if (valid) {
            state.commitStroke(
                TabletopStroke(
                    id = strokeId,
                    kind = kind,
                    color = state.strokeColor,
                    width = state.strokeWidth,
                    points = finalPts,
                ),
            )
        } else {
            state.draftStroke = null
        }
    }
}

private suspend fun PointerInputScope.panOnlyGestures(state: CanvasState) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        down.consume()
        var last = down.position
        var moved = false
        while (true) {
            val event = awaitPointerEvent()
            val active = event.changes.firstOrNull { it.id == down.id && it.pressed }
                ?: event.changes.firstOrNull { it.pressed }
                ?: break
            val delta = active.position - last
            last = active.position
            if (delta != Offset.Zero) {
                moved = true
                state.panPreview(CanvasPoint(delta.x.toDp().value.toDouble(), delta.y.toDp().value.toDouble()))
            }
            active.consume()
        }
        if (moved) state.commitLive()
    }
}

private suspend fun PointerInputScope.middleMousePan(state: CanvasState) {
    awaitPointerEventScope {
        var panning = false
        var lastPos = Offset.Zero
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val primary = event.changes.firstOrNull() ?: continue
            if (event.buttons.isTertiaryPressed && primary.pressed) {
                if (!panning) {
                    panning = true
                    lastPos = primary.position
                    state.cancelSinglePointerGesture()
                    state.menuFor = null
                } else {
                    val delta = primary.position - lastPos
                    lastPos = primary.position
                    if (delta != Offset.Zero) {
                        state.panPreview(CanvasPoint(delta.x.toDp().value.toDouble(), delta.y.toDp().value.toDouble()))
                    }
                }
                event.changes.forEach { it.consume() }
            } else if (panning) {
                panning = false
                state.commitLive()
            }
        }
    }
}

/** 空白处单指拖动平移（多选态下为空白框选套索），没动就是单击（取消选中 / 选中连线 / 选中分组）。 */
private suspend fun PointerInputScope.backgroundGestures(state: CanvasState) {
    awaitEachGesture {
        val down = awaitFirstDown()
        val downDp = CanvasPoint(down.position.x.toDp().value.toDouble(), down.position.y.toDp().value.toDouble())
        val useMarquee = state.isSelecting && !state.drawPanMode && !state.keyboardInput.isSpacePanning
        var panning = false
        var marqueeing = false
        var lastDp = downDp
        var travelled = Offset.Zero
        while (true) {
            val event = awaitPointerEvent()
            if (event.changes.any { it.isConsumed }) {
                if (panning) state.liveOffset = CanvasPoint.ZERO
                if (marqueeing) {
                    state.marqueeStart = null
                    state.marqueeCurrent = null
                }
                return@awaitEachGesture
            }
            val active = event.changes.firstOrNull { it.pressed } ?: break
            val pan = event.calculatePan()
            if (!panning && !marqueeing) {
                travelled += pan
                if (travelled.getDistance() > viewConfiguration.touchSlop) {
                    if (useMarquee) {
                        marqueeing = true
                        state.marqueeStart = downDp
                        lastDp = CanvasPoint(active.position.x.toDp().value.toDouble(), active.position.y.toDp().value.toDouble())
                        state.marqueeCurrent = lastDp
                    } else {
                        panning = true
                    }
                    state.menuFor = null
                }
            }
            if (marqueeing) {
                lastDp = CanvasPoint(active.position.x.toDp().value.toDouble(), active.position.y.toDp().value.toDouble())
                state.marqueeCurrent = lastDp
                event.changes.forEach { if (it.positionChanged()) it.consume() }
            } else if (panning) {
                state.panPreview(CanvasPoint(pan.x.toDp().value.toDouble(), pan.y.toDp().value.toDouble()))
                event.changes.forEach { if (it.positionChanged()) it.consume() }
            }
        }
        when {
            marqueeing -> {
                state.selectNodesInScreenRect(
                    downDp,
                    lastDp,
                    additive = state.keyboardInput.extendsPointerSelection,
                )
                state.marqueeStart = null
                state.marqueeCurrent = null
            }
            panning -> state.commitLive()
            else -> state.tapBackground(
                downDp,
                state.keyboardInput.extendsPointerSelection,
            )
        }
    }
}

/** 滚轮（模拟器鼠标、外接鼠标）：以指针为中心缩放。 */
private suspend fun PointerInputScope.wheelZoom(state: CanvasState) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            if (event.type != PointerEventType.Scroll) continue
            val change = event.changes.firstOrNull() ?: continue
            val dy = change.scrollDelta.y
            if (dy == 0f) continue
            state.wheelZoom(exp(-dy * 0.12), CanvasPoint(change.position.x.toDp().value.toDouble(), change.position.y.toDp().value.toDouble()))
            change.consume()
        }
    }
}

// —— 点阵 ——

/**
 * 淡点阵，与对象状态无关的独立一层：只读相机。点距随缩放加倍或减半，限制在 18–72 dp；
 * 深底白点 22%，浅底黑点 16%（canvas.md「外观」）。读状态都在绘制阶段，平移时只重画不重组。
 */
@Composable
private fun DotGrid(state: CanvasState) {
    val color = if (state.tone == CanvasTone.LIGHT) Color.Black.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.22f)
    Canvas(Modifier.fillMaxSize()) {
        val v = state.liveView()
        val spacingDp = dotSpacing(v.zoom)
        val spacing = spacingDp.dp.toPx()
        val origin = CanvasGeometry.toScreen(CanvasPoint.ZERO, v, state.viewSize)
        val ox = ((origin.x.dp.toPx()) % spacing + spacing) % spacing
        val oy = ((origin.y.dp.toPx()) % spacing + spacing) % spacing
        val points = ArrayList<Offset>()
        var y = oy
        while (y <= size.height) {
            var x = ox
            while (x <= size.width) {
                points += Offset(x, y)
                x += spacing
            }
            y += spacing
        }
        drawPoints(points, PointMode.Points, color, strokeWidth = 2.6.dp.toPx(), cap = StrokeCap.Round)
    }
}

/** 点距：40 × 缩放，加倍或减半到 18–72 dp 之间（与 AVP 相同）。 */
internal fun dotSpacing(zoom: Double): Float {
    var s = 40.0 * zoom
    while (s < 18) s *= 2
    while (s > 72) s /= 2
    return ((s * 2).roundToInt() / 2.0).toFloat()
}

// —— 内容层 ——

@Composable
private fun ContentLayer(state: CanvasState, accent: Color) {
    val doc = state.doc
    val z = state.view.zoom
    // 屏幕外的对象不排版（四周多留 200 dp）
    val visible = state.visibleRect.inset(-200 / z, -200 / z)
    val dragging = state.dragIds
    val shown = doc.visibleNodes.filter { visible.intersects(state.displayRect(it)) || it.id in dragging }
    Box(Modifier.fillMaxSize()) {
        // AI 重排时被替换的旧分组框：按旧样子画一层淡出（不可点）
        for (ghost in state.anim.ghosts) key("ghost-" + ghost.id) { GhostFrame(state, ghost) }
        for (node in shown) if (node.kind == CanvasItemKind.GROUP) key(node.id) { NodeBox(state, node, accent) }
        EdgesLayer(state, accent)
        for (node in shown) if (node.kind?.isContent == true) key(node.id) { NodeBox(state, node, accent) }
        TabletopStrokesLayer(state)
        SelectionChrome(state, accent)
    }
}

/** AI 重排时淡出的旧分组框。 */
@Composable
private fun GhostFrame(state: CanvasState, node: CanvasNode) {
    val z = state.view.zoom
    Box(
        Modifier
            .offset {
                val p = state.screen(node.frame.origin)
                IntOffset(p.x.dp.roundToPx(), p.y.dp.roundToPx())
            }
            .size(max(1.0, node.width * z).dp, max(1.0, node.height * z).dp)
            .graphicsLayer { alpha = state.anim.ghostAlpha },
    ) { CanvasNodeContent(state, node, CanvasItemKind.GROUP) }
}

/** 一个对象：摆到它在视图里的位置，挂上单击、上下文菜单、拖动、注视高亮、选中框。 */
@Composable
private fun NodeBox(state: CanvasState, node: CanvasNode, accent: Color) {
    val kind = node.kind ?: return
    val z = state.view.zoom
    val rect = state.displayRect(node)
    val id = node.id
    val editing = state.editingId == id
    val selected = state.isSelected(id)
    val isGroup = kind == CanvasItemKind.GROUP
    val window = LocalWindowInfo.current
    val keyboard = state.keyboardInput
    val radius = ((if (isGroup) 16 else 12) * z + 2).dp
    fun openMenu(): Boolean {
        if (state.isSelecting || state.multiSelection.isNotEmpty() || state.editingId != null || state.locked) return false
        state.menuFor = id
        return true
    }
    Box(
        Modifier
            .offset {
                // 读拖动位移放在摆放阶段：拖动时只重新摆位置，不重组
                val p = state.screen(state.displayFrame(state.doc.node(id) ?: node).origin)
                IntOffset(p.x.dp.roundToPx(), p.y.dp.roundToPx())
            }
            .size(max(1.0, rect.w * z).dp, max(1.0, rect.h * z).dp)
            // AI 的动效：淡入淡出、聚焦时其余淡到 40%
            .graphicsLayer { alpha = state.anim.alpha(id) }
            // 拖动中略微抬起（向用户方向），松手落回
            .zOffset { if (id in state.dragIds && !isGroup) 14.dp.toPx() else 0f }
            .drawWithContent {
                drawContent()
                // read_canvas / 左侧大纲定位：依次或短暂亮一下描边
                val p = max(state.anim.pulse[id] ?: 0f, if (state.locatePulseId == id) state.locatePulseAlpha else 0f)
                if (p > 0f) {
                    val pad = 3.dp.toPx()
                    drawRoundRect(
                        accent.copy(alpha = 0.85f * p),
                        topLeft = Offset(-pad, -pad),
                        size = Size(size.width + pad * 2, size.height + pad * 2),
                        cornerRadius = CornerRadius(radius.toPx()),
                        style = Stroke((2 + 2 * p).dp.toPx()),
                    )
                }
                if (selected) {
                    val pad = 4.dp.toPx()
                    drawRoundRect(
                        accent,
                        topLeft = Offset(-pad, -pad),
                        size = Size(size.width + pad * 2, size.height + pad * 2),
                        cornerRadius = CornerRadius(radius.toPx()),
                        style = Stroke(2.5.dp.toPx()),
                    )
                }
            }
            .spatialHoverEffect(style = SpatialHoverStyle.Highlight, enabled = !editing)
            .semantics(mergeDescendants = !editing) {
                contentDescription = describe(node, kind)
                this.selected = selected
                onClick(label = "选中") {
                    state.tap(id, extendSelection = keyboard.extendsSemanticSelection(window.isWindowFocused))
                    true
                }
                onLongClick(label = "更多操作", action = ::openMenu)
            }
            .onSecondaryClick(enabled = !editing) { openMenu() }
            .pointerInput(id, editing, kind) {
                if (editing) return@pointerInput
                detectTapGestures(
                    onTap = { pos ->
                        val f = state.doc.node(id)?.let(state::displayFrame) ?: return@detectTapGestures
                        val zz = state.view.zoom
                        state.tap(
                            id,
                            CanvasPoint(f.x + pos.x.toDp().value / zz, f.y + pos.y.toDp().value / zz),
                            keyboard.extendsPointerSelection,
                        )
                    },
                    onDoubleTap = when (kind) {
                        CanvasItemKind.IMAGE -> {
                            {
                                val latest = state.doc.node(id) ?: node
                                state.viewImage(latest.file.orEmpty(), nodeId = latest.id)
                            }
                        }
                        CanvasItemKind.MODEL -> {
                            { state.previewModel(id) }
                        }
                        else -> null
                    },
                    onLongPress = { openMenu() },
                )
            }
            .pointerInput(id, editing) {
                if (editing) return@pointerInput
                detectDragGestures(
                    onDragStart = { state.startDrag(id) },
                    onDragEnd = { state.endDrag() },
                    onDragCancel = { state.endDrag() },
                ) { change, amount ->
                    change.consume()
                    state.dragBy(amount.x.toDp().value.toDouble(), amount.y.toDp().value.toDouble())
                }
            },
    ) {
        CanvasNodeContent(state, node, kind)
        if (state.menuFor == id) CanvasItemMenu(state, node, kind) { state.menuFor = null }
    }
}

/** 无障碍名称：种类 + 内容摘要。 */
private fun describe(node: CanvasNode, kind: CanvasItemKind): String {
    fun short(s: String?) = s.orEmpty().lineSequence().firstOrNull().orEmpty().take(24)
    return when (kind) {
        CanvasItemKind.STICKY -> "便签：" + short(node.text).ifEmpty { "空" }
        CanvasItemKind.LABEL -> "文本：" + short(node.text).ifEmpty { "空" }
        CanvasItemKind.NOTE -> "笔记卡：" + VaultPaths.title(node.file.orEmpty())
        CanvasItemKind.IMAGE -> "图片：" + VaultPaths.fileName(node.file.orEmpty())
        CanvasItemKind.MODEL -> "3D 模型：" + (node.tabletopModelDisplayName ?: VaultPaths.title(node.file.orEmpty()))
        CanvasItemKind.GROUP -> "分组：" + (node.label?.takeIf { it.isNotEmpty() } ?: "分组")
    }
}

/** 把一个元素的中心放在视图里的某点（dp）。 */
private fun Modifier.centerAt(p: () -> CanvasPoint): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
    layout(constraints.maxWidth, constraints.maxHeight) {
        val c = p()
        placeable.place(c.x.dp.roundToPx() - placeable.width / 2, c.y.dp.roundToPx() - placeable.height / 2)
    }
}

// —— 沙盘地面笔迹同步层（fuan.strokes） ——

@Composable
private fun TabletopStrokesLayer(state: CanvasState) {
    val committed = state.doc.tabletopStrokes
    val draft = state.draftStroke
    if (committed.isEmpty() && draft == null) return
    val tone = state.tone
    val neutral = CanvasPalette.ink(tone)
    Canvas(Modifier.fillMaxSize()) {
        val z = state.view.zoom
        val count = committed.size + if (draft != null) 1 else 0
        for (idx in 0 until count) {
            val stroke = if (idx < committed.size) committed[idx] else draft!!
            if (stroke.points.isEmpty()) continue
            val color = CanvasContrast.displayColor(stroke.color, CanvasUse.GRAPHIC, tone)
                ?.let(::Color) ?: neutral
            val widthCanvas = if (stroke.width.isFinite() && stroke.width > 0.0) stroke.width else 4.0
            val strokePx = max(1.5, widthCanvas * z).dp.toPx()
            when (stroke.kind) {
                TabletopStrokeKind.FREEHAND -> {
                    val pts = stroke.points.map { (x, y) -> px(state, CanvasPoint(x, y)) }
                    if (pts.size == 1) {
                        drawCircle(color, radius = strokePx * 0.5f, center = pts[0])
                    } else {
                        val path = smoothPolylinePath(pts)
                        drawPath(path, color, style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
                TabletopStrokeKind.CIRCLE -> {
                    val fitted = TabletopMath.fitCircle(stroke.points)
                    if (fitted != null) {
                        val centerPx = px(state, CanvasPoint(fitted.centerX, fitted.centerY))
                        val radiusPx = (fitted.radius * z).dp.toPx()
                        drawCircle(color, radius = radiusPx, center = centerPx, style = Stroke(width = strokePx))
                        if (stroke === draft && stroke.points.size == 2) {
                            drawCircle(color, radius = max(3.dp.toPx(), strokePx * 0.7f), center = centerPx)
                            val edgePx = px(state, CanvasPoint(stroke.points[1].first, stroke.points[1].second))
                            drawLine(
                                color.copy(alpha = 0.5f),
                                centerPx,
                                edgePx,
                                strokeWidth = max(1.5f, strokePx * 0.4f),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())),
                            )
                        }
                    } else {
                        val pts = stroke.points.map { (x, y) -> px(state, CanvasPoint(x, y)) }
                        if (pts.size >= 2) {
                            drawPath(
                                smoothPolylinePath(pts),
                                color,
                                style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
                            )
                        }
                    }
                }
                TabletopStrokeKind.ARROW -> {
                    val arrow = TabletopMath.arrowGeometry(stroke.points, widthCanvas)
                    if (arrow != null) {
                        val shaftPts = arrow.shaft.map { (x, y) -> px(state, CanvasPoint(x, y)) }
                        if (shaftPts.size >= 2) {
                            drawPath(
                                smoothPolylinePath(shaftPts),
                                color,
                                style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
                            )
                        }
                        val tip = px(state, CanvasPoint(arrow.tip.first, arrow.tip.second))
                        val left = px(state, CanvasPoint(arrow.headLeft.first, arrow.headLeft.second))
                        val right = px(state, CanvasPoint(arrow.headRight.first, arrow.headRight.second))
                        val headPath = Path().apply {
                            moveTo(tip.x, tip.y)
                            lineTo(left.x, left.y)
                            lineTo(right.x, right.y)
                            close()
                        }
                        drawPath(headPath, color)
                    } else {
                        val pts = stroke.points.map { (x, y) -> px(state, CanvasPoint(x, y)) }
                        if (pts.size >= 2) {
                            drawPath(
                                smoothPolylinePath(pts),
                                color,
                                style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun smoothPolylinePath(pts: List<Offset>): Path = Path().apply {
    if (pts.isEmpty()) return@apply
    moveTo(pts[0].x, pts[0].y)
    if (pts.size == 2) {
        lineTo(pts[1].x, pts[1].y)
    } else if (pts.size > 2) {
        for (i in 1 until pts.lastIndex) {
            val midX = (pts[i].x + pts[i + 1].x) * 0.5f
            val midY = (pts[i].y + pts[i + 1].y) * 0.5f
            quadraticTo(pts[i].x, pts[i].y, midX, midY)
        }
        lineTo(pts.last().x, pts.last().y)
    }
}

// —— 连线 ——

@Composable
private fun EdgesLayer(state: CanvasState, accent: Color) {
    val doc = state.doc
    val edges = doc.visibleEdges
    val tone = state.tone
    val density = LocalDensity.current
    val window = LocalWindowInfo.current
    val keyboard = state.keyboardInput
    val neutral = CanvasPalette.ink(tone).copy(alpha = if (tone == CanvasTone.LIGHT) 0.6f else 0.75f)
    val colors = remember(edges, tone) { edges.associate { it.id to (CanvasPalette.shown(it.color, CanvasUse.GRAPHIC, tone) ?: neutral) } }
    Canvas(Modifier.fillMaxSize()) {
        val z = state.view.zoom
        val selectedId = (state.selection as? CanvasSelection.Edge)?.id
        for (edge in edges) {
            val c = state.edgeCurve(edge) ?: continue
            val color = colors[edge.id] ?: neutral
            val selected = edge.id == selectedId
            val width = (max(3.0, 4 * z) + if (selected) 2 else 0).dp.toPx()
            var path = curvePath(state, c)
            // AI 新加的连线：从起点长向终点
            val grow = state.anim.edgeGrow[edge.id]
            if (grow != null && grow < 1f) {
                if (grow <= 0f) continue
                val measure = PathMeasure().apply { setPath(path, false) }
                path = Path().also { measure.getSegment(0f, measure.length * grow, it, true) }
            }
            if (selected) drawPath(path, accent.copy(alpha = 0.5f), style = Stroke(width + 6.dp.toPx(), cap = StrokeCap.Round))
            drawPath(path, color, style = Stroke(width, cap = StrokeCap.Round))
            if (grow != null && grow < 1f) continue
            val head = max(12.0, 18 * z).dp.toPx()
            if (edge.endsWithArrow) arrowHead(px(state, c.p1), px(state, c.c1), head, color)
            if (edge.startsWithArrow) arrowHead(px(state, c.p0), px(state, c.c0), head, color)
        }
        // 从连接点拖出、还没松手的那条
        state.linkDrag?.let { (from, to) ->
            val node = state.doc.node(from) ?: return@let
            val a = state.displayFrame(node)
            val side = CanvasGeometry.sides(a, CanvasRect(to.x - 1, to.y - 1, 2.0, 2.0)).first
            val start = px(state, CanvasGeometry.anchor(a, side))
            drawLine(accent, start, px(state, to), strokeWidth = 3.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx())))
        }
    }
    // 标注：胶囊，单击选中连线
    for (edge in edges) {
        val label = edge.label?.takeIf { it.isNotEmpty() } ?: continue
        key("label-" + edge.id) {
            val z = state.view.zoom
            BasicText(
                label,
                style = TextStyle(fontSize = with(density) { zsp(max(11.0, 15 * z)) }, color = CanvasPalette.ink(tone)),
                modifier = Modifier
                    .centerAt { state.edgeCurve(edge)?.midpoint?.let(state::screen) ?: CanvasPoint(-1000.0, -1000.0) }
                    .graphicsLayer { alpha = state.anim.labelAlpha[edge.id] ?: 1f }
                    .clip(RoundedCornerShape(50))
                    .background(CanvasPalette.labelFill(tone), RoundedCornerShape(50))
                    .spatialHoverEffect()
                    .padding(horizontal = 8.dp, vertical = 3.dp)
                    .semantics { contentDescription = "连线标注：$label" }
                    .pointerInput(edge.id) { detectTapGestures { state.tapEdge(edge.id, keyboard.extendsPointerSelection) } },
            )
        }
    }
    // 连线画在画布里拿不到无障碍节点：在中点放一个只给无障碍用的节点，单击即选中
    for (edge in edges) {
        key("a11y-" + edge.id) {
            Box(
                Modifier
                    .centerAt { state.edgeCurve(edge)?.midpoint?.let(state::screen) ?: CanvasPoint(-1000.0, -1000.0) }
                    .size(2.dp)
                    .semantics {
                        contentDescription = edge.label?.takeIf { it.isNotEmpty() }?.let { "连线：$it" } ?: "连线"
                        onClick(label = "选中连线") {
                            state.tapEdge(edge.id, keyboard.extendsSemanticSelection(window.isWindowFocused))
                            true
                        }
                    },
            )
        }
    }
}

private fun DrawScope.px(state: CanvasState, p: CanvasPoint): Offset {
    val s = state.screen(p)
    return Offset(s.x.dp.toPx(), s.y.dp.toPx())
}

private fun DrawScope.curvePath(state: CanvasState, c: CanvasCurve): Path {
    val p0 = px(state, c.p0)
    val c0 = px(state, c.c0)
    val c1 = px(state, c.c1)
    val p1 = px(state, c.p1)
    return Path().apply {
        moveTo(p0.x, p0.y)
        cubicTo(c0.x, c0.y, c1.x, c1.y, p1.x, p1.y)
    }
}

private fun DrawScope.arrowHead(tip: Offset, control: Offset, size: Float, color: Color) {
    val angle = atan2((tip.y - control.y).toDouble(), (tip.x - control.x).toDouble())
    val spread = Math.PI / 7
    val path = Path().apply {
        moveTo(tip.x, tip.y)
        lineTo((tip.x - size * cos(angle - spread)).toFloat(), (tip.y - size * sin(angle - spread)).toFloat())
        lineTo((tip.x - size * cos(angle + spread)).toFloat(), (tip.y - size * sin(angle + spread)).toFloat())
        close()
    }
    drawPath(path, color)
}

// —— 选中装饰：尺寸手柄、连接点 ——

@Composable
private fun SelectionChrome(state: CanvasState, accent: Color) {
    val node = state.selectedNode ?: return
    val kind = node.kind ?: return
    if (state.editingId != null || state.isSelecting || state.dragIds.isNotEmpty() || state.locked) return
    if (kind.isContent && state.connectingFrom == null && state.resizingId == null) {
        for (side in CanvasSide.entries) key(side) { Connector(state, node, side, accent) }
    }
    ResizeHandle(state, node, kind, accent)
}

/** 右下角的尺寸手柄（热区 56 dp）。图片保持宽高比；分组框只改框的大小，成员不动。 */
@Composable
private fun ResizeHandle(state: CanvasState, node: CanvasNode, kind: CanvasItemKind, accent: Color) {
    val id = node.id
    Box(
        Modifier
            .centerAt {
                val f = state.doc.node(id)?.let(state::displayFrame) ?: node.frame
                state.screen(CanvasPoint(f.right, f.bottom))
            }
            .size(56.dp)
            .semantics { contentDescription = "调整大小" }
            .pointerInput(id) {
                var start = node.frame
                var total = Offset.Zero
                detectDragGestures(
                    onDragStart = {
                        start = state.doc.node(id)?.frame ?: node.frame
                        total = Offset.Zero
                    },
                    onDragEnd = { state.endResize() },
                    onDragCancel = { state.endResize() },
                ) { change, amount ->
                    change.consume()
                    total += amount
                    val zz = state.view.zoom
                    var w = max(40.0, start.w + total.x.toDp().value / zz)
                    var h = max(30.0, start.h + total.y.toDp().value / zz)
                    if (kind == CanvasItemKind.IMAGE && start.w > 0) {
                        val ratio = start.h / start.w
                        h = w * ratio
                        if (h < 30) { h = 30.0; w = h / ratio }
                    }
                    state.resizePreview(id, CanvasRect(start.x, start.y, w, h))
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(24.dp).background(accent, CircleShape).border(2.dp, Color.White, CircleShape))
    }
}

/** 四边中点的连接点：拖到另一个对象上松手即连线。 */
@Composable
private fun Connector(state: CanvasState, node: CanvasNode, side: CanvasSide, accent: Color) {
    val id = node.id
    val name = when (side) {
        CanvasSide.TOP -> "上"
        CanvasSide.BOTTOM -> "下"
        CanvasSide.LEFT -> "左"
        CanvasSide.RIGHT -> "右"
    }
    Box(
        Modifier
            .centerAt {
                val f = state.doc.node(id)?.let(state::displayFrame) ?: node.frame
                val p = state.screen(CanvasGeometry.anchor(f, side))
                val n = CanvasGeometry.normal(side)
                CanvasPoint(p.x + n.x * 24, p.y + n.y * 24)
            }
            .size(48.dp)
            .semantics { contentDescription = "连接点（$name）" }
            .pointerInput(id, side) {
                var start = CanvasPoint.ZERO
                var total = Offset.Zero
                detectDragGestures(
                    onDragStart = {
                        start = CanvasGeometry.anchor(state.doc.node(id)?.frame ?: node.frame, side)
                        total = Offset.Zero
                    },
                    onDragEnd = { state.endLinkDrag() },
                    onDragCancel = { state.endLinkDrag() },
                ) { change, amount ->
                    change.consume()
                    total += amount
                    val zz = state.view.zoom
                    state.linkDragTo(id, CanvasPoint(start.x + total.x.toDp().value / zz, start.y + total.y.toDp().value / zz))
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(16.dp).background(Color.White, CircleShape).border(3.dp, accent, CircleShape))
    }
}
