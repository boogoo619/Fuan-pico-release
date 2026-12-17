package com.fuan.notes.ui.matrix

import android.os.SystemClock
import android.util.Log
import com.fuan.notes.data.SoundPrefs
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.LoadType
import com.pico.spatial.core.ecs.ObjectAudioComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.audio.AudioPlayerController
import com.pico.spatial.core.ecs.audio.Directivity
import com.pico.spatial.core.ecs.audio.DistanceAttenuationMode
import com.pico.spatial.core.ecs.resource.AudioResource
import com.pico.spatial.core.math.Vector3

/**
 * 矩阵模式手部 3D 空间音频纯逻辑规格（零 SDK 依赖，可直接跑 JVM 单测）：
 * - 左右手各分配独立声道槽位（0 = 左手，1 = 右手）；
 * - 涵盖「雨滴落手」、「时间静止（含静止期秒表滴答循环）」、「时间恢复」四类手部强绑定音频资产；
 * - 速度联动音高/音量及手部空间锚点偏移（静止期间置于施法掌心前方 4 cm 冲击波核心）。
 */
internal object MatrixHandAudioSpec {
    const val HAND_LEFT = 0
    const val HAND_RIGHT = 1
    const val HAND_COUNT = 2

    const val SOUND_RADIUS_M = 0.32f
    const val REVERB_VOLUME = 0.35f
    const val FREEZE_VOLUME = 0.85f
    const val FREEZE_TICK_VOLUME = 0.78f
    const val RELEASE_VOLUME = 0.85f
    const val RIPPLE_MIN_INTERVAL_MS = 145L

    enum class HandCue(
        val resourceName: String,
        val assetPath: String,
        val loop: Boolean,
    ) {
        DROPLET_BOUNCE("matrix_hand_ripple", "asset://sounds/matrix-ripple.wav", false),
        FREEZE("matrix_hand_freeze", "asset://sounds/matrix-freeze.wav", false),
        FREEZE_TICK("matrix_hand_freeze_tick", "asset://sounds/matrix-freeze-tick.wav", true),
        RELEASE("matrix_hand_release", "asset://sounds/matrix-release.wav", false),
    }

    fun rippleRate(speedNorm: Float): Float =
        0.88f + 0.36f * speedNorm.coerceIn(0f, 1f)

    fun rippleVolume(speedNorm: Float): Float =
        0.38f + 0.34f * speedNorm.coerceIn(0f, 1f)

    fun handAnchorPosition(palmCenter: P3, palmNormal: P3, isFreezeOwner: Boolean): P3 =
        if (isFreezeOwner) palmCenter + palmNormal * 0.04f else palmCenter
}

/** 已加载并标记为全局的共享 [AudioResource] 集合，生命周期结束时统一手动 [close]。 */
internal class MatrixHandAudioAssets(
    val resources: Map<MatrixHandAudioSpec.HandCue, AudioResource>,
) {
    fun close() {
        for (res in resources.values) {
            runCatching { res.close() }
        }
    }
}

/**
 * 矩阵模式双手机位 3D 空间音频播放器（全部 ECS 操作在主线程调用）：
 * - 创建长生命周期 `MatrixLeftHandAudio` / `MatrixRightHandAudio` 两个实体并挂全向 `ObjectAudioComponent`；
 * - 复用 2 手 × 4 槽位共 8 个预准备 [AudioPlayerController]，严格控制在单应用 40 个并发上限以内；
 * - 若底层资源未就绪或播放异常，返回 `false` 供调用方无缝回退到 [MatrixAudio] 的 `SoundPool`。
 */
internal class MatrixHandAudio {
    private val leftEntity = createHandEntity("MatrixLeftHandAudio")
    private val rightEntity = createHandEntity("MatrixRightHandAudio")
    private val entities = arrayOf(leftEntity, rightEntity)

    private var assets: MatrixHandAudioAssets? = null
    private val controllers = Array(MatrixHandAudioSpec.HAND_COUNT) {
        arrayOfNulls<AudioPlayerController>(MatrixHandAudioSpec.HandCue.entries.size)
    }
    private val lastRippleMs = LongArray(MatrixHandAudioSpec.HAND_COUNT)
    private var disposed = false

    fun attachTo(root: Entity) {
        if (disposed) return
        for (entity in entities) {
            entity.enabled = true
            root.addChild(entity)
        }
    }

