package com.fuan.notes.ui.starfield

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.fuan.notes.data.SoundPrefs
import kotlin.math.ln
import kotlin.math.max

/**
 * 星图模式的空间轻量声景与交互微音效：
 * - 统一受设备「提示音」开关 [SoundPrefs.enabled] 控制；
 * - 1 路深空氛围底噪（`star-ambient.wav`，平滑淡入淡出，克制低响度）；
 * - 5 路交互微音效（进入展开、选中天体共鸣、流星唤落、排布/聚拢气流、3D 球面搜索波；注视/悬停静默，仅点击与动作发声），退出时彻底释放资源。
 */
class StarFieldAudio(context: Context) {
    private enum class Cue(val asset: String) {
        ENTER("sounds/star-enter.wav"),
        SELECT("sounds/star-select.wav"),
        METEOR("sounds/star-meteor.wav"),
        WHOOSH("sounds/star-whoosh.wav"),
        PULSE("sounds/star-pulse.wav"),
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pool: SoundPool? = null
    private val sampleIds = IntArray(Cue.entries.size)
    private val loaded = BooleanArray(Cue.entries.size)
    private var ambientPlayer: MediaPlayer? = null
    private var ambientFadeRunnable: Runnable? = null
    private var ambientCurrentVol = 0f
    private var lastMeteorMs = 0L
    private var released = false

    init {
        SoundPrefs.init(appContext)
        initPool()
    }

    private fun initPool() {
        val sp = SoundPool.Builder()
            .setMaxStreams(6)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .build()
        sp.setOnLoadCompleteListener { _, sampleId, status ->
            if (status == 0) {
                for (i in sampleIds.indices) {
                    if (sampleIds[i] == sampleId) loaded[i] = true
                }
            }
        }
        var anyLoaded = false
        for (cue in Cue.entries) {
            runCatching {
                appContext.assets.openFd(cue.asset).use { fd ->
                    val id = sp.load(fd, 1)
                    if (id != 0) {
                        sampleIds[cue.ordinal] = id
                        anyLoaded = true
                    }
                }
            }.onFailure {
                Log.w(TAG, "星图音效载入失败 ${cue.asset}: ${it.message}")
            }
        }
        if (anyLoaded) pool = sp else sp.release()
    }

    fun startAmbient() {
        if (released || !SoundPrefs.enabled) return
        if (ambientPlayer != null) {
            fadeAmbientTo(AMBIENT_VOLUME, AMBIENT_FADE_IN_MS, stopAtEnd = false)
            return
        }
        runCatching {
            val mp = MediaPlayer()
            appContext.assets.openFd(AMBIENT_ASSET).use { fd ->
                mp.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
            }
            mp.isLooping = true
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            mp.setVolume(0f, 0f)
            mp.prepare()
            mp.start()
            ambientPlayer = mp
            ambientCurrentVol = 0f
            fadeAmbientTo(AMBIENT_VOLUME, AMBIENT_FADE_IN_MS, stopAtEnd = false)
        }.onFailure {
            Log.w(TAG, "星图氛围音初始化失败: ${it.message}")
        }
    }

    fun stopAmbient() {
        cancelAmbientFade()
        ambientPlayer?.let { mp ->
            runCatching {
                if (mp.isPlaying) mp.stop()
                mp.release()
            }
        }
        ambientPlayer = null
        ambientCurrentVol = 0f
    }

    fun playEnter() = play(Cue.ENTER, volume = 0.36f, rate = 1f)

    fun playSelect(linkCount: Int = 0) {
        val t = (ln(1f + max(0, linkCount)) / ln(16f)).coerceIn(0f, 1f)
        val rate = 1.08f - 0.16f * t
        play(Cue.SELECT, volume = 0.34f, rate = rate)
    }

    /** 流星唤落音效：80 ms 节流 + 柔和五声音阶音高微变，避免群星陨落时声场拥挤。 */
    fun playMeteor(staggerIndex: Int = 0) {
        val now = SystemClock.uptimeMillis()
        if (now - lastMeteorMs < METEOR_COOLDOWN_MS) return
        lastMeteorMs = now
        val rate = METEOR_PENTATONIC[Math.floorMod(staggerIndex, METEOR_PENTATONIC.size)]
        play(Cue.METEOR, volume = 0.30f, rate = rate)
    }

    fun playWhoosh() = play(Cue.WHOOSH, volume = 0.30f, rate = 1f)

    fun playPulse() = play(Cue.PULSE, volume = 0.28f, rate = 1f)

    fun release() {
        if (released) return
        released = true
        stopAmbient()
        runCatching { pool?.release() }
        pool = null
    }

    private fun play(cue: Cue, volume: Float, rate: Float) {
        if (released || !SoundPrefs.enabled) return
        val sp = pool ?: return
        val idx = cue.ordinal
        if (!loaded[idx]) return
        val id = sampleIds[idx]
        if (id != 0) sp.play(id, volume, volume, 1, 0, rate)
    }

    private fun fadeAmbientTo(target: Float, durationMs: Long, stopAtEnd: Boolean) {
        cancelAmbientFade()
        val mp = ambientPlayer ?: return
        val startVol = ambientCurrentVol
        val startMs = SystemClock.uptimeMillis()
        val task = object : Runnable {
            override fun run() {
                if (released || ambientPlayer !== mp) return
                val elapsed = SystemClock.uptimeMillis() - startMs
                val t = if (durationMs <= 0L) 1f else (elapsed.toFloat() / durationMs).coerceIn(0f, 1f)
                val smooth = t * t * (3f - 2f * t)
                val v = (startVol + (target - startVol) * smooth).coerceIn(0f, 1f)
                ambientCurrentVol = v
                runCatching { mp.setVolume(v, v) }
                if (t < 1f) {
                    mainHandler.postDelayed(this, 33L)
                } else if (stopAtEnd) {
                    stopAmbient()
                }
            }
        }
        ambientFadeRunnable = task
        mainHandler.post(task)
    }

    private fun cancelAmbientFade() {
        ambientFadeRunnable?.let { mainHandler.removeCallbacks(it) }
        ambientFadeRunnable = null
    }

    companion object {
        private const val TAG = "FuanStar"
        private const val AMBIENT_ASSET = "sounds/star-ambient.wav"
        private const val AMBIENT_VOLUME = 0.16f
        private const val AMBIENT_FADE_IN_MS = 1_500L
        private const val METEOR_COOLDOWN_MS = 80L
        private val METEOR_PENTATONIC = floatArrayOf(1.000f, 1.122f, 1.260f, 1.498f, 1.682f)
    }
}
