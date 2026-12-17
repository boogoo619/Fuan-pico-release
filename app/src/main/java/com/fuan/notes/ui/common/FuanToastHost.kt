package com.fuan.notes.ui.common

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.LocalDisableAlpha
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.geometry.DpOffset3D
import com.pico.spatial.ui.foundation.geometry.NormalizedPoint3D
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.foundation.window.Augment
import com.pico.spatial.ui.foundation.window.AugmentContentAlignment
import com.pico.spatial.ui.platform.Material
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 窗口轻提示条（含撤销 / 打开 / AI 读图 / 去设置等操作提醒）统一定时与空间微动效标准：
 * - 所有轻提示统一停留 3 秒（[DurationMs]）；
 * - 退场采用 220 ms Accelerate 淡出 + `1.0 → 0.94` 微缩 + `10 dp` 轻落；
 * - 减弱动态效果（`ANIMATOR_DURATION_SCALE == 0`）下降级为 120 ms 纯淡入淡出。
 */
internal object FuanToastDefaults {
    const val DurationMs: Long = 3_000L
    const val EnterDurationMs: Int = FuanMotion.DurationEnter
    const val ExitDurationMs: Int = 220
    const val ReducedDurationMs: Int = FuanMotion.DurationReducedFade
    const val FallbackCleanupGraceMs: Long = 180L
    const val EnterScale: Float = FuanMotion.SubtleScale
    const val ExitScale: Float = 0.94f
    val EnterDrift: Dp = 6.dp
    val ExitDrift: Dp = 10.dp
    val BottomOffset: Dp = 80.dp
    val ForwardOffset: Dp = 40.dp
    val SafePaddingHorizontal: Dp = 16.dp
    val SafePaddingVertical: Dp = 14.dp
    val CornerRadius: Dp = 28.dp
    val MinHeight: Dp = 56.dp
}

/** 单条轻提示数据快照。 */
internal data class FuanToastItem(
    val id: Long,
    val message: String,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null,
    val durationMs: Long = FuanToastDefaults.DurationMs,
)

/**
 * 轻提示宿主状态机：
 * - 统一定时（默认 3 秒），新提示到达时立即顶替旧提示；
 * - 自动到期或点击操作按钮后先切 `visible = false` 播放消失动效，动画完成后卸载；
 * - 附带兜底延迟清理，避免未挂载视图或单元测试中残留节点。
 */
internal class FuanToastHostState(
    private val scope: CoroutineScope,
    private val fallbackCleanupDelayMs: Long =
        FuanToastDefaults.ExitDurationMs + FuanToastDefaults.FallbackCleanupGraceMs,
) {
    var current by mutableStateOf<FuanToastItem?>(null)
        private set
    var visible by mutableStateOf(false)
        private set

    private var nextId: Long = 0L
    private var timerJob: Job? = null
    private var cleanupJob: Job? = null

    fun show(
        message: String,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null,
        durationMs: Long = FuanToastDefaults.DurationMs,
    ) {
        timerJob?.cancel()
        cleanupJob?.cancel()
        val id = ++nextId
        val item = FuanToastItem(
            id = id,
            message = message,
            actionLabel = actionLabel,
            onAction = onAction,
            durationMs = durationMs,
        )
        current = item
        visible = true
        timerJob = scope.launch {
            delay(item.durationMs)
            dismiss(id)
        }
    }

    fun performAction(id: Long) {
        val item = current ?: return
        if (item.id != id || !visible) return
        timerJob?.cancel()
        timerJob = null
        visible = false
        scheduleFallbackCleanup(id)
        item.onAction?.invoke()
    }

    fun dismiss(id: Long) {
        val item = current ?: return
        if (item.id != id || !visible) return
        timerJob?.cancel()
        timerJob = null
        visible = false
        scheduleFallbackCleanup(id)
    }

    fun onExitAnimationFinished(id: Long) {
        val item = current ?: return
        if (item.id != id || visible) return
        cleanupJob?.cancel()
        cleanupJob = null
        current = null
    }

    fun clear() {
        timerJob?.cancel()
        timerJob = null
        cleanupJob?.cancel()
        cleanupJob = null
        visible = false
        current = null
    }

    private fun scheduleFallbackCleanup(id: Long) {
        cleanupJob?.cancel()
        cleanupJob = scope.launch {
            delay(fallbackCleanupDelayMs)
            onExitAnimationFinished(id)
        }
    }
}

