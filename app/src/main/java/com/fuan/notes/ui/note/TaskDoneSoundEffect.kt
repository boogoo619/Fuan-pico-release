package com.fuan.notes.ui.note

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.fuan.notes.data.SoundPrefs
import com.fuan.notes.data.TaskDoneSound

@Composable
internal fun rememberTaskDoneSound(): () -> Unit {
    val context = LocalContext.current.applicationContext
    remember(context) {
        SoundPrefs.init(context)
        TaskDoneSound.initialize(context)
    }
    return TaskDoneSound::playIfEnabled
}
