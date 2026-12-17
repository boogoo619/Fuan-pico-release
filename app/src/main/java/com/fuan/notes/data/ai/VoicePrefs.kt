package com.fuan.notes.data.ai

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fuan.notes.core.ai.VoiceEndMode

/** 本设备语音结束方式偏好（settings.md / star-map-ai.md 第 1–2 节）。 */
object VoicePrefs {
    private const val FILE = "fuan_device"
    private const val KEY = "voice.end_mode"

    var endMode by mutableStateOf(VoiceEndMode.AUTO)
        private set
    private var loaded = false

    fun init(context: Context) {
        if (loaded) return
        loaded = true
        val raw = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null)
        endMode = VoiceEndMode.fromRaw(raw)
    }

    fun set(context: Context, mode: VoiceEndMode) {
        endMode = mode
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, mode.raw).apply()
    }
}
