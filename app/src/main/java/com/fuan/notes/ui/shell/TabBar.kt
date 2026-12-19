package com.fuan.notes.ui.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.fuan.notes.app.Fuan
import com.fuan.notes.ui.common.FuanIcons
import com.fuan.notes.ui.common.FuanMotion
import com.fuan.notes.ui.common.onSecondaryClick
import com.fuan.notes.ui.theme.FuanColors
import com.fuan.notes.ui.common.rememberReduceMotion
import com.fuan.notes.ui.note.WindowChromePalette
import com.pico.spatial.ui.design.HorizontalDivider
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.IconButtonDefaults
import com.pico.spatial.ui.design.LocalDisableAlpha
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.Cube
import com.pico.spatial.ui.design.icons.outlined.Plus
import com.pico.spatial.ui.design.menu.Menu
import com.pico.spatial.ui.design.menu.MenuItem
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.layout.zOffset
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.vibrantEffect
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** 标签条的尺寸（行高 48 dp 对齐 PICO Regular 控件高度，外圆角 32 dp 同心并对齐系统 TabBar）。 */
object TabBarMetrics {
    val RowHeight = 48.dp
    val Padding = 8.dp
    val MinTab = 140.dp
    /** 最小形态下每个标签的最小宽度（窄窗里 140 放不下两个）。 */
    val MinimalTab = 96.dp
    val Gap = 6.dp
    val Radius = 32.dp
    /**
     * 标签放不下、横向滚动时两端的渐隐宽度：暗示左右还有标签（AVP `TabBar.edgeFade` 同为 28 pt）。
     * 同时也是滚动内容的左右留白，滚到头时首尾标签不会被淡化。
     */
    val EdgeFade = 28.dp
}

/**
 * 顶部标签条：
 * - 常规单页（左 3 : 右 3）：`[左栏] [←] [→]  │ 标签 … │  [＋] [◫] [右栏]`
 * - 并排对照（左 2 : 右 2）：`[←] [→]  │ 标签 … │  [N] [◫(选中)]`
 *
 * 标签平均分配并撑满中间区域；放不下时每个保持最小宽度，横向滚动。
 * 当前标签白底，× 在左缘；其他标签灰底。长按或辅助点击标签浮起并出操作菜单，长按后移动进入拖动重排（docs/features/tab-actions.md）。
 *
 * 采用「底层 Z=0 让位轨道 + 顶层独立浮起胶囊」双层结构，避免 `Modifier.zOffset` 槽位窗户裁切与离屏渐隐遮罩压平。
 *
 * [minimal] 是窄窗的最小形态（[ShellTiers.isMinimal]）：只留标签本身，用来切换「当前看哪一篇」，
 * 其他按钮一律不出现；只剩一个标签时外壳根本不挂这条 `Augment`（docs/features/window-layout.md）。
 */
