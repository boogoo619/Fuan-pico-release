package com.fuan.notes.ui.starfield

import android.util.Log
import com.fuan.notes.core.ai.AgentEvent
import com.fuan.notes.core.ai.GuideLightCue
import com.fuan.notes.core.ai.GuideLightForm
import com.fuan.notes.core.ai.GuideLightMachine
import com.fuan.notes.core.ai.GuideLightPalette
import com.fuan.notes.core.ai.GuideLightShape
import com.fuan.notes.core.ai.GuideLightTuning
import com.fuan.notes.core.ai.GuideVec
import com.fuan.notes.core.ai.GuideWaveField
import com.fuan.notes.core.ai.GuideWaveSweep
import com.fuan.notes.core.ai.toGuideLocal
import com.fuan.notes.core.starfield.V3
import com.fuan.notes.ui.common.GuideSilkState
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.LoadType
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ObjectAudioComponent
import com.pico.spatial.core.ecs.SortAsUIElementComponent
import com.pico.spatial.core.ecs.audio.AudioPlayerController
import com.pico.spatial.core.ecs.audio.DistanceAttenuationMode
import com.pico.spatial.core.ecs.resource.AudioResource
import com.pico.spatial.core.ecs.resource.TextureResource
import kotlin.math.max
import kotlin.math.min

private val SEARCH_WAVE_COLOR = GuideLightPalette.tinted(0x9BC7FF).wave

