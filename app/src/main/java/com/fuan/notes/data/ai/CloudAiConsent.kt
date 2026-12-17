package com.fuan.notes.data.ai

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 浮案云 AI 服务首次告知与用户确认状态：
 * - 持久化在本设备 `fuan_device` SharedPreferences（`cloud_ai_consent_v1`）；
 * - 云服务模式下，首次用户主动触发云 AI 请求前先弹出告知确认，用户同意后放行并记住，
 *   取消则直接返回且不发送任何网络请求；自定义 API 模式不拦截。
 */
object CloudAiConsent {
    private const val FILE = "fuan_device"
    private const val KEY = "cloud_ai_consent_v1"

    private var loaded = false
    private var pendingAction: (() -> Unit)? = null

    var isAccepted: Boolean by mutableStateOf(false)
        private set

    var hasPendingRequest: Boolean by mutableStateOf(false)
        private set

    @Synchronized
    fun init(context: Context) {
        if (loaded) return
        loaded = true
        val app = context.applicationContext
        isAccepted = app.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY, false)
    }

    fun runWithConsent(context: Context, onApproved: () -> Unit) {
        AiServices.init(context)
        init(context)
        if (!AiServices.config.isCloud || isAccepted) {
            onApproved()
            return
        }
        pendingAction = onApproved
        hasPendingRequest = true
    }

    fun markAccepted(context: Context) {
        loaded = true
        isAccepted = true
        context.applicationContext
            .getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY, true)
            .apply()
    }

    fun approve(context: Context) {
        markAccepted(context)
        val action = pendingAction
        pendingAction = null
        hasPendingRequest = false
        action?.invoke()
    }

    fun dismiss() {
        pendingAction = null
        hasPendingRequest = false
    }
}
