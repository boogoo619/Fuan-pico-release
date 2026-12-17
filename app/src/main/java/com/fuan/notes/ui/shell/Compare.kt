package com.fuan.notes.ui.shell

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.fuan.notes.ui.note.NotePalette
import com.pico.spatial.ui.foundation.effect3d.rotate3D
import com.pico.spatial.ui.foundation.geometry.Rotation3D
import com.pico.spatial.ui.foundation.geometry.RotationAxis3D
import com.pico.spatial.ui.foundation.layout.zOffset
import com.pico.spatial.ui.platform.resize.SpatialContainerUtils
import kotlin.math.abs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt
import androidx.compose.runtime.setValue
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/**
 * 并排对照（docs/features/side-by-side-compare.md）。数值与 AVP `ShellView` 一致，页间距见 PageSpacing；
 * 每页最小 400、进入单页初宽上限 680、两侧露边 90、窗口最宽 2700（PICO 规范上限也是 2700 dp）、相邻页夹角 ≤ 14°（最外侧约 20°）。
 */
object CompareMetrics {
    const val MaxColumns = 5
    val MinColumn = 400.dp
    val MaxEntryColumn = 680.dp
    val Peek = 90.dp
    val MaxWindow = 2700.dp
    const val StepDegrees = 14.0

    fun step(n: Int): Double = min(StepDegrees, 40.0 / max(n - 1, 1))

    /**
     * 相邻页之间的间距（dp），相邻页中心距 = 页宽 + PageSpacing；页面上方离窗口上边也留这么多（规格「留白」）。
     * 页按圆弧转向用户后，投影到窗口上的可见间距与它接近，外侧一对因前凸更多被透视放大约 25%（32 dp 时 5 篇实测为 41/33/32/41 dp）。
     * 取 28 dp，让 2–5 篇的可见间距都落在 24–40 dp。
     */
    val PageSpacing = 28.dp

    val MinHeight = 360.dp
    val MaxHeight = 1800.dp
    val EntryHeightIncrease = 72.dp
    val ToolbarClearance = 64.dp
    // 模拟器测得视距约 990 dp。按更近的视距预留工具栏空间。
    private const val ToolbarViewDistance = 800f

    fun minimumWindowWidth(n: Int, tabCount: Int) = fittedWindowWidth(MinColumn, n, tabCount)

    /** 进入对照时的单页目标宽：窄窗沿用原宽，宽窗封顶至舒适对照宽，避免把单窗大留白按篇数倍乘。 */
    fun entryPageWidth(noteWidth: Dp): Dp = noteWidth.coerceAtMost(MaxEntryColumn)

    /** 进入对照时的目标窗口宽：按封顶后的单页宽计算，且不窄于进入前窗口宽、不超过平台上限。 */
    fun entryWindowWidth(noteWidth: Dp, windowWidth: Dp, n: Int, tabCount: Int): Dp =
        maxOf(windowWidth, fittedWindowWidth(entryPageWidth(noteWidth), n, tabCount))
            .coerceAtMost(MaxWindow)

    fun fittedWindowWidth(page: Dp, n: Int, tabCount: Int) =
        windowWidth(maxOf(page, MinColumn), n, tabCount).coerceAtMost(MaxWindow)

    /** 最外侧可见页面中心最多超过正常排布一页。 */
    fun visiblePageRadius(n: Int, overflow: Boolean): Float = (n - 1) / 2f + (if (overflow) 1f else 0f)

    fun bottomPadding(height: Dp, page: Dp, n: Int, overflow: Boolean): Dp {
        val pitch = (page + PageSpacing).value
        val arc = CompareArc(pitch, step(n))
        val depth = arc.edgeDepth(pitch * visiblePageRadius(n, overflow), page.value)
        // 将工具栏上沿反投影到页面最前端，确保浮起部分也留出空间。
        return ToolbarClearance + maxOf(0.dp, height / 2 - ToolbarClearance) * (depth / ToolbarViewDistance)
    }

    /** 相邻页中心距 = 页宽 + spacing(n)。 */
    fun spacing(@Suppress("UNUSED_PARAMETER") n: Int): Dp = PageSpacing

