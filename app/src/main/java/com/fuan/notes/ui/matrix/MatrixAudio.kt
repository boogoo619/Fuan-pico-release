package com.fuan.notes.ui.matrix

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.fuan.notes.data.SoundPrefs
import kotlin.math.max
import kotlin.math.min

/**
 * 矩阵模式的空间化轻量音效与进退场人声播放（参见 docs/features/matrix-mode.md）：
 * - 统一受设备级「提示音」开关 [SoundPrefs.enabled] 控制；
 * - 8 个空间交互事件各自对应 `assets/sounds/` 下独立的同名 WAV 文件（1 对 1 无交叉复用）：
 *   其中 `DROPLET_BOUNCE` / `FREEZE` / `FREEZE_TICK` / `RELEASE` 优先走 [MatrixHandAudio] 的 `ObjectAudioComponent` 3D 空间音频并挂载跟随对应左/右手，本类的 [SoundPool] 保留作其余交互音及异常回退通路；
 * - 1 个底层循环环境音（`matrix-ambient.{ogg,wav,mp3,m4a}`，走 [MediaPlayer] 无隙循环 + 进退场平滑淡入淡出）；
 * - 2 个进退场人声槽位（`matrix-wake-up` / `matrix-welcome-back`，兼容 `.wav/.mp3/.m4a/.ogg`，走 [MediaPlayer]）。
 */
object MatrixAudio {
    internal enum class Cue(val asset: String) {
        /** 1. 进入全黑沉浸空间、球面数字声呐扫描点亮全屋 */
        ENTER("sounds/matrix-enter.wav"),
        /** 2. 空中字符雨落在代码手掌/手指上轻弹飞散 */
        DROPLET_BOUNCE("sounds/matrix-ripple.wav"),
        /** 3. 指尖触碰空中词句引发多米诺念力解构与旋流星尘消散 */
        PHRASE_DISSOLVE("sounds/matrix-dissolve.wav"),
        /** 4. 胸前立掌唤醒「尼奥子弹时间」空间折光波纹定格与时停减速 */
        FREEZE("sounds/matrix-freeze.wav"),
        /** 5. 子弹时间持续静止期循环播放的秒表走秒滴答声 */
        FREEZE_TICK("sounds/matrix-freeze-tick.wav"),
        /** 6. 放下手掌解除子弹时间、时间复苏回流 */
        RELEASE("sounds/matrix-release.wav"),
        /** 7. 左手翻掌浮现老式硬连线话筒时的双金属钟复古振铃 */
        PHONE_RING("sounds/matrix-phone-ring.wav"),
        /** 8. 触碰或贴耳接听老式话筒退场：胶木摘机咔嗒 + 硬连线载波抽离 */
        EXIT("sounds/matrix-exit.wav"),
    }

    internal const val FREEZE_TICK_HANDOFF_S = 3.565f

    internal const val AMBIENT_BASE_NAME = "matrix-ambient"
    internal val AMBIENT_EXTENSIONS = listOf("ogg", "wav", "mp3", "m4a")
    internal const val AMBIENT_TARGET_VOLUME = 0.24f
    internal const val AMBIENT_FADE_IN_MS = 1_800L
    internal const val AMBIENT_FADE_OUT_NORMAL_MS = 700L
    internal const val AMBIENT_FADE_OUT_PHONE_MS = 1_600L
    internal const val AMBIENT_FREEZE_DUCK_MS = 450L
    internal const val AMBIENT_UNFREEZE_DELAY_MS = 140L
    internal const val AMBIENT_UNFREEZE_FADE_MS = 950L

    private enum class AmbientFadeEnd { KEEP_PLAYING, PAUSE_AT_ZERO, STOP_AND_RELEASE }

    internal fun ambientAssetCandidates(): List<String> =
        AMBIENT_EXTENSIONS.map { "sounds/$AMBIENT_BASE_NAME.$it" }

    internal fun resolveAmbientAsset(exists: (String) -> Boolean): String? =
        ambientAssetCandidates().firstOrNull(exists)