@Composable
fun TabBar(
    state: ShellState,
    width: Dp,
    sidebarOpen: Boolean,
    sidebarEnabled: Boolean,
    onToggleSidebar: () -> Unit,
    comparing: Boolean,
    onCompare: () -> Unit,
    palette: WindowChromePalette = WindowChromePalette.of(state.display.theme),
    minimal: Boolean = false,
    showAiSidebarButton: Boolean = true,
    aiSidebarEnabled: Boolean = false,
    aiSidebarOpen: Boolean = false,
    aiSidebarBadge: Boolean = false,
    onToggleAiSidebar: () -> Unit = {},
) {
    val page = state.page
    val barPalette = palette.forAugmentBar()
    val barShape = RoundedCornerShape(TabBarMetrics.Radius)
    val barBg = barPalette.barSurface ?: Color.Transparent
    val barBorder = if (barPalette.barSurface != null) barPalette.barBorder else Color.Transparent
    val surface = Modifier
        .background(barBg, barShape)
        .border(1.dp, barBorder, barShape)
        .then(if (barPalette.barSurface != null) Modifier.vibrantEffect(Vibrant.None) else Modifier)

    val controller = remember { TabDragController() }
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val reduceMotion = rememberReduceMotion()
    var viewportWidthPx by remember { mutableFloatStateOf(0f) }

    val tabIds = state.tabs.map { it.id }
    LaunchedEffect(tabIds) {
        val activeElevated = controller.elevatedTabId
        if (activeElevated != null && activeElevated !in tabIds) {
            controller.clearImmediate(activeElevated, scope)
        }
    }

    CompositionLocalProvider(LocalDisableAlpha provides 1f) {
        Row(
            Modifier
                .width(width)
                .then(surface)
                .padding(TabBarMetrics.Padding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!minimal && !comparing) {
                BarButton(
                    FuanIcons.Sidebar,
                    if (sidebarOpen) "收起侧栏" else "显示侧栏",
                    palette = barPalette,
                    enabled = sidebarEnabled,
                    selected = sidebarOpen,
                    onClick = onToggleSidebar,
                )
            }
            if (!minimal) BarButton(FuanIcons.ChevronLeft, "后退", palette = barPalette, enabled = page?.canBack == true) { page?.back() }
            if (!minimal) BarButton(FuanIcons.ChevronRight, "前进", palette = barPalette, enabled = page?.canForward == true) { page?.forward() }

            BoxWithConstraints(
                Modifier
                    .weight(1f)
                    .height(TabBarMetrics.RowHeight)
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Main)
                                if (ev.type == PointerEventType.Scroll) {
                                    val change = ev.changes.firstOrNull() ?: continue
                                    val dy = change.scrollDelta.y
                                    val dx = change.scrollDelta.x
                                    if (abs(dx) < 1e-4f && abs(dy) > 1e-4f && scroll.maxValue > 0) {
                                        scroll.dispatchRawDelta(dy * 64f)
                                        ev.changes.forEach { it.consume() }
                                    }
                                }
                            }
                        }
                    }
                    .onSizeChanged { viewportWidthPx = it.width.toFloat() },
            ) {
                val count = state.tabs.size.coerceAtLeast(1)
                val minTab = if (minimal) TabBarMetrics.MinimalTab else TabBarMetrics.MinTab
                val even = (maxWidth - TabBarMetrics.Gap * (count - 1)) / count
                val overflow = even < minTab
                val tabWidth = if (overflow) minTab else even
                val edgePadding = if (overflow) TabBarMetrics.EdgeFade else 0.dp
                val tabWidthPx = with(density) { tabWidth.toPx() }
                val stepPx = with(density) { (tabWidth + TabBarMetrics.Gap).toPx() }
                val edgePaddingPx = with(density) { edgePadding.toPx() }
                val maxRubberPx = with(density) { TabBarDragLogic.MaxRubberDp.dp.toPx() }

                val displayTabs = TabBarDragLogic.resolvePreviewOrder(state.tabs, controller.previewOrder) { it.id }

                // 溢出拖动到轨道左右边缘热区时平滑自动滚动并同步推进标签偏移
                LaunchedEffect(controller.draggingId, overflow, stepPx, viewportWidthPx, reduceMotion) {
                    val activeDragId = controller.draggingId ?: return@LaunchedEffect
                    if (!overflow || viewportWidthPx <= 1f) return@LaunchedEffect
                    val hotZonePx = with(density) { TabBarDragLogic.AutoScrollHotZoneDp.dp.toPx() }
                    val maxSpeedPxPerSec = with(density) { TabBarDragLogic.AutoScrollMaxSpeedDpPerSec.dp.toPx() }
                    var lastNanos = 0L
                    while (controller.draggingId == activeDragId) {
                        val desiredDelta = withFrameNanos { nanos ->
                            val dt = if (lastNanos == 0L) 0f else ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                            lastNanos = nanos
                            if (dt <= 0f) return@withFrameNanos 0f
                            val currentList = TabBarDragLogic.resolvePreviewOrder(state.tabs, controller.previewOrder) { it.id }
                            val idx = currentList.indexOfFirst { it.id == activeDragId }
                            if (idx < 0) return@withFrameNanos 0f
                            val centerInContent = edgePaddingPx + idx * stepPx + tabWidthPx / 2f + controller.rawOffset
                            val centerInViewport = centerInContent - scroll.value
                            val velocity = TabBarDragLogic.computeAutoScrollVelocity(
                                centerInViewport = centerInViewport,
                                viewportWidth = viewportWidthPx,
                                hotZonePx = hotZonePx,
                                scrollValue = scroll.value,
                                scrollMaxValue = scroll.maxValue,
                                maxSpeedPxPerSec = maxSpeedPxPerSec,
                            )
                            velocity * dt
                        }
                        if (abs(desiredDelta) > 0.05f && controller.draggingId == activeDragId) {
                            val scrolled = scroll.scrollBy(desiredDelta)
                            if (abs(scrolled) > 0.01f && controller.draggingId == activeDragId) {
                                controller.applyAutoScrollDelta(
                                    scrollDelta = scrolled,
                                    state = state,
                                    scope = scope,
                                    stepPx = stepPx,
                                    maxRubberPx = maxRubberPx,
                                    reduceMotion = reduceMotion,
                                )
                            }
                        }
                    }
                }

                // 底层：纯 Z=0 让位轨道（不挂 zOffset，避免产生槽位窗户裁切与离屏压平）
                EdgeFade(scroll, edgePadding) {
                    Row(
                        Modifier
                            .fillMaxHeight()
                            .horizontalScroll(scroll)
                            // 留白写在滚动内容里：滚到两头时首尾标签正好落在渐隐区之外
                            .padding(horizontal = edgePadding),
                        horizontalArrangement = Arrangement.spacedBy(TabBarMetrics.Gap),
                    ) {
                        displayTabs.forEach { tab ->
                            key(tab.id) {
                                TabChip(
                                    state = state,
                                    tab = tab,
                                    width = tabWidth,
                                    stepPx = stepPx,
                                    maxRubberPx = maxRubberPx,
                                    palette = barPalette,
                                    controller = controller,
                                    scope = scope,
                                    reduceMotion = reduceMotion,
                                )
                            }
                        }
                    }
                }

                // 顶层：独立浮起胶囊，脱离 EdgeFade 与 slot 边界，先整块横向 offset 再缩放与 zOffset 浮起
                val elevatedId = controller.elevatedTabId
                val elevatedTab = elevatedId?.let { id -> displayTabs.firstOrNull { it.id == id } }
                if (elevatedTab != null) {
                    ElevatedTabOverlay(
                        tab = elevatedTab,
                        isCurrent = elevatedTab.id == state.currentId,
                        closable = elevatedTab.id == state.currentId && state.tabs.size > 1,
                        shared = state.isShared(elevatedTab),
                        width = tabWidth,
                        palette = barPalette,
                        xPxProvider = {
                            val list = TabBarDragLogic.resolvePreviewOrder(state.tabs, controller.previewOrder) { it.id }
                            val idx = list.indexOfFirst { it.id == elevatedTab.id }.coerceAtLeast(0)
                            val rawX = edgePaddingPx + idx * stepPx - scroll.value + controller.visualOffsetFor(elevatedTab.id)
                            if (overflow) {
                                rawX.coerceIn(-4f, (viewportWidthPx - tabWidthPx + 4f).coerceAtLeast(0f))
                            } else {
                                rawX
                            }
                        },
                        scaleProvider = { controller.scaleAnim.value },
                        liftPxProvider = { with(density) { controller.liftAnim.value.dp.toPx() } },
                    )
                }
            }

            if (!minimal && !comparing) {
                BarButton(PicoIcons.Outlined.Plus, "新建标签页", palette = barPalette, onClick = state::addStartTab)
            }
            if (!minimal && comparing) {
                ColumnsButton(state, barPalette, palette)
            }
            if (!minimal) BarButton(
                FuanIcons.Compare,
                if (comparing) "退出并排对照" else "并排对照",
                palette = barPalette,
                enabled = comparing || state.tabs.size >= 2,
                selected = comparing,
                onClick = onCompare,
            )
            if (!minimal && !comparing && showAiSidebarButton) {
                BarButton(
                    FuanIcons.SidebarRight,
                    if (aiSidebarOpen) "收起 AI 侧栏" else "AI 侧栏",
                    palette = barPalette,
                    enabled = aiSidebarEnabled,
                    selected = aiSidebarOpen,
                    badgeDot = aiSidebarBadge,
                    onClick = onToggleAiSidebar,
                )
            }
        }
    }
}

