package com.fuan.notes.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.fuan.notes.ui.note.WindowChromePalette
import com.pico.spatial.ui.design.LocalDisableAlpha
import com.pico.spatial.ui.foundation.geometry.DpOffset3D
import com.pico.spatial.ui.foundation.geometry.NormalizedPoint3D
import com.pico.spatial.ui.foundation.layout.zOffset
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.vibrantEffect
import com.pico.spatial.ui.foundation.window.Augment
import com.pico.spatial.ui.foundation.window.AugmentContentAlignment
import com.pico.spatial.ui.platform.Material

/**
 * 三段式同心悬浮胶囊底栏共用设计标尺（笔记底栏与无限画布底栏统一）：
 * - 每座玻璃岛：高 64 dp、满胶囊圆角 32 dp、四边等距内边距 8 dp、`Material.Thick` 玻璃材质；
 * - 内部全行控件统一高 48 dp、圆角 24 dp，满足 R_outer(32) - padding(8) == R_inner(24)，
 *   首尾按钮注视高亮胶囊与玻璃边缘在任意角度恒定保持 8 dp 同心环；
 * - 组内按钮间距 4 dp（严格小于 8 dp 边沿留白），岛间透明缝隙 12 dp（1 : 2 : 3 呼吸节奏）；
 * - 外层透明 Augment 对齐 PICO 官方 Toolbar 标准位：水平居中整窗（x = 0 dp）、垂直骑跨下缘（y = 0 dp）、前浮 Z = 16 dp。
 */
internal object FloatingToolbarTokens {
    val BarHeight = 64.dp
    val BarRadius = 32.dp
    val BarPadding = 8.dp
    val ActionHeight = 48.dp
    val ActionRadius = 24.dp
    val LabelHorizontalPadding = 16.dp
    val LabelIconSize = 18.dp
    val LabelIconGap = 6.dp
    val IconSize = 20.dp
    val MicIconSize = 22.dp
    val ItemGap = 4.dp
    val IslandGap = 12.dp
    val BottomOffset = 0.dp
    val ForwardOffset = 16.dp
    val PanelGap = 12.dp
    /** 锚定在 48 dp 按钮上方的弹层垂直间距：8 dp（岛上边距）+ 12 dp（视觉缝隙）= 20 dp。 */
    val PopupAboveButtonGap = BarPadding + PanelGap
    val WindowMargin = 16.dp
}

/** 透明底栏 Augment：整窗水平居中、骑跨窗口下缘（y = 0 dp）、前浮 16 dp。 */
@Composable
internal fun FloatingToolbarAugment(
    focusable: Boolean = false,
    content: @Composable () -> Unit,
) {
    Augment(
        anchor = NormalizedPoint3D.BottomFront,
        alignment = AugmentContentAlignment.Center,
        offset = DpOffset3D(0.dp, FloatingToolbarTokens.BottomOffset, FloatingToolbarTokens.ForwardOffset),
        enableMaterialBackground = false,
        focusable = focusable,
        cornerRadius = 0.dp,
        content = content,
    )
}