    /** 每页宽 → 窗口宽。两侧露边与透视系数 k 有关（见 perspectiveK），窗口宽要把它算进去，否则页会被挤到中间。 */
    fun windowWidth(page: Dp, n: Int, tabCount: Int): Dp {
        val margin = if (tabCount > n) Peek else 0.dp
        val k = perspectiveK(n, page.value)
        return (page * n + spacing(n) * (n - 1) + margin * 2 + SideGap * 2) / (1f - k)
    }

    /** 窗口宽 → 每页宽（windowWidth 的反算，k 随页宽变化，迭代求解）。 */
    fun pageWidth(window: Dp, n: Int, tabCount: Int): Dp {
        val margin = if (tabCount > n) Peek else 0.dp
        var page = window / max(n, 1)
        repeat(6) {
            val k = perspectiveK(n, page.value)
            page = (window * (1f - k) - margin * 2 - SideGap * 2 - spacing(n) * (n - 1)) / max(n, 1)
        }
        return page
    }

    /**
     * 透视系数 k：最外侧页前凸后按透视投影放大，投影超出窗口会被裁，所以两侧要留露边，每侧 W/2·k + SideGap。
     * k = f / (D − f)，f 为最外侧页的前凸深度（dp），D 为 ViewDistanceDp。
     */
    fun perspectiveK(n: Int, page: Float): Float {
        val f = CompareArc(page + spacing(n).value, step(n)).outerDepth(n, page)
        return f / max(ViewDistanceDp - f, 1f)
    }

    /**
     * 透视系数用的视距（dp），只用来定两侧露边，是调出来的值，不是真实视距。
     * 模拟器实测真实视距约 990 dp（截图 0.756 px/dp、焦距 750 px），
     * 但 perspectiveK 的露边公式 W/2·k 偏保守，按 1000 dp 算 5 篇时每侧要留 400 dp 以上；取 2188 时外侧页仍完整不被裁。
     */
    const val ViewDistanceDp = 2188f

    /** 两侧露边里除透视外的固定余量（dp）。 */
    val SideGap = 12.dp
}

/**
 * 圆弧几何（AVP `CompareArc`）：用户在圆心，第 k 页转角 θ = k·step，摆在圆上并转向圆心；
 * tan(step/2) = pitch/(2R) 时相邻页边缘相接。整体前移 lift，接缝不退到窗口平面后面被裁。
 */
class CompareArc(private val pitch: Float, stepDegrees: Double) {
    private val step = Math.toRadians(stepDegrees)
    private val radius = (pitch / (2 * tan(step / 2))).toFloat()
    private val lift = (radius * (1 / cos(step / 2) - 1)).toFloat() + 6f

    /** 页中心离视口中心的水平距离 → (绕 Y 的角度（度）, x 位移, 向前的 z 位移)。 */
    fun pose(x: Float): Triple<Float, Float, Float> {
        val theta = x / pitch * step
        return Triple((-Math.toDegrees(theta)).toFloat(), (radius * sin(theta)).toFloat() - x, (radius * (1 - cos(theta))).toFloat() + lift)
    }

    /** 一排 n 页时最外侧页外缘向前凸出多少。 */
    fun outerDepth(n: Int, page: Float): Float {
        return edgeDepth(pitch * (n - 1) / 2f, page)
    }

    fun edgeDepth(x: Float, page: Float): Float {
        val (deg, _, dz) = pose(x)
        return dz + page / 2 * abs(sin(Math.toRadians(deg.toDouble()))).toFloat()
    }
}

/** 进入 / 退出对照时改窗口尺寸（PICO `SpatialContainerUtils.resizeCurrentWindowContainer`，单位像素）。 */
internal fun resizeWindow(context: Context, density: Float, width: Dp, height: Dp) {
    val ok = SpatialContainerUtils.resizeCurrentWindowContainer(context, (width.value * density).roundToInt(), (height.value * density).roundToInt())
    android.util.Log.i("FuanCompare", "resize ${width} x ${height} -> $ok")
}