@Stable
private class TabDragController {
    var armedId by mutableStateOf<Int?>(null)
    var draggingId by mutableStateOf<Int?>(null)
    var settlingId by mutableStateOf<Int?>(null)
    var menuTabId by mutableStateOf<Int?>(null)
    var droppingId by mutableStateOf<Int?>(null)
    var previewOrder by mutableStateOf<List<Int>?>(null)

    val elevatedTabId: Int?
        get() = draggingId ?: settlingId ?: armedId ?: menuTabId ?: droppingId

    fun isElevated(id: Int): Boolean = elevatedTabId == id
    fun isAnyBusy(): Boolean = draggingId != null || armedId != null

    val dragAnim = Animatable(0f)
    val liftAnim = Animatable(0f)
    val scaleAnim = Animatable(1f)
    val neighborAnims = mutableStateMapOf<Int, Animatable<Float, AnimationVector1D>>()

    var rawOffset by mutableFloatStateOf(0f)
    private var filterResidual = 0f
    private var settleJob: Job? = null
    private var liftJob: Job? = null

    fun visualOffsetFor(tabId: Int): Float = when (tabId) {
        draggingId -> rawOffset
        settlingId -> dragAnim.value
        else -> 0f
    }

    private fun cancelActiveMotionJobs() {
        settleJob?.cancel()
        settleJob = null
        liftJob?.cancel()
        liftJob = null
    }