/**
 * 窗口底部居中轻提示条宿主：
 * - 仅在有激活提示（含退场动画期）时挂载透明 `Augment`，空闲时零射线拦截；
 * - 视觉底缘对齐 PICO 官方 `Snackbar` 基准位（窗口下缘上方 80 dp），前浮 40 dp 避开底栏与内联浮条；
 * - 胶囊使用 `Material.Thickest` 玻璃材质，内部显式提供 `LocalDisableAlpha provides 1f` 防止退场期按钮发白。
 */
@Composable
internal fun FuanToastHost(
    state: FuanToastHostState,
    windowWidth: Dp,
) {
    val item = state.current ?: return
    val reduceMotion = rememberReduceMotion()
    Augment(
        anchor = NormalizedPoint3D.BottomFront,
        alignment = AugmentContentAlignment.BottomCenter,
        offset = DpOffset3D(
            0.dp,
            -(FuanToastDefaults.BottomOffset - FuanToastDefaults.SafePaddingVertical),
            FuanToastDefaults.ForwardOffset,
        ),
        enableMaterialBackground = false,
        focusable = false,
        cornerRadius = 0.dp,
    ) {
        key(item.id) {
            val progress = remember(item.id) { Animatable(0f) }
            var exiting by remember(item.id) { mutableStateOf(false) }

            LaunchedEffect(item.id, state.visible, reduceMotion) {
                if (state.visible) {
                    exiting = false
                    val duration = if (reduceMotion) {
                        FuanToastDefaults.ReducedDurationMs
                    } else {
                        FuanToastDefaults.EnterDurationMs
                    }
                    progress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = duration, easing = FuanMotion.EasingDecelerate),
                    )
                } else {
                    exiting = true
                    val duration = if (reduceMotion) {
                        FuanToastDefaults.ReducedDurationMs
                    } else {
                        FuanToastDefaults.ExitDurationMs
                    }
                    progress.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(durationMillis = duration, easing = FuanMotion.EasingAccelerate),
                    )
                    state.onExitAnimationFinished(item.id)
                }
            }

            val shape = RoundedCornerShape(FuanToastDefaults.CornerRadius)
            val maxW = (windowWidth - 48.dp).coerceIn(220.dp, 640.dp)
            Box(
                Modifier.padding(
                    horizontal = FuanToastDefaults.SafePaddingHorizontal,
                    vertical = FuanToastDefaults.SafePaddingVertical,
                ),
            ) {
                Box(
                    Modifier
                        .graphicsLayer {
                            val p = progress.value
                            alpha = p
                            if (!reduceMotion) {
                                val minScale = if (exiting) FuanToastDefaults.ExitScale else FuanToastDefaults.EnterScale
                                val s = minScale + (1f - minScale) * p
                                scaleX = s
                                scaleY = s
                                val driftPx = (if (exiting) FuanToastDefaults.ExitDrift else FuanToastDefaults.EnterDrift).toPx()
                                translationY = (1f - p) * driftPx
                            }
                        }
                        .widthIn(max = maxW)
                        .heightIn(min = FuanToastDefaults.MinHeight)
                        .clip(shape)
                        .background(Color.Transparent, shape)
                        .backgroundMaterial(style = Material.Thickest),
                ) {
                    CompositionLocalProvider(LocalDisableAlpha provides 1f) {
                        Row(
                            Modifier.padding(
                                start = 20.dp,
                                end = if (item.actionLabel != null) 14.dp else 20.dp,
                                top = 12.dp,
                                bottom = 12.dp,
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Text(
                                text = item.message,
                                style = PicoTheme.typography.bodyLarge,
                                color = PicoTheme.colorScheme.labelPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            val label = item.actionLabel
                            if (label != null) {
                                Button(
                                    onClick = { state.performAction(item.id) },
                                    enabled = state.visible,
                                    size = ButtonDefaults.Min,
                                    modifier = Modifier.semantics { contentDescription = label },
                                ) {
                                    Text(label, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