/** 并排对照期间的手势与焦点分层规则（纯逻辑，供单测验证）。 */
internal object CompareInteractionPolicy {
    /** 仅在标签溢出且当前未处于编辑态时允许横向圆弧滑动，避免与编辑选字/表格横滚争抢。 */
    fun arcScrollEnabled(overflow: Boolean, anyEditing: Boolean): Boolean = overflow && !anyEditing

    /** 任一页处于编辑态时，其余非当前页锁定焦点与交互。 */
    fun pageFocusLocked(isCurrent: Boolean, anyEditing: Boolean): Boolean = anyEditing && !isCurrent

    /** 仅在非编辑态点击或滚动非当前页时切换激活页。 */
    fun shouldSelectOnInteract(isCurrent: Boolean, anyEditing: Boolean): Boolean = !anyEditing && !isCurrent
}

/**
 * 对照中的一排页：横向滚动、按页吸附，每页按它在视口里的实时位置转向用户。
 * 当前页加描边；非编辑态点/滚任意页切换为当前页，编辑态锁死当前页焦点。
 */
@Composable
internal fun CompareRow(
    state: ShellState,
    page: @Composable (tab: TabItem, interactionLocked: Boolean, onUserInteract: () -> Unit) -> Unit,
) {
    val density = LocalDensity.current.density
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // PICO 窗口会裁掉超出左右边界的内容（visionOS 只裁纵深）：外侧页前凸后按透视投到边界外，两侧要多留一点
    BoxWithConstraints(Modifier.padding(top = CompareMetrics.PageSpacing)) {
        val n = state.shownColumns
        // 两侧露边由透视系数决定（与 CompareMetrics.windowWidth 同一公式），窗口宽与页宽由此对齐
        val pageW = CompareMetrics.pageWidth(maxWidth, n, state.tabs.size)
        val k = CompareMetrics.perspectiveK(n, pageW.value)
        val side = maxOf(ShellMetrics.Inset, (maxWidth.value / 2f * k + CompareMetrics.SideGap.value).dp)
        CompareSides(side, state, page, density, scope)
    }
}

