package com.fuan.notes.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Device-only sound preference shared by task completion and star-map guide-light cues. */
object SoundPrefs {
    private const val FILE = "fuan_device"
    private const val KEY = "sound.enabled"

    var enabled by mutableStateOf(true)
        private set
    private var loaded = false

    fun init(context: Context) {
        if (loaded) return
        loaded = true
        enabled = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY, true)
    }

    fun set(context: Context, on: Boolean) {
        enabled = on
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
    }
}