    fun bindAssets(loaded: MatrixHandAudioAssets) {
        if (disposed) {
            loaded.close()
            return
        }
        assets?.close()
        assets = loaded
        var readyCount = 0
        for (slot in 0 until MatrixHandAudioSpec.HAND_COUNT) {
            val entity = entities[slot]
            for (cue in MatrixHandAudioSpec.HandCue.entries) {
                val res = loaded.resources[cue] ?: continue
                runCatching {
                    val ctrl = entity.prepareAudio(res)
                    if (ctrl.valid) {
                        ctrl.setLoop(cue.loop)
                        controllers[slot][cue.ordinal]?.let { old ->
                            runCatching { old.stop() }
                            runCatching { old.close() }
                        }
                        controllers[slot][cue.ordinal] = ctrl
                        readyCount++
                    } else {
                        runCatching { ctrl.close() }
                    }
                }.onFailure { err ->
                    Log.w(MatrixLauncher.TAG, "手部空间音频准备失败(slot=$slot, ${cue.name}): ${err.message}")
                }
            }
        }
        Log.i(MatrixLauncher.TAG, "矩阵手部 3D 空间音频已绑定：$readyCount / 8 槽位就绪")
    }

    fun updateHandPosition(handSlot: Int, position: P3) {
        if (disposed || handSlot !in 0 until MatrixHandAudioSpec.HAND_COUNT) return
        if (!position.x.isFinite() || !position.y.isFinite() || !position.z.isFinite()) return
        val entity = entities[handSlot]
        if (!entity.valid) return
        val tc = entity.components.get<TransformComponent>()
            ?: TransformComponent().also { entity.components.set(it) }
        tc.position = Vector3(position.x, position.y, position.z)
    }

    fun playRipple(handSlot: Int, position: P3, speedNorm: Float): Boolean {
        if (!SoundPrefs.enabled) return true
        if (disposed || handSlot !in 0 until MatrixHandAudioSpec.HAND_COUNT) return false
        val nowMs = SystemClock.uptimeMillis()
        if (nowMs - lastRippleMs[handSlot] < MatrixHandAudioSpec.RIPPLE_MIN_INTERVAL_MS) {
            return true
        }
        updateHandPosition(handSlot, position)
        val ok = trigger(
            slot = handSlot,
            cue = MatrixHandAudioSpec.HandCue.DROPLET_BOUNCE,
            volume = MatrixHandAudioSpec.rippleVolume(speedNorm),
            rate = MatrixHandAudioSpec.rippleRate(speedNorm),
        )
        if (ok) lastRippleMs[handSlot] = nowMs
        return ok
    }

    fun playFreeze(handSlot: Int, position: P3): Boolean {
        stopFreeze()
        if (!SoundPrefs.enabled) return true
        if (disposed || handSlot !in 0 until MatrixHandAudioSpec.HAND_COUNT) return false
        updateHandPosition(handSlot, position)
        return trigger(
            slot = handSlot,
            cue = MatrixHandAudioSpec.HandCue.FREEZE,
            volume = MatrixHandAudioSpec.FREEZE_VOLUME,
            rate = 1f,
        )
    }

    fun startFreezeTickLoop(handSlot: Int, position: P3): Boolean {
        if (!SoundPrefs.enabled) {
            stopFreeze()
            return true
        }
        if (disposed || handSlot !in 0 until MatrixHandAudioSpec.HAND_COUNT) return false
        updateHandPosition(handSlot, position)
        val existing = controllers[handSlot][MatrixHandAudioSpec.HandCue.FREEZE_TICK.ordinal]
        if (existing != null && existing.valid && existing.isPlaying()) {
            return true
        }
        return trigger(
            slot = handSlot,
            cue = MatrixHandAudioSpec.HandCue.FREEZE_TICK,
            volume = MatrixHandAudioSpec.FREEZE_TICK_VOLUME,
            rate = 1f,
        )
    }

    fun stopFreeze() {
        for (slot in 0 until MatrixHandAudioSpec.HAND_COUNT) {
            stopCue(slot, MatrixHandAudioSpec.HandCue.FREEZE)
            stopCue(slot, MatrixHandAudioSpec.HandCue.FREEZE_TICK)
        }
    }

    fun playRelease(handSlot: Int, position: P3?): Boolean {
        stopFreeze()
        if (!SoundPrefs.enabled) return true
        if (disposed || handSlot !in 0 until MatrixHandAudioSpec.HAND_COUNT) return false
        if (position != null) {
            updateHandPosition(handSlot, position)
        }
        return trigger(
            slot = handSlot,
            cue = MatrixHandAudioSpec.HandCue.RELEASE,
            volume = MatrixHandAudioSpec.RELEASE_VOLUME,
            rate = 1f,
        )
    }