@Composable
private fun CompareSides(
    side: Dp,
    state: ShellState,
    page: @Composable (tab: TabItem, interactionLocked: Boolean, onUserInteract: () -> Unit) -> Unit,
    density: Float,
    scope: kotlinx.coroutines.CoroutineScope,
) {
    BoxWithConstraints(Modifier.padding(horizontal = side)) {
        val n = state.shownColumns
        val count = state.tabs.size
        val overflow = count > n
        val margin = if (overflow) CompareMetrics.Peek else 0.dp
        val inner = maxWidth - margin * 2
        val pageWidth = ((inner - CompareMetrics.spacing(n) * (n - 1)) / n).coerceAtLeast(1.dp)
        val bottom = CompareMetrics.bottomPadding(maxHeight + CompareMetrics.PageSpacing, pageWidth, n, overflow)
        val visibleRadius = CompareMetrics.visiblePageRadius(n, overflow)
        val pitchPx = (pageWidth + CompareMetrics.spacing(n)).value * density
        val arc = CompareArc(pitchPx, CompareMetrics.step(n))
        val maxScroll = (count - n).coerceAtLeast(0).toFloat()
        // 横向滚动：不用 LazyRow（它会裁掉转向用户、伸出视口的部分，AVP 用 scrollClipDisabled），自己按滚动量摆位置
        val offset = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(0f) }
        // 列数或篇数变化后，原来的滚动位置可能超出新的最大滚动量（如 3 列滚到末尾后改成 5 列），要夹回范围内，否则整排向一侧偏移
        LaunchedEffect(maxScroll) { if (offset.value > maxScroll || offset.value < 0f) offset.snapTo(offset.value.coerceIn(0f, maxScroll)) }
        val scrollable = androidx.compose.foundation.gestures.rememberScrollableState { delta ->
            val next = (offset.value - delta / pitchPx).coerceIn(0f, maxScroll)
            val used = offset.value - next
            scope.launch { offset.snapTo(next) }
            used * pitchPx
        }
        fun firstVisible() = offset.value.roundToInt().coerceIn(0, count - n)
        fun settle() = scope.launch { offset.animateTo(firstVisible().toFloat()) }

        // 顶部标签点了一个看不见的标签：滚到它
        LaunchedEffect(state.currentId, n, count) {
            val i = state.tabs.indexOfFirst { it.id == state.currentId }
            val first = firstVisible()
            val target = when {
                i < 0 -> first
                i < first -> i
                i >= first + n -> i - n + 1
                else -> first
            }
            if (target != first) offset.animateTo(target.toFloat().coerceIn(0f, maxScroll))
        }

        val anyEditing = state.page?.editing == true
        Box(
            Modifier
                .fillMaxHeight()
                .padding(bottom = bottom)
                .scrollable(
                    state = scrollable,
                    orientation = androidx.compose.foundation.gestures.Orientation.Horizontal,
                    enabled = CompareInteractionPolicy.arcScrollEnabled(overflow, anyEditing),
                )
                .pointerInput(n, count, overflow) {
                    // 松手后按页吸附；滚走了当前页时激活离它最近的可见页（编辑中不改、不抢横向手势）
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        do { val e = awaitPointerEvent(PointerEventPass.Initial) } while (e.changes.any { it.pressed })
                        if (overflow && state.page?.editing != true) {
                            settle()
                            val first = firstVisible()
                            val i = state.tabs.indexOfFirst { it.id == state.currentId }
                            val clamped = i.coerceIn(first, first + n - 1)
                            if (clamped != i && clamped in state.tabs.indices) state.select(state.tabs[clamped].id)
                        }
                    }
                }
                .pointerInput(n, count, overflow) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Final)
                            if (ev.type == PointerEventType.Scroll && overflow && state.page?.editing != true) {
                                val change = ev.changes.firstOrNull() ?: continue
                                if (change.isConsumed) continue
                                val dy = change.scrollDelta.y
                                val dx = change.scrollDelta.x
                                val delta = if (abs(dx) > abs(dy)) dx else dy
                                if (abs(delta) > 1e-4f) {
                                    val target = (offset.value + delta * 0.45f).coerceIn(0f, maxScroll)
                                    scope.launch {
                                        offset.snapTo(target)
                                        settle()
                                    }
                                    ev.changes.forEach { it.consume() }
                                }
                            }
                        }
                    }
                },
        ) {
            state.tabs.forEachIndexed { index, tab ->
                key(tab.id) {
                    val visible by remember(index, n, visibleRadius) {
                        derivedStateOf { abs(index - offset.value - (n - 1) / 2f) <= visibleRadius }
                    }
                    if (visible) {
                        val shape = RoundedCornerShape(ShellMetrics.WindowRadius - ShellMetrics.Inset)
                        val current = tab.id == state.currentId
                        val interactionLocked = CompareInteractionPolicy.pageFocusLocked(current, anyEditing)
                        val onInteract: () -> Unit = {
                            if (CompareInteractionPolicy.shouldSelectOnInteract(tab.id == state.currentId, state.page?.editing == true)) {
                                state.select(tab.id)
                            }
                        }
                        // 页中心离可见区中心的距离（像素），滚动中实时变化
                        fun center() = (index - offset.value - (n - 1) / 2f) * pitchPx
                        Box(
                            Modifier
                                .padding(start = margin)
                                .width(pageWidth)
                                .fillMaxHeight()
                                .graphicsLayer {
                                    translationX = (index - offset.value) * pitchPx + arc.pose(center()).second
                                    // 伸进两侧露边区的部分渐隐
                                    val edge = abs(center()) - (inner.value * density - pageWidth.value * density) / 2f
                                    alpha = if (overflow && edge > 0) (1f - edge / (pageWidth.value * density)).coerceIn(0.1f, 1f) else 1f
                                }
                                // zOffset 必须在 rotate3D 外层：放在内层时位移沿「转过之后」的法线，
                                // 外侧页（转角大）会被同时往中心方向推 dz·sinθ，挤掉与内侧相邻页的间距。
                                .zOffset { arc.pose(center()).third }
                                .rotate3D { Rotation3D(arc.pose(center()).first, RotationAxis3D.Y) }
                                .clip(shape)
                                .background(NotePalette.of(state.display.theme).background ?: Color.Black.copy(alpha = 0.06f), shape)
                                .then(if (current) Modifier.border(2.dp, Color.White.copy(alpha = 0.9f), shape) else Modifier)
                                .pointerInput(tab.id) {
                                    // 在 Initial 阶段只看不吃：非编辑态点击/滚动切当前页，链接与控件照常响应
                                    awaitPointerEventScope {
                                        while (true) {
                                            val event = awaitPointerEvent(PointerEventPass.Initial)
                                            if (event.type == PointerEventType.Press || event.type == PointerEventType.Scroll) {
                                                onInteract()
                                            }
                                        }
                                    }
                                },
                        ) { page(tab, interactionLocked, onInteract) }
                    }
                }
            }
        }
    }
}