    internal fun ambientFadeVolume(
        from: Float,
        to: Float,
        elapsedMs: Long,
        durationMs: Long,
    ): Float {
        val start = from.coerceIn(0f, 1f)
        val end = to.coerceIn(0f, 1f)
        if (durationMs <= 0L) return end
        val t = (elapsedMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        val smooth = t * t * (3f - 2f * t)
        return (start + (end - start) * smooth).coerceIn(0f, 1f)
    }

    internal enum class VoiceCue(val baseName: String) {
        /** 8. 选红药丸打出「Wake up, Neo…」时的进场人声 */
        WAKE_UP("matrix-wake-up"),
        /** 9. 退场回到笔记窗口时的退场人声 */
        WELCOME_BACK("matrix-welcome-back"),
    }

    internal val VOICE_EXTENSIONS = listOf("wav", "mp3", "m4a", "ogg")

    internal fun voiceAssetCandidates(baseName: String): List<String> =
        VOICE_EXTENSIONS.map { "sounds/$baseName.$it" }

    internal fun resolveVoiceAsset(baseName: String, exists: (String) -> Boolean): String? =
        voiceAssetCandidates(baseName).firstOrNull(exists)

    private var pool: SoundPool? = null
    private val sampleIds = IntArray(Cue.entries.size)
    private val loaded = BooleanArray(Cue.entries.size)
    private var lastRippleMs = 0L
    @Volatile private var freezeStreamId = 0
    @Volatile private var freezeTickStreamId = 0
    @Volatile private var ringStreamId = 0
    @Volatile private var voicePlayer: MediaPlayer? = null
    @Volatile private var ambientPlayer: MediaPlayer? = null
    private var ambientPlayerGen = 0L
    private var ambientFadeGen = 0L
    private var ambientTargetVol = AMBIENT_TARGET_VOLUME
    private var ambientCurrentVol = 0f
    private var ambientPrepared = false
    private var ambientFrozen = false
    private var ambientFadeRunnable: Runnable? = null
    private var ambientDelayRunnable: Runnable? = null
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    @Synchronized
    fun ensureInitialized(context: Context) {
        SoundPrefs.init(context)
        if (pool != null) return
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
        val assets = context.applicationContext.assets
        var anyLoaded = false
        for (cue in Cue.entries) {
            runCatching {
                assets.openFd(cue.asset).use { fd ->
                    val id = sp.load(fd, 1)
                    if (id != 0) {
                        sampleIds[cue.ordinal] = id
                        anyLoaded = true
                    }
                }
            }
        }
        if (anyLoaded) pool = sp else sp.release()
    }

    fun playEnter(context: Context) {
        ensureInitialized(context)
        play(Cue.ENTER, volume = 0.60f, pan = 0f, rate = 1f)
    }

    fun playFreeze(pan: Float = 0f) {
        stopFreeze()
        freezeStreamId = play(Cue.FREEZE, volume = 0.65f, pan = pan, rate = 1f)
    }

    /** 在入场时停尾声后开启循环秒表滴答，直至松手解除或退场。 */
    fun startFreezeTickLoop(pan: Float = 0f) {
        if (freezeTickStreamId != 0) return
        freezeTickStreamId = play(Cue.FREEZE_TICK, volume = 0.65f, pan = pan, rate = 1f, loop = -1)
    }

    /** 提前松手、解除或退场时立即停止时停前奏与循环秒表滴答。 */
    fun stopFreeze() {
        val fId = freezeStreamId
        freezeStreamId = 0
        if (fId != 0) {
            runCatching { pool?.stop(fId) }
        }
        val tId = freezeTickStreamId
        freezeTickStreamId = 0
        if (tId != 0) {
            runCatching { pool?.stop(tId) }
        }
    }

    fun playRelease(pan: Float = 0f) {
        stopFreeze()
        play(Cue.RELEASE, volume = 0.65f, pan = pan, rate = 1f)
    }

    fun playPhoneRingBurst(pan: Float = -0.35f, volume: Float = 0.44f) {
        stopPhoneRing()
        ringStreamId = play(Cue.PHONE_RING, volume = volume, pan = pan, rate = 1f)
    }

    /** 实时更新响铃流的空间声像与贴耳音量，举向左耳时铃声自然滑入左耳声道。 */
    fun updatePhoneRingSpatial(pan: Float, volume: Float = 0.44f) {
        val sp = pool ?: return
        val id = ringStreamId
        if (id == 0) return
        if (!SoundPrefs.enabled) {
            stopPhoneRing()
            return
        }
        val p = pan.coerceIn(-0.90f, 0.90f)
        val left = (volume * min(1f, 1f - p)).coerceIn(0f, 1f)
        val right = (volume * min(1f, 1f + p)).coerceIn(0f, 1f)
        sp.setVolume(id, left, right)
    }

    /** 取消话筒或摘机瞬间立即掐断振铃。 */
    fun stopPhoneRing() {
        val id = ringStreamId
        ringStreamId = 0
        if (id != 0) {
            runCatching { pool?.stop(id) }
        }
    }

    fun playExit(pan: Float = 0f) {
        stopPhoneRing()
        stopFreeze()
        play(Cue.EXIT, volume = 0.62f, pan = pan, rate = 1f)
    }

    /** 雨滴在掌面弹跳飞溅时的轻巧水滴声（音高 0.88x~1.24x 与音量随下落撞击速度联动，内置 145 ms 防刷屏节流）。 */
    fun playRipple(pan: Float = 0f, speedNorm: Float = 0.5f) {
        val now = System.currentTimeMillis()
        if (now - lastRippleMs < 145L) return
        lastRippleMs = now
        val s = speedNorm.coerceIn(0f, 1f)
        val rate = 0.88f + 0.36f * s
        val vol = 0.16f + 0.18f * s
        play(Cue.DROPLET_BOUNCE, volume = vol, pan = pan, rate = rate)
    }

    /** 指尖触碰空中词句引发多米诺念力解构与旋流星尘消散（独立原速播放）。 */
    fun playTelekineticDissolve(pan: Float = 0f) {
        play(Cue.PHRASE_DISSOLVE, volume = 0.55f, pan = pan, rate = 1f)
    }

    /** 选红药丸打出「Wake up, Neo…」时播放进场人声（未放置对应音频文件时静默跳过）。 */
    fun playWakeUp(context: Context, volume: Float = 0.85f) {
        playVoice(context, VoiceCue.WAKE_UP, volume)
    }

    /** 退场回到笔记窗口时播放退场人声（未放置对应音频文件时静默跳过）。 */
    fun playWelcomeBack(context: Context, volume: Float = 0.85f) {
        playVoice(context, VoiceCue.WELCOME_BACK, volume)
    }

    /** 停止并释放当前正在播放的人声。 */
    fun stopVoice() {
        releaseVoicePlayer(voicePlayer)
    }

    /** 进入矩阵空间时启动底层无隙循环环境音并平滑淡入（缺省文件时静默跳过）。 */
    fun startAmbient(
        context: Context,
        volume: Float = AMBIENT_TARGET_VOLUME,
        fadeInMs: Long = AMBIENT_FADE_IN_MS,
    ) {
        val appContext = context.applicationContext
        SoundPrefs.init(appContext)
        if (!SoundPrefs.enabled) return
        val assets = appContext.assets
        var assetFd: android.content.res.AssetFileDescriptor? = null
        for (candidate in ambientAssetCandidates()) {
            val opened = runCatching { assets.openFd(candidate) }.getOrNull()
            if (opened != null) {
                assetFd = opened
                break
            }
        }
        if (assetFd == null) {
            Log.d(MatrixLauncher.TAG, "矩阵环境音槽位未放置文件，跳过：sounds/$AMBIENT_BASE_NAME.{ogg,wav,mp3,m4a}")
            return
        }
        val targetVol = volume.coerceIn(0f, 1f)
        val initialVol = if (fadeInMs <= 0L) targetVol else 0f
        val mp = MediaPlayer()
        val (pGen, fGen) = synchronized(this) {
            stopAmbientLocked()
            val nextPlayerGen = ++ambientPlayerGen
            val nextFadeGen = ++ambientFadeGen
            ambientPlayer = mp
            ambientTargetVol = targetVol
            ambientCurrentVol = initialVol
            ambientPrepared = false
            ambientFrozen = false
            nextPlayerGen to nextFadeGen
        }
        runCatching {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            assetFd.use { fd ->
                mp.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
            }
            mp.isLooping = true
            mp.setVolume(initialVol, initialVol)
            mp.setOnErrorListener { player, what, extra ->
                Log.w(MatrixLauncher.TAG, "矩阵环境音播放失败：$what/$extra")
                synchronized(this) {
                    if (ambientPlayer === player) stopAmbientLocked() else releasePlayerSafe(player)
                }
                true
            }
            mp.setOnPreparedListener { player ->
                val state = synchronized(this) {
                    if (ambientPlayer !== player || ambientPlayerGen != pGen || !SoundPrefs.enabled) {
                        null
                    } else {
                        ambientPrepared = true
                        ambientFrozen
                    }
                } ?: run {
                    releasePlayerSafe(player)
                    return@setOnPreparedListener
                }
                if (state) {
                    // 尚在异步加载阶段就已进入子弹时间：保持静音就绪等待解除，不抢先起播
                    synchronized(this) {
                        if (ambientPlayer === player && ambientPlayerGen == pGen) {
                            ambientCurrentVol = 0f
                            runCatching { player.setVolume(0f, 0f) }
                        }
                    }
                    return@setOnPreparedListener
                }
                runCatching {
                    player.setVolume(initialVol, initialVol)
                    player.start()
                }.onFailure {
                    Log.w(MatrixLauncher.TAG, "矩阵环境音启动失败：${it.message}")
                    synchronized(this) {
                        if (ambientPlayer === player) stopAmbientLocked() else releasePlayerSafe(player)
                    }
                    return@setOnPreparedListener
                }
                if (fadeInMs > 0L) {
                    val activeFadeGen = synchronized(this) {
                        if (ambientPlayer === player && ambientPlayerGen == pGen && !ambientFrozen) {
                            ambientFadeGen
                        } else {
                            -1L
                        }
                    }
                    if (activeFadeGen >= 0L) {
                        scheduleAmbientFade(
                            fadeGen = activeFadeGen,
                            player = player,
                            from = 0f,
                            to = targetVol,
                            durationMs = fadeInMs,
                            onEnd = AmbientFadeEnd.KEEP_PLAYING,
                        )
                    }
                }
            }
            mp.prepareAsync()
        }.onFailure { err ->
            runCatching { assetFd.close() }
            Log.w(MatrixLauncher.TAG, "矩阵环境音加载失败：${err.message}")
            synchronized(this) {
                if (ambientPlayer === mp) stopAmbientLocked() else releasePlayerSafe(mp)
            }
        }
    }

    /** 进入子弹时间时平滑压低并暂停背景循环音，突出纯粹的秒表走秒滴答声。 */
    fun pauseAmbientForFreeze(fadeOutMs: Long = AMBIENT_FREEZE_DUCK_MS) {
        val plan = synchronized(this) {
            ambientFrozen = true
            val player = ambientPlayer ?: return
            cancelAmbientFadeLocked()
            val fGen = ++ambientFadeGen
            if (!ambientPrepared) return
            val fromVol = ambientCurrentVol.coerceIn(0f, 1f)
            if (fadeOutMs <= 0L || fromVol <= 0.001f) {
                ambientCurrentVol = 0f
                runCatching {
                    player.setVolume(0f, 0f)
                    if (player.isPlaying) player.pause()
                }
                return
            }
            Triple(fGen, player, fromVol)
        }
        scheduleAmbientFade(
            fadeGen = plan.first,
            player = plan.second,
            from = plan.third,
            to = 0f,
            durationMs = fadeOutMs,
            onEnd = AmbientFadeEnd.PAUSE_AT_ZERO,
        )
    }

    /** 解除子弹时间后留出短暂恢复冲击空间，再平滑恢复并淡入背景循环音。 */
    fun resumeAmbientFromFreeze(
        delayMs: Long = AMBIENT_UNFREEZE_DELAY_MS,
        fadeInMs: Long = AMBIENT_UNFREEZE_FADE_MS,
    ) {
        val plan = synchronized(this) {
            ambientFrozen = false
            val player = ambientPlayer ?: return
            cancelAmbientFadeLocked()
            if (!SoundPrefs.enabled) {
                stopAmbientLocked()
                return
            }
            val fGen = ++ambientFadeGen
            if (!ambientPrepared) return
            Triple(fGen, player, ambientTargetVol)
        }
        val fGen = plan.first
        val player = plan.second
        val targetVol = plan.third
        val resumeTask = Runnable {
            val fromVol = synchronized(this@MatrixAudio) {
                ambientDelayRunnable = null
                if (ambientPlayer !== player || ambientFadeGen != fGen || ambientFrozen || !SoundPrefs.enabled) {
                    return@Runnable
                }
                val startVol = ambientCurrentVol.coerceIn(0f, targetVol)
                val destVol = if (fadeInMs <= 0L) targetVol else startVol
                ambientCurrentVol = destVol
                runCatching {
                    player.setVolume(destVol, destVol)
                    if (!player.isPlaying) player.start()
                }.onFailure {
                    Log.w(MatrixLauncher.TAG, "恢复矩阵环境音失败：${it.message}")
                    if (ambientPlayer === player) stopAmbientLocked()
                    return@Runnable
                }
                if (fadeInMs <= 0L) return@Runnable
                startVol
            }
            scheduleAmbientFade(
                fadeGen = fGen,
                player = player,
                from = fromVol,
                to = targetVol,
                durationMs = fadeInMs,
                onEnd = AmbientFadeEnd.KEEP_PLAYING,
            )
        }
        if (delayMs <= 0L) {
            mainHandler.post(resumeTask)
        } else {
            synchronized(this) {
                if (ambientPlayer !== player || ambientFadeGen != fGen || ambientFrozen) return
                ambientDelayRunnable = resumeTask
            }
            mainHandler.postDelayed(resumeTask, delayMs)
        }
    }

    /** 退出矩阵空间时平滑淡出环境音并在淡出完成后释放播放器。 */
    fun fadeOutAmbient(durationMs: Long = AMBIENT_FADE_OUT_NORMAL_MS) {
        val plan = synchronized(this) {
            ambientFrozen = false
            val player = ambientPlayer ?: return
            val fromVol = ambientCurrentVol.coerceIn(0f, 1f)
            cancelAmbientFadeLocked()
            val fGen = ++ambientFadeGen
            if (durationMs <= 0L || fromVol <= 0.001f) {
                stopAmbientLocked()
                return
            }
            Triple(fGen, player, fromVol)
        }
        scheduleAmbientFade(
            fadeGen = plan.first,
            player = plan.second,
            from = plan.third,
            to = 0f,
            durationMs = durationMs,
            onEnd = AmbientFadeEnd.STOP_AND_RELEASE,
        )
    }

    /** 立即停止并释放矩阵底层环境音。 */
    fun stopAmbient() {
        synchronized(this) {
            stopAmbientLocked()
        }
    }

    private fun scheduleAmbientFade(
        fadeGen: Long,
        player: MediaPlayer,
        from: Float,
        to: Float,
        durationMs: Long,
        onEnd: AmbientFadeEnd,
    ) {
        val startMs = SystemClock.uptimeMillis()
        val runnable = object : Runnable {
            override fun run() {
                val elapsed = SystemClock.uptimeMillis() - startMs
                val vol = ambientFadeVolume(from, to, elapsed, durationMs)
                val done = elapsed >= durationMs
                val keepGoing = synchronized(this@MatrixAudio) {
                    if (ambientPlayer !== player || ambientFadeGen != fadeGen) return@synchronized false
                    ambientCurrentVol = vol
                    runCatching { player.setVolume(vol, vol) }
                    if (done) {
                        ambientFadeRunnable = null
                        when (onEnd) {
                            AmbientFadeEnd.KEEP_PLAYING -> Unit
                            AmbientFadeEnd.PAUSE_AT_ZERO -> {
                                ambientCurrentVol = 0f
                                runCatching {
                                    player.setVolume(0f, 0f)
                                    if (player.isPlaying) player.pause()
                                }
                            }
                            AmbientFadeEnd.STOP_AND_RELEASE -> stopAmbientLocked()
                        }
                        return@synchronized false
                    }
                    true
                }
                if (keepGoing) {
                    mainHandler.postDelayed(this, 33L)
                }
            }
        }
        synchronized(this) {
            if (ambientPlayer !== player || ambientFadeGen != fadeGen) return
            cancelAmbientFadeLocked()
            ambientFadeRunnable = runnable
        }
        mainHandler.post(runnable)
    }

    private fun cancelAmbientFadeLocked() {
        ambientFadeRunnable?.let {
            ambientFadeRunnable = null
            mainHandler.removeCallbacks(it)
        }
        ambientDelayRunnable?.let {
            ambientDelayRunnable = null
            mainHandler.removeCallbacks(it)
        }
    }

    private fun stopAmbientLocked() {
        ambientPlayerGen++
        ambientFadeGen++
        cancelAmbientFadeLocked()
        ambientPrepared = false
        ambientFrozen = false
        ambientCurrentVol = 0f
        val target = ambientPlayer ?: return
        ambientPlayer = null
        releasePlayerSafe(target)
    }

    private fun releasePlayerSafe(target: MediaPlayer?) {
        if (target == null) return
        runCatching {
            if (target.isPlaying) target.stop()
        }
        runCatching { target.release() }
    }

    private fun playVoice(context: Context, cue: VoiceCue, volume: Float) {
        val appContext = context.applicationContext
        SoundPrefs.init(appContext)
        if (!SoundPrefs.enabled) return
        val assets = appContext.assets
        var assetFd: android.content.res.AssetFileDescriptor? = null
        for (candidate in voiceAssetCandidates(cue.baseName)) {
            val opened = runCatching { assets.openFd(candidate) }.getOrNull()
            if (opened != null) {
                assetFd = opened
                break
            }
        }
        if (assetFd == null) {
            Log.d(MatrixLauncher.TAG, "矩阵人声槽位未放置文件，跳过：sounds/${cue.baseName}.{wav,mp3,m4a,ogg}")
            return
        }
        val v = volume.coerceIn(0f, 1f)
        val mp = MediaPlayer()
        runCatching {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            assetFd.use { fd ->
                mp.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
            }
            mp.setVolume(v, v)
            mp.setOnCompletionListener { releaseVoicePlayer(it) }
            mp.setOnErrorListener { player, what, extra ->
                Log.w(MatrixLauncher.TAG, "矩阵人声播放失败(${cue.baseName})：$what/$extra")
                releaseVoicePlayer(player)
                true
            }
            mp.setOnPreparedListener { player ->
                val shouldStart = synchronized(this) {
                    voicePlayer === player && SoundPrefs.enabled
                }
                if (shouldStart) {
                    runCatching { player.start() }.onFailure {
                        Log.w(MatrixLauncher.TAG, "矩阵人声启动失败(${cue.baseName})：${it.message}")
                        releaseVoicePlayer(player)
                    }
                } else {
                    releaseVoicePlayer(player)
                }
            }
            synchronized(this) {
                releaseVoicePlayer(voicePlayer)
                voicePlayer = mp
            }
            mp.prepareAsync()
        }.onFailure { err ->
            runCatching { assetFd.close() }
            Log.w(MatrixLauncher.TAG, "矩阵人声加载失败(${cue.baseName})：${err.message}")
            releaseVoicePlayer(mp)
        }
    }

    private fun releaseVoicePlayer(target: MediaPlayer?) {
        if (target == null) return
        synchronized(this) {
            if (voicePlayer === target) {
                voicePlayer = null
            }
        }
        runCatching {
            if (target.isPlaying) target.stop()
        }
        runCatching { target.release() }
    }

    private fun play(cue: Cue, volume: Float, pan: Float, rate: Float, loop: Int = 0): Int {
        val sp = pool ?: return 0
        if (!SoundPrefs.enabled) return 0
        val idx = cue.ordinal
        if (!loaded[idx] || sampleIds[idx] == 0) return 0
        val p = pan.coerceIn(-0.90f, 0.90f)
        val left = (volume * min(1f, 1f - p)).coerceIn(0f, 1f)
        val right = (volume * min(1f, 1f + p)).coerceIn(0f, 1f)
        return sp.play(sampleIds[idx], left, right, 1, loop, rate.coerceIn(0.5f, 2f))
    }

    /** 计算空间声源相对头部的左右声道偏置 (-1 左 .. +1 右)。 */
    fun stereoPan(source: P3, eye: P3, headForward: P3): Float {
        val flatFwd = P3(headForward.x, 0f, headForward.z).normalized()
        if (flatFwd.lengthSquared() < 0.2f) return 0f
        val headRight = flatFwd.cross(P3.UP).normalized()
        val rel = (source - eye).normalized()
        return max(-0.85f, min(0.85f, rel.dot(headRight)))
    }
}