/** 底座上方的丝带与提示音共用锚点。场景中的搜索光波独立播放至扫过结果。 */
internal class StarGuideLight(
    texture: TextureResource,
    private val scene: StarFieldScene,
    private val panel: Entity,
    private val silk: GuideSilkState,
    private val soundEnabled: () -> Boolean,
) {
    val waveEntity = Entity().apply { setName("starfield.guide.wave") }
    val audio = Entity().apply { setName("starfield.guide.audio") }
    private val material = StarFieldAtlas.material(texture).apply { toGlobal() }
    private val waveBatch = StarQuadBatch("starfield.guide.wave", WAVE_CAPACITY, EXTENT)
    private var usedWave = 0
    var machine = GuideLightMachine()
        private set
    val waves = GuideWaveField()
    var reduceMotion = false
    private var placement: V3? = null
    private var lastTime: Double? = null
    private var wavesSent = 0
    private var waveSearchStart: Double? = null
    private val pendingCues = ArrayList<GuideLightCue>()
    private val sounds = HashMap<GuideLightCue, AudioResource>()
    private val controllers = HashMap<GuideLightCue, AudioPlayerController>()

    var target: () -> V3? = { null }
    var resolve: (List<String>) -> V3? = { null }
    var previewShowing: () -> Boolean = { false }
    var dockDrawerOpen: () -> Boolean = { false }
    var onWaveBurst: () -> Unit = {}

    init {
        waveEntity.components.set(SortAsUIElementComponent(StarFieldScene.LAYER_WAVE))
        waveEntity.components.set(ModelComponent(waveBatch.mesh.mesh, material))
        for (q in 0 until WAVE_CAPACITY) waveBatch.hide(q)
        waveBatch.upload()
        runCatching {
            audio.components.set(ObjectAudioComponent().apply {
                volume = VOLUME
                distanceAttenuationMode = DistanceAttenuationMode.FIXED
                reverbVolume = 0f
            })
            for ((cue, name) in listOf(GuideLightCue.APPEAR_SOUND to "guide-appear", GuideLightCue.DONE_SOUND to "guide-done")) {
                val res = AudioResource.load(name, "asset://sounds/$name.wav", LoadType.FROM_ASSETS).apply { toGlobal() }
                sounds[cue] = res
                val ctrl = audio.prepareAudio(res)
                if (ctrl.valid) {
                    ctrl.setLoop(false)
                    ctrl.setVolume(1f)
                    controllers[cue] = ctrl
                } else {
                    runCatching { ctrl.close() }
                }
            }
        }.onFailure { Log.w(TAG, "引路光音效没载入：${it.javaClass.simpleName} ${it.message}") }
    }

    fun handle(event: AgentEvent, now: Double) {
        pendingCues += machine.handle(event, now)
    }

    fun hide() {
        machine = GuideLightMachine()
        pendingCues.clear()
        waves.clear()
        placement = null
        waveSearchStart = null
        scene.setWaveSearching(false)
        for (k in 0 until usedWave) waveBatch.hide(k)
        usedWave = 0
        waveBatch.upload()
        panel.enabled = false
        silk.update(machine, 0.0, reduceMotion, null)
    }

    fun tick(now: Double, head: V3, forward: V3) {
        val dt = lastTime?.let { (now - it).coerceIn(0.0, 0.1) } ?: 0.0
        lastTime = now
        machine.tick(now)
        val searching = machine.isVisible && machine.waveStart != null && machine.waveStop == null
        scene.setWaveSearching(searching && !reduceMotion)
        if (!machine.isVisible && machine.phrase == null) {
            if (placement != null) {
                panel.enabled = false
                silk.update(machine, now, reduceMotion, null)
                placement = null
                waveSearchStart = null
            }
            writeWaves(now, head)
            return
        }
        // 预览卡下沿与底座之间只有一小段间隙，限位以免覆盖发送按钮。
        val goal = GuideLightShape.anchor(head.g(), forward.g(), previewShowing(), dockDrawerOpen()).position.v()
        val at = goal.copy(y = max(goal.y, head.y - 0.37f))
        val cur = placement
        val pos = if (cur == null || reduceMotion) at else cur + (at - cur) * (dt / 0.35).toFloat()
        placement = pos
        val (yaw, pitch) = facing(pos, head)
        audio.place(pos)
        panel.place(pos, yaw, pitch, scene.ptScale * max(pos.distance(head), 0.3f))
        if (pendingCues.isNotEmpty()) {
            val on = soundEnabled()
            for (cue in pendingCues) {
                if (!on) continue
                val ctrl = controllers[cue]
                if (ctrl != null && ctrl.valid) {
                    runCatching {
                        if (ctrl.isPlaying() || ctrl.isCompleted()) ctrl.stop()
                        ctrl.seekTo(0L)
                        ctrl.play()
                    }
                }
            }
            pendingCues.clear()
        }
        val to = when (machine.form) {
            GuideLightForm.FINISH -> resolve(machine.sendToward)
            GuideLightForm.REACH -> target()
            else -> null
        }
        val reach = to?.g()?.toGuideLocal(pos.g(), yaw)
        silk.update(machine, now, reduceMotion, reach)
        panel.enabled = true

        val start = machine.waveStart
        if (start != null && !reduceMotion) {
            if (waveSearchStart != start) { waveSearchStart = start; wavesSent = 0 }
            val stop = machine.waveStop ?: now
            while (start + wavesSent * GuideLightTuning.WAVE_EVERY <= min(stop, now)) {
                val plan = GuideWaveSweep.plan(scene.farthestFrom(pos))
                waves.burst(pos.g(), now, plan, SEARCH_WAVE_COLOR * machine.opacity(now))
                onWaveBurst()
                wavesSent++
            }
        }
        writeWaves(now, head)
    }

    private fun writeWaves(now: Double, head: V3) {
        var qw = 0
        waves.draw(now) { m ->
            if (qw < WAVE_CAPACITY) {
                val c = m.color
                waveBatch.quad(qw, m.position.v(), m.half, StarFieldAtlas.Cell.HALO, StarFieldAtlas.pack(c.x, c.y, c.z), head)
                qw++
            }
        }
        if (qw != 0 || usedWave != 0) {
            for (k in qw until usedWave) waveBatch.hide(k)
            usedWave = qw
            waveBatch.upload()
        }
    }

    fun dispose() {
        controllers.values.forEach { ctrl ->
            runCatching { ctrl.stop() }
            runCatching { ctrl.close() }
        }
        controllers.clear()
        runCatching { audio.stopAllAudio() }
        sounds.values.forEach { runCatching { it.close() } }
        sounds.clear()
        runCatching { material.close() }
    }

    companion object {
        private const val TAG = "FuanStar"
        const val WAVE_CAPACITY = 2600
        const val EXTENT = 70f
        const val VOLUME = 0.25f
    }
}

private fun V3.g() = GuideVec(x, y, z)
private fun GuideVec.v() = V3(x, y, z)
