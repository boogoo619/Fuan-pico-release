package com.fuan.notes.ui.shell

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 窄窗自适应（docs/features/window-layout.md）：两个阈值、两档。
 *
 * 判定量是正文宽度（笔记卡片的可用宽度）；PICO 侧栏是独立 Subwindow，
 * 开关侧栏不改变主窗宽度，非对照态下正文宽度即为主窗宽度。
 */
object ShellTiers {
    /**
     * 正文宽度低于此值又跨过它时，自动收起侧栏一次。
     * 平台实现值，非规格：低于此宽度时已趋近手边小便签，收起外挂 Subwindow 侧栏避免喧宾夺主。
     */
    val CollapseSidebarBelow = 560.dp

    /**
     * 正文宽度低于此值时进入最小形态（[isMinimal]）。
     * 平台实现值，非规格：闭区间下限取窗口最小宽 320 dp，420 dp 是笔记阅读底栏带文字时自然需要的宽度。
     */
    val MinimalBelow = 420.dp

    /**
     * 退出最小形态的宽度：比 [MinimalBelow] 高 20 dp。
     * 拖拽停在阈值附近时，同一帧里宽度抖一两个 dp 就能让整个顶栏挂上又摘掉，所以进出用两个值。
     */
    val MinimalExitAbove = 440.dp

    /** 自动收起侧栏前，正文宽度需要静置的时间。 */
    const val AutoCollapseDelayMs = 300L

    /**
     * 拖拽窗口时「空容器」的静置时间：窗口尺寸停稳这么久之后才把内容渲染回来。
     * 比 [AutoCollapseDelayMs] 短一点，让侧栏收起的动画仍能在空白状态下跑完。
     */
    const val ResizeSettleMs = 200L

    /**
     * 最小形态：顶栏只留标签、底栏只留主操作与「⋯」、不能开侧栏。
     *
     * 带迟滞：已经在最小形态时，要宽过 [MinimalExitAbove] 才退出。
     */
    fun isMinimal(noteWidth: Dp, wasMinimal: Boolean = false): Boolean = when {
        noteWidth <= 0.dp -> false
        wasMinimal -> noteWidth < MinimalExitAbove
        else -> noteWidth < MinimalBelow
    }

    /**
     * 是否要在这一刻自动收起侧栏。边沿触发：只在「从宽跨到窄」的那一次返回 true，
     * 所以用户手动在窄窗里打开侧栏后不会被立刻收回去，拖宽也不会自动弹回。
     */
    fun shouldAutoCollapse(previous: Dp, current: Dp): Boolean =
        previous >= CollapseSidebarBelow && current > 0.dp && current < CollapseSidebarBelow
}