/** 单座胶囊岛：高 64 dp、圆角 32 dp（满胶囊）、四边等距内边距 8 dp、组内间距 4 dp；随 [palette] 切换厚玻璃或纸色面。 */
@Composable
internal fun FloatingToolbarIsland(
    palette: WindowChromePalette? = null,
    content: @Composable RowScope.() -> Unit,
) {
    // 透明 Augment + backgroundMaterial 下，子按钮若因 LocalDisableAlpha=0.3 建离屏 graphicsLayer
    // 会与玻璃材质合成丢失对比度；将离屏 alpha 保持为 1，禁用态由前景色显式淡化。
    // backgroundMaterial 固定常驻节点链，避免切深色/毛玻璃时动态拆装导致底层渲染节点重建。
    val paper = palette?.barSurface
    val border = if (paper != null) palette.barBorder else Color.Transparent
    val surface = Modifier
        .clip(CircleShape)
        .backgroundMaterial(style = Material.Thick)
        .background(paper ?: Color.Transparent, CircleShape)
        .border(1.dp, border, CircleShape)
        .then(if (paper != null) Modifier.vibrantEffect(Vibrant.None) else Modifier)
    CompositionLocalProvider(LocalDisableAlpha provides 1f) {
        Row(
            Modifier
                .height(FloatingToolbarTokens.BarHeight)
                .then(surface)
                .padding(FloatingToolbarTokens.BarPadding),
            horizontalArrangement = Arrangement.spacedBy(FloatingToolbarTokens.ItemGap),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/**
 * 中央 64 × 64 dp AI 麦克风正圆岛：
 * 玻璃态下将 Material.Thick 玻璃底与 48 × 48 dp 实心麦克风按钮拆成同级兄弟层（微浮 1 dp + Vibrant.None）防透字；
 * 纸张态下外圆随 [palette] 切换为对应纸色/曜石色面，保持三岛一体。
 */
@Composable
internal fun CenterMicIsland(
    palette: WindowChromePalette? = null,
    content: @Composable () -> Unit,
) {
    val paper = palette?.barSurface
    CompositionLocalProvider(LocalDisableAlpha provides 1f) {
        Box(Modifier.size(FloatingToolbarTokens.BarHeight), contentAlignment = Alignment.Center) {
            val border = if (paper != null) palette.barBorder else Color.Transparent
            val ringModifier = Modifier
                .matchParentSize()
                .clip(CircleShape)
                .backgroundMaterial(style = Material.Thick)
                .background(paper ?: Color.Transparent, CircleShape)
                .border(1.dp, border, CircleShape)
                .then(if (paper != null) Modifier.vibrantEffect(Vibrant.None) else Modifier)
            Box(ringModifier)
            Box(
                Modifier
                    .size(FloatingToolbarTokens.ActionHeight)
                    .zOffset { 1.dp.toPx() }
                    .vibrantEffect(Vibrant.None),
                contentAlignment = Alignment.Center,
            ) {
                content()
            }
        }
    }
}

/**
 * 将左、中、右三座岛排在同一透明容器内：
 * - [center] 非空时，中岛严格落在容器水平中线（即窗口中线），左右两岛各自以 12 dp 透明缝隙紧贴中岛两侧；
 * - [center] 为 null 时退场为居中双岛（无幽灵对称留白，仅靠 [FloatingToolbarTokens.IslandGap] 隔开）或单侧单岛。
 */
@Composable
internal fun CenteredThreeIslands(
    left: (@Composable () -> Unit)?,
    center: (@Composable () -> Unit)?,
    right: (@Composable () -> Unit)?,
) {
    if (center == null) {
        if (left == null && right == null) return
        if (left == null) {
            right?.invoke()
            return
        }
        if (right == null) {
            left()
            return
        }
        val gapPx = with(LocalDensity.current) { FloatingToolbarTokens.IslandGap.roundToPx() }
        Layout(
            contents = listOf(left, right),
        ) { (l, r), constraints ->
            val loose = constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity, minHeight = 0)
            val lp = l.firstOrNull()?.measure(loose)
            val rp = r.firstOrNull()?.measure(loose)
            val lw = lp?.width ?: 0
            val rw = rp?.width ?: 0
            val h = maxOf(lp?.height ?: 0, rp?.height ?: 0)
            val totalW = if (lp != null && rp != null) lw + gapPx + rw else lw + rw
            layout(totalW, h) {
                if (lp != null && rp != null) {
                    lp.place(0, (h - lp.height) / 2)
                    rp.place(lw + gapPx, (h - rp.height) / 2)
                } else {
                    lp?.place((totalW - lw) / 2, (h - lp.height) / 2)
                    rp?.place((totalW - rw) / 2, (h - rp.height) / 2)
                }
            }
        }
        return
    }
    if (left == null && right == null) {
        center()
        return
    }
    val gapPx = with(LocalDensity.current) { FloatingToolbarTokens.IslandGap.roundToPx() }
    Layout(
        contents = listOf(
            { if (left != null) left() },
            center,
            { if (right != null) right() },
        ),
    ) { (l, c, r), constraints ->
        val loose = constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity, minHeight = 0)
        val lp = l.firstOrNull()?.measure(loose)
        val cp = c.first().measure(loose)
        val rp = r.firstOrNull()?.measure(loose)
        val lw = lp?.width ?: 0
        val rw = rp?.width ?: 0
        val side = maxOf(lw, rw)
        val h = maxOf(lp?.height ?: 0, cp.height, rp?.height ?: 0)
        val totalW = cp.width + if (side > 0) (side + gapPx) * 2 else 0
        val centerX = (totalW - cp.width) / 2
        layout(totalW, h) {
            lp?.place(centerX - gapPx - lw, (h - lp.height) / 2)
            cp.place(centerX, (h - cp.height) / 2)
            rp?.place(centerX + cp.width + gapPx, (h - rp.height) / 2)
        }
    }
}