    private fun animateLiftAndScale(
        targetDp: Float,
        targetScale: Float,
        fastScale: Boolean,
        scope: CoroutineScope,
        reduceMotion: Boolean,
    ) {
        liftJob?.cancel()
        liftJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (reduceMotion) {
                liftAnim.snapTo(targetDp)
                scaleAnim.snapTo(targetScale)
            } else {
                coroutineScope {
                    launch { liftAnim.animateTo(targetDp, FuanMotion.controlSpring()) }
                    launch {
                        scaleAnim.animateTo(
                            targetScale,
                            if (fastScale) FuanMotion.instantSpring() else FuanMotion.controlSpring(),
                        )
                    }
                }
            }
        }
    }

    fun arm(tabId: Int, scope: CoroutineScope, reduceMotion: Boolean) {
        cancelActiveMotionJobs()
        settlingId = null
        droppingId = null
        menuTabId = null
        draggingId = null
        previewOrder = null
        armedId = tabId
        rawOffset = 0f
        filterResidual = 0f
        animateLiftAndScale(
            targetDp = TabBarDragLogic.LiftDp,
            targetScale = TabBarDragLogic.LiftScale,
            fastScale = true,
            scope = scope,
            reduceMotion = reduceMotion,
        )
    }

    fun beginDrag(tabId: Int, state: ShellState, scope: CoroutineScope, reduceMotion: Boolean) {
        cancelActiveMotionJobs()
        settlingId = null
        droppingId = null
        menuTabId = null
        armedId = null
        draggingId = tabId
        rawOffset = 0f
        filterResidual = 0f
        previewOrder = if (state.comparing) state.tabs.map { it.id } else null
        animateLiftAndScale(
            targetDp = TabBarDragLogic.LiftDp,
            targetScale = TabBarDragLogic.LiftScale,
            fastScale = true,
            scope = scope,
            reduceMotion = reduceMotion,
        )
    }

    fun openMenu(tabId: Int, scope: CoroutineScope, reduceMotion: Boolean) {
        cancelActiveMotionJobs()
        settlingId = null
        droppingId = null
        draggingId = null
        armedId = null
        previewOrder = null
        menuTabId = tabId
        rawOffset = 0f
        filterResidual = 0f
        animateLiftAndScale(
            targetDp = TabBarDragLogic.LiftDp,
            targetScale = TabBarDragLogic.LiftScale,
            fastScale = true,
            scope = scope,
            reduceMotion = reduceMotion,
        )
    }

    fun dismissMenu(tabId: Int, scope: CoroutineScope, reduceMotion: Boolean) {
        if (menuTabId != tabId) return
        menuTabId = null
        droppingId = tabId
        liftJob?.cancel()
        liftJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                if (reduceMotion) {
                    liftAnim.snapTo(0f)
                    scaleAnim.snapTo(1f)
                } else {
                    coroutineScope {
                        launch { liftAnim.animateTo(0f, FuanMotion.controlSpring()) }
                        launch { scaleAnim.animateTo(1f, FuanMotion.controlSpring()) }
                    }
                }
            } finally {
                if (droppingId == tabId) {
                    droppingId = null
                }
            }
        }
    }

    fun applyRawDelta(
        rawDelta: Float,
        state: ShellState,
        scope: CoroutineScope,
        stepPx: Float,
        maxRubberPx: Float,
        reduceMotion: Boolean,
    ) {
        val id = draggingId ?: return
        val filtered = TabBarDragLogic.filterJitter(rawDelta, filterResidual)
        filterResidual = filtered.nextResidual
        if (filtered.outputDelta == 0f) return
        applyDisplacement(id, filtered.outputDelta, state, scope, stepPx, maxRubberPx, reduceMotion)
    }

    fun applyAutoScrollDelta(
        scrollDelta: Float,
        state: ShellState,
        scope: CoroutineScope,
        stepPx: Float,
        maxRubberPx: Float,
        reduceMotion: Boolean,
    ) {
        val id = draggingId ?: return
        applyDisplacement(id, scrollDelta, state, scope, stepPx, maxRubberPx, reduceMotion)
    }

    private fun applyDisplacement(
        id: Int,
        delta: Float,
        state: ShellState,
        scope: CoroutineScope,
        stepPx: Float,
        maxRubberPx: Float,
        reduceMotion: Boolean,
    ) {
        val working = (
            if (state.comparing && previewOrder?.size == state.tabs.size) previewOrder!!
            else state.tabs.map { it.id }
            ).toMutableList()
        val curIdx = working.indexOf(id)
        if (curIdx < 0 || stepPx <= 1f) return

        val minBound = -curIdx * stepPx
        val maxBound = (working.lastIndex - curIdx) * stepPx
        val bounded = TabBarDragLogic.applySoftBounds(rawOffset, delta, minBound, maxBound, maxRubberPx)

        val outcome = TabBarDragLogic.computeSwaps(
            currentIndex = curIdx,
            tabCount = working.size,
            rawOffset = bounded,
            stepPx = stepPx,
        )
        for ((from, to) in outcome.swappedSteps) {
            val neighborId = working[to]
            val moved = working.removeAt(from)
            working.add(to, moved)
            if (!state.comparing) {
                state.move(from, to)
            }
            val shiftPx = if (to > from) +stepPx else -stepPx
            triggerNeighborSlide(neighborId, shiftPx, scope, reduceMotion)
        }
        if (state.comparing && outcome.swappedSteps.isNotEmpty()) {
            previewOrder = working
        }

        val updatedIdx = working.indexOf(id).coerceAtLeast(0)
        val uMin = -updatedIdx * stepPx - maxRubberPx
        val uMax = (working.lastIndex - updatedIdx) * stepPx + maxRubberPx
        rawOffset = outcome.adjustedOffset.coerceIn(uMin, uMax)
    }

    private fun triggerNeighborSlide(
        neighborId: Int,
        startShiftPx: Float,
        scope: CoroutineScope,
        reduceMotion: Boolean,
    ) {
        if (reduceMotion) return
        val anim = neighborAnims.getOrPut(neighborId) { Animatable(0f) }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            anim.snapTo(anim.value + startShiftPx)
            anim.animateTo(0f, FuanMotion.controlSpring())
        }
    }

    fun finishDrag(tabId: Int, state: ShellState, scope: CoroutineScope, reduceMotion: Boolean) {
        if (draggingId != tabId) return
        val pendingPreview = previewOrder
        previewOrder = null
        if (state.comparing && pendingPreview != null) {
            val targetIdx = pendingPreview.indexOf(tabId)
            val realFrom = state.tabs.indexOfFirst { it.id == tabId }
            if (targetIdx >= 0 && realFrom >= 0 && targetIdx != realFrom) {
                state.move(realFrom, targetIdx)
            }
        }
        cancelActiveMotionJobs()
        draggingId = null
        settlingId = tabId
        val startOffset = rawOffset
        rawOffset = 0f
        settleJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                if (reduceMotion) {
                    dragAnim.snapTo(0f)
                    liftAnim.snapTo(0f)
                    scaleAnim.snapTo(1f)
                } else {
                    dragAnim.snapTo(startOffset)
                    coroutineScope {
                        launch { dragAnim.animateTo(0f, FuanMotion.controlSpring()) }
                        launch { liftAnim.animateTo(0f, FuanMotion.controlSpring()) }
                        launch { scaleAnim.animateTo(1f, FuanMotion.controlSpring()) }
                    }
                }
            } finally {
                if (settlingId == tabId) {
                    settlingId = null
                }
            }
        }
    }

    fun clearImmediate(tabId: Int, scope: CoroutineScope) {
        if (elevatedTabId == tabId) {
            cancelActiveMotionJobs()
            armedId = null
            draggingId = null
            settlingId = null
            menuTabId = null
            droppingId = null
            previewOrder = null
            rawOffset = 0f
            filterResidual = 0f
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                dragAnim.snapTo(0f)
                liftAnim.snapTo(0f)
                scaleAnim.snapTo(1f)
            }
        }
    }

    fun cancelIfOwned(tabId: Int, scope: CoroutineScope, reduceMotion: Boolean) {
        if (armedId == tabId || draggingId == tabId) {
            cancelActiveMotionJobs()
            armedId = null
            draggingId = null
            previewOrder = null
            rawOffset = 0f
            filterResidual = 0f
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                dragAnim.snapTo(0f)
                if (reduceMotion) {
                    liftAnim.snapTo(0f)
                    scaleAnim.snapTo(1f)
                } else {
                    coroutineScope {
                        launch { liftAnim.animateTo(0f, FuanMotion.controlSpring()) }
                        launch { scaleAnim.animateTo(1f, FuanMotion.controlSpring()) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ElevatedTabOverlay(
    tab: TabItem,
    isCurrent: Boolean,
    closable: Boolean,
    shared: Boolean,
    width: Dp,
    palette: WindowChromePalette,
    xPxProvider: () -> Float,
    scaleProvider: () -> Float,
    liftPxProvider: () -> Float,
) {
    val pillShape = RoundedCornerShape(TabBarMetrics.RowHeight / 2)
    val fill = when {
        isCurrent -> palette.tabActiveFill
        palette.isDark -> FuanColors.ElevatedTabDark
        else -> FuanColors.ElevatedTabLight
    }
    val textColor = when {
        isCurrent -> palette.tabActiveText
        palette.isDark -> Color.White
        else -> FuanColors.InkBlack
    }
    val elevatedBorder = if (palette.isDark) Color.White.copy(alpha = 0.42f) else Color.White.copy(alpha = 0.95f)

    // 先 offset 定位，再 graphicsLayer 缩放，再 zOffset 浮起，确保完整 3D 胶囊整体移动不被父槽位裁切
    Box(
        Modifier
            .zIndex(20f)
            .offset { IntOffset(xPxProvider().roundToInt(), 0) }
            .width(width)
            .height(TabBarMetrics.RowHeight)
            .graphicsLayer {
                val s = scaleProvider()
                scaleX = s
                scaleY = s
            }
            .zOffset { liftPxProvider() }
            .clip(pillShape)
            .background(fill)
            .border(1.dp, elevatedBorder, pillShape)
            .vibrantEffect(Vibrant.None),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.padding(horizontal = if (closable) 44.dp else 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                tab.page.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = textColor,
                style = PicoTheme.typography.labelLarge,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (shared) {
                Spacer(Modifier.width(6.dp))
                Icon(
                    FuanIcons.Duplicate,
                    contentDescription = "这篇还有另一个标签",
                    modifier = Modifier.size(14.dp),
                    tint = if (isCurrent) palette.tabActiveText.copy(alpha = 0.65f) else textColor.copy(alpha = 0.68f),
                )
            }
        }
        if (closable) {
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 8.dp)
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(palette.tabCloseFill),
                contentAlignment = Alignment.Center,
            ) {
                Icon(FuanIcons.Close, contentDescription = null, modifier = Modifier.size(14.dp), tint = palette.tabCloseIcon)
            }
        }
    }
}

/**
 * 横向滚动内容两端的渐隐遮罩：越靠边的标签越淡，提示那一侧还有标签。
 *
 * 只在内容确实被切掉的那一侧淡出——滚到最左就没有左端渐隐，免得第一个标签看着被削掉一截。
 * 淡出的宽度随滚动位置淡入淡出，滚动到边界时不跳。
 *
 * [fade] 为 0 时完全不套遮罩。
 */
@Composable
private fun EdgeFade(scroll: ScrollState, fade: Dp, content: @Composable () -> Unit) {
    if (fade <= 0.dp) {
        content()
        return
    }
    val fadePx = with(LocalDensity.current) { fade.toPx() }
    // maxValue 在首次测量后才有值；没有可滚动的余量时两头都算到底，不淡出
    val left by animateFloatAsState(if (scroll.value > 0) 1f else 0f, label = "左端渐隐")
    val right by animateFloatAsState(if (scroll.value < scroll.maxValue) 1f else 0f, label = "右端渐隐")
    Box(
        Modifier
            .fillMaxSize()
            // DstIn 需要一个独立的图层，否则会把遮罩作用到窗口里此前画过的所有内容上
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val l = fadePx * left
                val r = fadePx * right
                if (l > 0f || r > 0f) {
                    drawRect(brush = edgeFadeBrush(size.width, l, r), blendMode = BlendMode.DstIn)
                }
            },
    ) { content() }
}

/**
 * 两端渐隐的遮罩画笔：在 `0…l` 与 `width-r…width` 两段里按 smoothstep 从全透明过渡到不透明。
 *
 * 用 smoothstep 而不是线性斜坡：线性斜坡在两端会有折角，看上去就是一道硬边；
 * 采样成多个色标比直接画两次渐变可靠，两端还能各自独立收放。
 */
private fun edgeFadeBrush(width: Float, leftPx: Float, rightPx: Float): Brush {
    val w = width.coerceAtLeast(1f)
    val sum = leftPx + rightPx
    val k = if (sum > w) w / sum else 1f
    val l = leftPx * k / w
    val r = rightPx * k / w
    val steps = 12
    val stops = Array(steps + 1) { i ->
        val x = i / steps.toFloat()
        val alpha = when {
            l > 0f && x < l -> smoothStep(x / l)
            r > 0f && x > 1f - r -> smoothStep((1f - x) / r)
            else -> 1f
        }
        x to Color.Black.copy(alpha = alpha)
    }
    return Brush.horizontalGradient(colorStops = stops)
}

private fun smoothStep(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}

@Composable
private fun BarButton(
    icon: ImageVector,
    label: String,
    palette: WindowChromePalette,
    enabled: Boolean = true,
    selected: Boolean = false,
    badgeDot: Boolean = false,
    onClick: () -> Unit,
) {
    val contentTint = when {
        selected -> palette.activePillContent
        enabled -> palette.primary
        else -> palette.disabled
    }
    val colors = when {
        selected -> IconButtonDefaults.iconButtonColors(
            containerColor = palette.activePillFill,
            contentColor = contentTint,
        )
        else -> IconButtonDefaults.iconButtonColors(
            containerColor = palette.controlFill,
            contentColor = contentTint,
        )
    }
    Box(contentAlignment = Alignment.Center) {
        IconButton(
            onClick = onClick,
            enabled = enabled,
            size = IconButtonDefaults.Small,
            colors = colors,
            modifier = Modifier.semantics { contentDescription = label },
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = contentTint)
        }
        if (badgeDot && !selected) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 6.dp, end = 6.dp)
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(FuanColors.aiAccent(palette.isDark), CircleShape)
                    .vibrantEffect(Vibrant.None),
            )
        }
    }
}

