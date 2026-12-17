package com.fuan.notes.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fuan.notes.core.settings.StartupMode

/** 本设备启动打开偏好（docs/features/settings.md）：新装或升级后默认打开起始页。 */
object StartupPrefs {
    private const val FILE = "fuan_device"
    private const val KEY = "startup.mode"

    var mode by mutableStateOf(StartupMode.START_PAGE)
        private set
    private var loaded = false

    fun init(context: Context) {
        if (loaded) return
        loaded = true
        val raw = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null)
        mode = StartupMode.fromRaw(raw)
    }

    fun set(context: Context, value: StartupMode) {
        mode = value
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, value.raw).apply()
    }
}
