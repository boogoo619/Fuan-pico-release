package com.fuan.notes.ui.common

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * 拦截 PICO OS 6 系统 Back（含手柄 B / Y 键及系统返回手势），
 * 仅在 [enabled] 为 true 时注册 `OnBackInvokedCallback`，避免无内部可关闭层时阻塞默认关闭行为。
 */
@Composable
internal fun SpatialBackHandler(
    enabled: Boolean = true,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val latestOnBack by rememberUpdatedState(onBack)

    DisposableEffect(activity, enabled) {
        if (!enabled || activity == null) {
            onDispose { }
        } else {
            val callback = OnBackInvokedCallback { latestOnBack() }
            val dispatcher = activity.onBackInvokedDispatcher
            dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
            onDispose {
                runCatching { dispatcher.unregisterOnBackInvokedCallback(callback) }
            }
        }
    }
}

/**
 * 对同时存在 `OnBackInvokedCallback` 与 `ControllerTrackingProvider` 轮询的 Full Space Stage 进行去重，
 * 防止单次按下手柄 B / Y 键连续触发两层关闭。
 */
internal class BackDebounce(private val windowMs: Long = 200L) {
    private var lastTriggerMs: Long = Long.MIN_VALUE

    fun tryConsume(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (lastTriggerMs != Long.MIN_VALUE && nowMs - lastTriggerMs < windowMs) {
            return false
        }
        lastTriggerMs = nowMs
        return true
    }
}
