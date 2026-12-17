package com.fuan.notes.ui.common

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize

/**
 * 浮案 空间 UI 微动效规范基座（docs/features/motion.md）。
 *
 * 数值直接源自 PICO Spatial SDK 6.3.4 官方 `MotionTokens`（`design-6.3.4.aar` `res/values/values.xml`），
 * 以纯常数形式持有以规避 `object MotionTokens` 静态初始化依赖 `ResourcesKt.getContext()`
 * 在未绑定 Context 或 JVM 单测时永久缓存 `NaN` 的问题（见 `docs/pitfalls/pico.md`）：
 * - L1 极速微反馈：`instantSpring`（1.0 / 2500）+ `DurationShort1` (120 ms)
 * - L2 小控件显隐与布局重排：`controlSpring`（1.0 / 850）+ 0.95↔1.0 微缩放 + 短淡入/快淡出
 * - L3 文案与状态切换：不位移，纯交叉淡变（入 180 ms Decelerate / 出 120 ms Accelerate）
 * - L4 面板与容器级变化：`panelSpring`（1.0 / 450）
 *
 * 阅读注视区及常规文字控件统一采用无过冲临界阻尼弹簧，并在系统开启「减弱动态效果」时自动降级为 120 ms 纯淡变。
 */
object FuanMotion {
    /** 对齐 PICO SDK Removable Chip 的克制微缩放比例（避免伪 Z 轴景深跳变）。 */
    const val SubtleScale = 0.95f

    /** 临界阻尼（无过冲回弹）。 */
    const val DampingCritical = 1f

    /** SDK `pico_sys_motion_springeasing_instant` / `rapid` / `steady` 刚度。 */
    const val StiffnessInstant = 2500f
    const val StiffnessRapid = 850f
    const val StiffnessSteady = 450f

    /** SDK `pico_sys_motion_duration_short1` / `short2`。 */
    const val DurationShort1 = 120
    const val DurationShort2 = 180

    const val DurationEnter = DurationShort2
    const val DurationExit = DurationShort1
    const val DurationReducedFade = DurationShort1

    /** SDK `pico_sys_motion_beziereasing_standard` / `decelerate` / `accelerate`。 */
    val EasingStandard = CubicBezierEasing(0.3f, 0f, 0.2f, 1f)
    val EasingDecelerate = CubicBezierEasing(0.1f, 0.8f, 0.5f, 1f)
    val EasingAccelerate = CubicBezierEasing(0.15f, 0f, 0.5f, 0.2f)

    /** L1：勾选、按压反馈等极速临界阻尼弹簧（无过冲）。 */
    fun <T> instantSpring(visibilityThreshold: T? = null): SpringSpec<T> =
        spring(dampingRatio = DampingCritical, stiffness = StiffnessInstant, visibilityThreshold = visibilityThreshold)

    /** L2：小控件显隐与布局重排用临界阻尼弹簧（无过冲）。 */
    fun <T> controlSpring(visibilityThreshold: T? = null): SpringSpec<T> =
        spring(dampingRatio = DampingCritical, stiffness = StiffnessRapid, visibilityThreshold = visibilityThreshold)

    /** L4：窗口/面板/容器尺寸与倾角用平稳临界阻尼弹簧（无过冲）。 */
    fun <T> panelSpring(visibilityThreshold: T? = null): SpringSpec<T> =
        spring(dampingRatio = DampingCritical, stiffness = StiffnessSteady, visibilityThreshold = visibilityThreshold)

    fun <T> enterFadeSpec(): TweenSpec<T> =
        tween(durationMillis = DurationEnter, easing = EasingDecelerate)

    fun <T> exitFadeSpec(): TweenSpec<T> =
        tween(durationMillis = DurationExit, easing = EasingAccelerate)

    fun <T> standardFadeSpec(durationMillis: Int = DurationShort2): TweenSpec<T> =
        tween(durationMillis = durationMillis, easing = EasingStandard)

    /**
     * L2 水平小控件入场（按钮栏 / 工具条 / 芯片组）：
     * 占位沿 `controlSpring` 平滑展开，内容同时以 0.95→1.0 微缩放与 Decelerate 曲线淡入；
     * 减弱动态效果时降级为 120 ms 纯淡入。
     */
    fun horizontalItemEnter(reduceMotion: Boolean): EnterTransition =
        if (reduceMotion) {
            fadeIn(animationSpec = standardFadeSpec(DurationReducedFade))
        } else {
            expandHorizontally(
                animationSpec = controlSpring(IntSize.VisibilityThreshold),
                expandFrom = Alignment.Start,
                clip = false,
            ) + fadeIn(animationSpec = enterFadeSpec()) + scaleIn(
                animationSpec = enterFadeSpec(),
                initialScale = SubtleScale,
            )
        }

    /**
     * L2 水平小控件退场（按钮栏 / 工具条 / 芯片组）：
     * 内容在 120 ms 内先行淡出并轻缩至 0.95，同时占位沿 `controlSpring` 连续收拢，避免裁切感与相邻控件跳变；
     * 减弱动态效果时降级为 120 ms 纯淡出。
     */
    fun horizontalItemExit(reduceMotion: Boolean): ExitTransition =
        if (reduceMotion) {
            fadeOut(animationSpec = standardFadeSpec(DurationReducedFade))
        } else {
            shrinkHorizontally(
                animationSpec = controlSpring(IntSize.VisibilityThreshold),
                shrinkTowards = Alignment.Start,
                clip = false,
            ) + fadeOut(animationSpec = exitFadeSpec()) + scaleOut(
                animationSpec = exitFadeSpec(),
                targetScale = SubtleScale,
            )
        }

    /** L3 文本与状态提示交叉淡变（不位移，减弱动态效果时使用 120 ms 标准淡变）。 */
    fun textCrossfade(reduceMotion: Boolean): ContentTransform =
        if (reduceMotion) {
            ContentTransform(
                targetContentEnter = fadeIn(animationSpec = standardFadeSpec(DurationReducedFade)),
                initialContentExit = fadeOut(animationSpec = standardFadeSpec(DurationReducedFade)),
                sizeTransform = SizeTransform(clip = false),
            )
        } else {
            ContentTransform(
                targetContentEnter = fadeIn(animationSpec = enterFadeSpec()),
                initialContentExit = fadeOut(animationSpec = exitFadeSpec()),
                sizeTransform = SizeTransform(clip = false),
            )
        }

    fun isReduceMotionEnabled(context: Context): Boolean = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)
}

@Composable
fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) { FuanMotion.isReduceMotionEnabled(context) }
}
