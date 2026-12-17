package com.fuan.notes.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fuan.notes.core.settings.NewWindowSide

/** 本设备新窗口出现位置偏好（docs/features/settings.md）：默认放在当前聚焦窗口右侧。 */
object WindowPlacementPrefs {
    private const val FILE = "fuan_device"
    private const val KEY = "window.new_side"

    var side by mutableStateOf(NewWindowSide.RIGHT)
        private set
    private var loaded = false

    fun init(context: Context) {
        if (loaded) return
        loaded = true
        val raw = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null)
        side = NewWindowSide.fromRaw(raw)
    }

    fun set(context: Context, value: NewWindowSide) {
        side = value
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, value.raw).apply()
    }
}