    fun stopAll() {
        for (slot in 0 until MatrixHandAudioSpec.HAND_COUNT) {
            for (cue in MatrixHandAudioSpec.HandCue.entries) {
                stopCue(slot, cue)
            }
        }
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        for (slot in 0 until MatrixHandAudioSpec.HAND_COUNT) {
            for (i in controllers[slot].indices) {
                val ctrl = controllers[slot][i] ?: continue
                controllers[slot][i] = null
                runCatching { if (ctrl.valid && ctrl.isPlaying()) ctrl.stop() }
                runCatching { ctrl.close() }
            }
        }
        assets?.close()
        assets = null
    }

    private fun stopCue(slot: Int, cue: MatrixHandAudioSpec.HandCue) {
        val ctrl = controllers[slot][cue.ordinal] ?: return
        runCatching {
            if (ctrl.valid && ctrl.isPlaying()) ctrl.stop()
        }
    }

    private fun trigger(
        slot: Int,
        cue: MatrixHandAudioSpec.HandCue,
        volume: Float,
        rate: Float,
    ): Boolean {
        if (disposed) return false
        val loaded = assets ?: return false
        val res = loaded.resources[cue] ?: return false
        if (!res.valid) return false
        val entity = entities[slot]
        if (!entity.valid) return false

        val idx = cue.ordinal
        var ctrl = controllers[slot][idx]
        if (ctrl == null || !ctrl.valid) {
            ctrl?.let { runCatching { it.close() } }
            ctrl = runCatching { entity.prepareAudio(res) }.getOrNull()
            if (ctrl == null || !ctrl.valid) {
                ctrl?.let { runCatching { it.close() } }
                controllers[slot][idx] = null
                return false
            }
            controllers[slot][idx] = ctrl
        }

        if (playPrepared(ctrl, cue.loop, volume, rate)) {
            return true
        }

        // 若复用 controller 播放失败，关闭旧槽位并按需重建一次
        runCatching { ctrl.stop() }
        runCatching { ctrl.close() }
        controllers[slot][idx] = null
        val rebuilt = runCatching { entity.prepareAudio(res) }.getOrNull()
        if (rebuilt == null || !rebuilt.valid) {
            rebuilt?.let { runCatching { it.close() } }
            Log.w(MatrixLauncher.TAG, "手部空间音频重建失败(slot=$slot, ${cue.name})")
            return false
        }
        controllers[slot][idx] = rebuilt
        val retryOk = playPrepared(rebuilt, cue.loop, volume, rate)
        if (!retryOk) {
            Log.w(MatrixLauncher.TAG, "手部空间音频播放失败(slot=$slot, ${cue.name})")
        }
        return retryOk
    }

    private fun playPrepared(
        ctrl: AudioPlayerController,
        loop: Boolean,
        volume: Float,
        rate: Float,
    ): Boolean = runCatching {
        if (ctrl.isPlaying() || ctrl.isCompleted()) {
            ctrl.stop()
        }
        ctrl.seekTo(0L)
        ctrl.setLoop(loop)
        ctrl.setPlaybackSpeed(rate.coerceIn(0.25f, 4.0f))
        ctrl.setVolume(volume.coerceIn(0f, 1f))
        ctrl.play()
    }.getOrDefault(false)

    companion object {
        private fun createHandEntity(name: String): Entity = Entity().apply {
            setName(name)
            components.set(
                TransformComponent().apply {
                    position = Vector3(0f, 1.2f, -0.4f)
                },
            )
            components.set(
                ObjectAudioComponent(
                    volume = 1.0f,
                    directivity = Directivity(0.0f, 0.0f),
                    distanceAttenuationMode = DistanceAttenuationMode.INVERSE_SQUARED,
                    reverbVolume = MatrixHandAudioSpec.REVERB_VOLUME,
                    soundRadiusLevel = MatrixHandAudioSpec.SOUND_RADIUS_M,
                ),
            )
        }

        /** 在后台 IO 线程预加载全部手部空间音频资源，并标为全局避免销毁子实体时被联动释放。 */
        fun loadAssets(): MatrixHandAudioAssets {
            val map = LinkedHashMap<MatrixHandAudioSpec.HandCue, AudioResource>(
                MatrixHandAudioSpec.HandCue.entries.size,
            )
            for (cue in MatrixHandAudioSpec.HandCue.entries) {
                runCatching {
                    val res = AudioResource.load(
                        name = cue.resourceName,
                        path = cue.assetPath,
                        loadType = LoadType.FROM_ASSETS,
                    )
                    if (res.valid) {
                        res.toGlobal()
                        map[cue] = res
                    } else {
                        runCatching { res.close() }
                        Log.w(MatrixLauncher.TAG, "手部空间音频资源无效：${cue.assetPath}")
                    }
                }.onFailure { err ->
                    Log.w(MatrixLauncher.TAG, "手部空间音频资源加载失败(${cue.assetPath})：${err.message}")
                }
            }
            return MatrixHandAudioAssets(map)
        }
    }
}