@Composable
private fun TabChip(
    state: ShellState,
    tab: TabItem,
    width: Dp,
    stepPx: Float,
    maxRubberPx: Float,
    palette: WindowChromePalette,
    controller: TabDragController,
    scope: CoroutineScope,
    reduceMotion: Boolean,
) {
    val isCurrent = tab.id == state.currentId
    val closable = isCurrent && state.tabs.size > 1
    val title = tab.page.title
    val isElevated = controller.isElevated(tab.id)
    val menuOpen = controller.menuTabId == tab.id

    val latestStepPx by rememberUpdatedState(stepPx)
    val latestMaxRubberPx by rememberUpdatedState(maxRubberPx)
    val latestReduceMotion by rememberUpdatedState(reduceMotion)
    val density = LocalDensity.current
    val neighborOffset = controller.neighborAnims[tab.id]?.value ?: 0f
    val hoverEnabled = !controller.isAnyBusy() && controller.menuTabId == null && !isElevated
    val pillShape = RoundedCornerShape(TabBarMetrics.RowHeight / 2)

    // 静止外层槽位：承载 pointerInput 与 Menu 锚点，永不平移、不缩放、不挂 zOffset
    Box(
        Modifier
            .width(width)
            .height(TabBarMetrics.RowHeight)
            .semantics {
                contentDescription = "标签：$title"
                onLongClick(label = "标签操作") {
                    controller.openMenu(tab.id, scope, latestReduceMotion)
                    true
                }
                onClick(label = "切换到这个标签") {
                    state.select(tab.id)
                    true
                }
            }
            .onSecondaryClick {
                controller.openMenu(tab.id, scope, latestReduceMotion)
            }
            .pointerInput(tab.id) {
                // 单击切换；全部采用长按抓起浮起后根据是否移动分流：移动则拖动重排，松手则保持浮起出菜单（docs/features/tab-actions.md）
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = true)
                    val slopPx = with(density) { TabBarDragLogic.SlopDp.dp.toPx() }
                    val dragStartSlopPx = with(density) { TabBarDragLogic.ArmDragStartSlopDp.dp.toPx() }
                    val longPressTimeout = TabBarDragLogic.LongPressMs
                    var handedOffToSettle = false
                    var openedMenuHere = false

                    try {
                        var accumX = 0f
                        var accumY = 0f
                        var releasedOrAborted = false
                        var timedOutToArmed = false
                        var enteredDrag = false
                        val startMs = System.currentTimeMillis()

                        while (true) {
                            val elapsed = System.currentTimeMillis() - startMs
                            val rem = (longPressTimeout - elapsed).coerceAtLeast(1L)
                            val event = withTimeoutOrNull(rem) { awaitPointerEvent() }
                            if (event == null) {
                                timedOutToArmed = true
                                break
                            }
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null) {
                                releasedOrAborted = true
                                break
                            }
                            val delta = change.positionChange()
                            accumX += delta.x
                            accumY += delta.y

                            if (!change.pressed) {
                                if (!change.isConsumed && hypot(accumX, accumY) <= slopPx) {
                                    state.select(tab.id)
                                }
                                releasedOrAborted = true
                                break
                            }

                            if (hypot(accumX, accumY) > slopPx) {
                                // 未满长按时滑出阈值，不消费事件，溢出时自然交给 horizontalScroll
                                releasedOrAborted = true
                                break
                            }
                        }

                        if (!releasedOrAborted && timedOutToArmed) {
                            controller.arm(tab.id, scope, latestReduceMotion)
                            var armedDx = 0f
                            var armedResidual = 0f
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                val (nextAccum, nextRes) = TabBarDragLogic.accumulateArmedDelta(
                                    rawDelta = change.positionChange().x,
                                    residual = armedResidual,
                                    accumulated = armedDx,
                                )
                                armedDx = nextAccum
                                armedResidual = nextRes
                                change.consume()
                                if (!change.pressed) {
                                    openedMenuHere = true
                                    controller.openMenu(tab.id, scope, latestReduceMotion)
                                    break
                                }
                                if (abs(armedDx) > dragStartSlopPx) {
                                    enteredDrag = true
                                    break
                                }
                            }
                        }

                        if (enteredDrag) {
                            controller.beginDrag(tab.id, state, scope, latestReduceMotion)
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                val dx = change.positionChange().x
                                change.consume()
                                if (dx != 0f) {
                                    controller.applyRawDelta(
                                        rawDelta = dx,
                                        state = state,
                                        scope = scope,
                                        stepPx = latestStepPx,
                                        maxRubberPx = latestMaxRubberPx,
                                        reduceMotion = latestReduceMotion,
                                    )
                                }
                                if (!change.pressed) break
                            }
                            handedOffToSettle = true
                            controller.finishDrag(tab.id, state, scope, latestReduceMotion)
                        }
                    } finally {
                        if (!handedOffToSettle && !openedMenuHere && controller.menuTabId != tab.id) {
                            controller.cancelIfOwned(tab.id, scope, latestReduceMotion)
                        }
                    }
                }
            },
    ) {
        // 底层胶囊只做 Z=0 让位平移；正由顶层 ElevatedTabOverlay 浮起展示时隐藏自身避免重影
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationX = neighborOffset
                    alpha = if (isElevated) 0f else 1f
                }
                .clip(pillShape)
                .background(if (isCurrent) palette.tabActiveFill else palette.tabInactiveFill)
                .spatialHoverEffect(enabled = hoverEnabled),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                Modifier.padding(horizontal = if (closable) 44.dp else 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (isCurrent) palette.tabActiveText else palette.tabInactiveText,
                    style = PicoTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (state.isShared(tab)) {
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        FuanIcons.Duplicate,
                        contentDescription = "这篇还有另一个标签",
                        modifier = Modifier.size(14.dp),
                        tint = if (isCurrent) palette.tabActiveText.copy(alpha = 0.65f) else palette.secondary,
                    )
                }
            }
            if (closable) {
                Box(
                    Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 4.dp)
                        .size(40.dp)
                        .clip(CircleShape)
                        .spatialHoverEffect(enabled = !isElevated)
                        .semantics { contentDescription = "关闭标签页" }
                        .clickable {
                            controller.clearImmediate(tab.id, scope)
                            state.close(tab.id)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(palette.tabCloseFill),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(FuanIcons.Close, contentDescription = null, modifier = Modifier.size(14.dp), tint = palette.tabCloseIcon)
                    }
                }
            }
        }
        if (menuOpen) {
            TabMenu(
                state = state,
                tab = tab,
                onDismiss = { controller.dismissMenu(tab.id, scope, reduceMotion) },
                onClearImmediate = { controller.clearImmediate(tab.id, scope) },
            )
        }
    }
}

