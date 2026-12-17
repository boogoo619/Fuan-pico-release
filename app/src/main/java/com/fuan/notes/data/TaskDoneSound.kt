package com.fuan.notes.data

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool

/** Plays the bundled task completion cue while honoring the device-wide sound preference. */
object TaskDoneSound {
    private var soundPool: SoundPool? = null
    private var sampleId = 0
    @Volatile
    private var loaded = false
    @Volatile
    private var loadedSampleId = 0

    @Synchronized
    fun initialize(context: Context) {
        if (soundPool != null) return
        val player = SoundPool.Builder()
            .setMaxStreams(2)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .build()
        player.setOnLoadCompleteListener { _, sample, status ->
            if (status == 0) {
                loadedSampleId = sample
                if (sample == sampleId) loaded = true
            }
        }
        runCatching { context.applicationContext.assets.openFd("sounds/task-done.wav").use { player.load(it, 1) } }
            .onSuccess {
                if (it == 0) {
                    player.release()
                } else {
                    sampleId = it
                    soundPool = player
                    loaded = loadedSampleId == it
                }
            }
            .onFailure { player.release() }
    }

    fun playIfEnabled() {
        val player = soundPool ?: return
        if (loaded && SoundPrefs.enabled) player.play(sampleId, 1f, 1f, 1, 0, 1f)
    }
}