/** 并排对照期间外壳会隐藏左侧 Subwindow 并保留其开关状态；退出对照恢复主窗尺寸后自动复原。 */
@Composable
internal fun CompareWiring(state: ShellState, windowSize: DpSize, noteWidth: Dp) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val configuration = LocalConfiguration.current
    val latestMeasured = rememberUpdatedState(windowSize)
    val latestSystem = rememberUpdatedState(DpSize(configuration.screenWidthDp.dp, configuration.screenHeightDp.dp))
    var before by remember { mutableStateOf<DpSize?>(null) }
    var entryPageWidth by remember { mutableStateOf(0.dp) }
    var previousColumns by remember { mutableStateOf(0) }
    var previousOverflow by remember { mutableStateOf(false) }

    state.toggleCompare = toggle@{ cols ->
        state.tabs.forEach {
            it.page.dismissTransientViewer()
            it.page.editor?.webHost?.captureViewState()
        }
        state.repo.flushAll()
        if (state.comparing) {
            state.compareRestoreSize = before
            return@toggle
        }
        if (state.tabs.size < 2 || windowSize.width <= 0.dp || windowSize.height <= 0.dp) return@toggle
        cols?.let { state.columns = it }
        before = windowSize
        entryPageWidth = noteWidth
        previousColumns = 0
        state.page?.editing = false
        state.comparing = true
    }

    val restore = state.compareRestoreSize
    val columns = state.shownColumns
    val overflow = state.tabs.size > columns
    LaunchedEffect(state.comparing, columns, overflow, restore) {
        val original = before ?: return@LaunchedEffect
        if (!state.comparing || restore != null) return@LaunchedEffect
        if (columns < 2) {
            state.compareRestoreSize = original
            return@LaunchedEffect
        }
        val measured = latestMeasured.value
        val entering = previousColumns == 0
        val effectiveTabCount = columns + if (overflow) 1 else 0
        val width = if (entering) {
            CompareMetrics.entryWindowWidth(entryPageWidth, original.width, columns, effectiveTabCount)
        } else {
            val page = CompareMetrics.pageWidth(
                measured.width, previousColumns, previousColumns + if (previousOverflow) 1 else 0,
            )
            CompareMetrics.fittedWindowWidth(page, columns, effectiveTabCount)
        }
        val height = if (entering) {
            (original.height + CompareMetrics.EntryHeightIncrease).coerceIn(CompareMetrics.MinHeight, CompareMetrics.MaxHeight)
        } else measured.height
        withFrameNanos { }
        resizeWindow(context, density, width, height)
        previousColumns = columns
        previousOverflow = overflow
    }

    LaunchedEffect(restore) {
        if (restore == null) return@LaunchedEffect
        withFrameNanos { }
        resizeWindow(context, density, restore.width, restore.height)
        val restored = withTimeoutOrNull(1200) {
            snapshotFlow { latestSystem.value }.first {
                abs(it.width.value - restore.width.value) <= 1f && abs(it.height.value - restore.height.value) <= 1f
            }
        }
        if (restored == null) {
            android.util.Log.w("FuanCompare", "Timed out waiting for $restore, system size ${latestSystem.value}")
        }
        state.comparing = false
        state.compareRestoreSize = null
        before = null
    }
}