/** 长按菜单（tab-actions.md）：不可用项置灰，不隐藏。 */
@Composable
private fun TabMenu(
    state: ShellState,
    tab: TabItem,
    onDismiss: () -> Unit,
    onClearImmediate: () -> Unit,
) {
    val single = state.tabs.size <= 1
    val page = tab.page
    val navigator = LocalSpatialNavigator.current
    val canvasPath = page.currentPath?.takeIf { page.isCanvas }
    CompositionLocalProvider(LocalDisableAlpha provides 0.3f) {
        Menu(onDismissRequest = onDismiss) {
        Item("在右侧打开同一篇", FuanIcons.Duplicate) { onDismiss(); state.duplicate(tab.id) }
        Item("移到新窗口", FuanIcons.NewWindow, enabled = !single) { onClearImmediate(); state.moveToNewWindow(tab.id) }
        if (canvasPath != null) {
            Item("在桌面沙盘中打开", PicoIcons.Outlined.Cube) {
                onDismiss()
                state.repo.flushAll()
                Fuan.openTabletopWindow(navigator, canvasPath)
            }
        }
        HorizontalDivider()
        Item("加入画布…", FuanIcons.CanvasGrid, enabled = page.isNote) { onDismiss(); state.addToCanvas(tab.id) }
        Item("在星图中定位", FuanIcons.Sparkles, enabled = !page.isCanvas) { onDismiss(); state.locateInStarMap(tab.id) }
        Item("在侧栏中显示", FuanIcons.Sidebar, enabled = page.currentPath != null && !state.comparing) { onDismiss(); state.revealInSidebar(tab.id) }
        Item("复制双链", com.fuan.notes.ui.common.LinkIcon, enabled = page.isNote) { onDismiss(); state.copyLink(tab.id) }
        HorizontalDivider()
        Item("关闭标签页", FuanIcons.Close, enabled = !single, destructive = true) { onClearImmediate(); state.close(tab.id) }
            Item("关闭其他标签页", FuanIcons.Close, enabled = !single, destructive = true) { onClearImmediate(); state.closeOthers(tab.id) }
        }
    }
}

