package com.fuan.notes.data.stereo

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import com.fuan.notes.data.SoundPrefs
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 空间相机快门与倒计时音效（尊重全局 [SoundPrefs.enabled] 静音设置）：
 * 使用 [SoundPool] 播放缓存在 `cacheDir` 的极短合成 PCM WAV，零外部素材依赖且不触碰 `AudioRecord`。
 */
object CameraShutterSound {
    private const val SAMPLE_RATE = 44_100
    private const val SHUTTER_FILE = "fuan_cam_shutter_v1.wav"
    private const val TICK_FILE = "fuan_cam_tick_v1.wav"

    private var soundPool: SoundPool? = null
    private var shutterSampleId = 0
    private var tickSampleId = 0

    @Volatile
    private var shutterLoaded = false

    @Volatile
    private var tickLoaded = false

    @Synchronized
    fun initialize(context: Context) {
        val appContext = context.applicationContext
        SoundPrefs.init(appContext)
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
                if (sample == shutterSampleId) shutterLoaded = true
                if (sample == tickSampleId) tickLoaded = true
            }
        }

        val ok = runCatching {
            val cacheDir = appContext.cacheDir
            val shutterFile = File(cacheDir, SHUTTER_FILE)
            if (!shutterFile.isFile || shutterFile.length() < 100L) {
                writeWavPcm16(shutterFile, synthesizeShutterSamples())
            }
            val tickFile = File(cacheDir, TICK_FILE)
            if (!tickFile.isFile || tickFile.length() < 100L) {
                writeWavPcm16(tickFile, synthesizeTickSamples())
            }
            shutterSampleId = player.load(shutterFile.absolutePath, 1)
            tickSampleId = player.load(tickFile.absolutePath, 1)
            soundPool = player
        }.isSuccess

        if (!ok) {
            player.release()
        }
    }

    fun playShutter() {
        val player = soundPool ?: return
        if (!SoundPrefs.enabled || !shutterLoaded || shutterSampleId == 0) return
        player.play(shutterSampleId, 0.85f, 0.85f, 1, 0, 1f)
    }

    fun playCountdownTick() {
        val player = soundPool ?: return
        if (!SoundPrefs.enabled || !tickLoaded || tickSampleId == 0) return
        player.play(tickSampleId, 0.55f, 0.55f, 1, 0, 1f)
    }

    private fun synthesizeShutterSamples(): ShortArray {
        val totalMs = 70
        val count = SAMPLE_RATE * totalMs / 1000
        val out = ShortArray(count)
        var rng = 0x5A17C0DE
        var prevNoise = 0f

        for (i in 0 until count) {
            val t = i / SAMPLE_RATE.toFloat()
            rng = rng * 1664525 + 1013904223
            val white = ((rng ushr 16) and 0xFFFF) / 32768f - 1f
            // 一阶高通，突出干脆的机械快门咔嗒质感
            val crispNoise = (white - prevNoise) * 0.5f
            prevNoise = white

            // 第一击（0..24ms）：清脆主快门瞬态 + 高频谐振
            val attack1 = (t / 0.0015f).coerceIn(0f, 1f)
            val env1 = attack1 * exp(-t / 0.0065f)
            val tone1 = sin(2f * PI.toFloat() * 1850f * t) * 0.45f + crispNoise * 0.65f

            // 第二击（26..64ms）：轻微柔和的帘幕回落声
            val t2 = t - 0.026f
            val hit2 = if (t2 > 0f) {
                val attack2 = (t2 / 0.002f).coerceIn(0f, 1f)
                val env2 = attack2 * exp(-t2 / 0.0085f)
                val tone2 = sin(2f * PI.toFloat() * 1120f * t2) * 0.35f + crispNoise * 0.35f
                env2 * tone2 * 0.60f
            } else {
                0f
            }

            // 末尾 6ms 平滑淡出避免爆音
            val tailFade = ((totalMs / 1000f - t) / 0.006f).coerceIn(0f, 1f)
            val sample = ((env1 * tone1 + hit2) * tailFade * 0.85f).coerceIn(-1f, 1f)
            out[i] = (sample * Short.MAX_VALUE).roundToInt().toShort()
        }
        return out
    }

    private fun synthesizeTickSamples(): ShortArray {
        val totalMs = 45
        val count = SAMPLE_RATE * totalMs / 1000
        val out = ShortArray(count)
        for (i in 0 until count) {
            val t = i / SAMPLE_RATE.toFloat()
            val attack = (t / 0.003f).coerceIn(0f, 1f)
            val env = attack * exp(-t / 0.012f)
            val tailFade = ((totalMs / 1000f - t) / 0.005f).coerceIn(0f, 1f)
            val wave = sin(2f * PI.toFloat() * 920f * t)
            val sample = (wave * env * tailFade * 0.65f).coerceIn(-1f, 1f)
            out[i] = (sample * Short.MAX_VALUE).roundToInt().toShort()
        }
        return out
    }

    private fun writeWavPcm16(file: File, samples: ShortArray) {
        val dataSize = samples.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM chunk size
            putShort(1) // PCM format
            putShort(1) // mono
            putInt(SAMPLE_RATE)
            putInt(SAMPLE_RATE * 2)
            putShort(2) // block align
            putShort(16) // bits per sample
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }.array()

        val pcm = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) pcm.putShort(s)

        FileOutputStream(file).use { out ->
            out.write(header)
            out.write(pcm.array())
        }
    }
}