@Composable
internal fun Item(label: String, icon: ImageVector? = null, enabled: Boolean = true, destructive: Boolean = false, onClick: () -> Unit) {
    val color = when {
        !enabled -> PicoTheme.colorScheme.labelQuaternary
        destructive -> PicoTheme.colorScheme.error
        else -> PicoTheme.colorScheme.labelPrimary
    }
    MenuItem(
        title = { Text(label, color = color) },
        leadingIcon = icon?.let { { Icon(it, contentDescription = null, modifier = Modifier.size(18.dp), tint = color) } },
        onClick = if (enabled) onClick else ({}),
    )
}

/** 对照中「同时显示 N 篇」：向上弹出 2…min(5, 标签数)，当前篇数选中态（AVP 用 popover 向上，避开 3D 排布的页）。 */
@Composable
private fun ColumnsButton(state: ShellState, barPalette: WindowChromePalette, popupPalette: WindowChromePalette) {
    var open by remember { mutableStateOf(false) }
    val popupShape = RoundedCornerShape(20.dp)
    Box {
        IconButton(
            onClick = { open = !open },
            size = IconButtonDefaults.Small,
            colors = if (barPalette.isPaper) IconButtonDefaults.iconButtonColors(
                containerColor = barPalette.controlFill,
                contentColor = barPalette.primary,
            ) else IconButtonDefaults.iconButtonColors(),
            modifier = Modifier.semantics { contentDescription = "同时显示 ${state.shownColumns} 篇" },
        ) { Text("${state.shownColumns}", style = PicoTheme.typography.labelLarge) }
        if (open) {
            com.pico.spatial.ui.design.windows.SpatialPopup(
                onDismissRequest = { open = false },
                popupPositionProvider = com.pico.spatial.ui.design.windows.rememberSpatialPopupPositionProvider(
                    com.pico.spatial.ui.design.windows.popup.HorizontalPlacement.center(),
                    com.pico.spatial.ui.design.windows.popup.VerticalPlacement.above((-16).dp),
                ),
                cornerRadius = 20.dp,
                defaultMinWidth = Dp.Unspecified,
                defaultMinHeight = Dp.Unspecified,
            ) {
                val popupBg = popupPalette.popupSurface ?: Color.Transparent
                val popupBorder = if (popupPalette.popupSurface != null) popupPalette.popupBorder else Color.Transparent
                val popupMod = Modifier
                    .clip(popupShape)
                    .background(popupBg, popupShape)
                    .border(1.dp, popupBorder, popupShape)
                    .then(if (popupPalette.popupSurface != null) Modifier.vibrantEffect(Vibrant.None) else Modifier)
                CompositionLocalProvider(LocalDisableAlpha provides 0.3f) {
                    androidx.compose.foundation.layout.Column(popupMod.padding(20.dp)) {
                        Text("同时显示", style = PicoTheme.typography.titleSmall, color = popupPalette.primary)
                        androidx.compose.foundation.layout.Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (n in 2..minOf(CompareMetrics.MaxColumns, state.tabs.size)) {
                                val selected = n == state.shownColumns
                                com.pico.spatial.ui.design.Button(
                                    onClick = { state.columns = n; open = false },
                                    colors = if (selected) com.pico.spatial.ui.design.ButtonDefaults.buttonColors(
                                        containerColor = popupPalette.activePillFill,
                                        contentColor = popupPalette.activePillContent,
                                    ) else com.pico.spatial.ui.design.ButtonDefaults.buttonColors(
                                        containerColor = popupPalette.controlFill,
                                        contentColor = popupPalette.primary,
                                    ),
                                    modifier = Modifier.semantics { contentDescription = "$n 篇" },
                                ) { Text("$n 篇") }
                            }
                        }
                    }
                }
            }
        }
    }
}
