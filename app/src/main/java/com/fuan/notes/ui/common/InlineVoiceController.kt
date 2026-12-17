package com.fuan.notes.ui.common

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fuan.notes.core.ai.AgentError
import com.fuan.notes.core.ai.AgentEvent
import com.fuan.notes.core.ai.AgentEventHub
import com.fuan.notes.core.ai.AgentOutcome
import com.fuan.notes.core.ai.AgentPhase
import com.fuan.notes.core.ai.AiService
import com.fuan.notes.core.ai.SpeechHotwords
import com.fuan.notes.core.ai.SpeechSession
import com.fuan.notes.core.ai.UtteranceEndpointer
import com.fuan.notes.core.ai.VoiceAgent
import com.fuan.notes.core.ai.VoiceAgentRunner
import com.fuan.notes.core.ai.VoiceEndMode
import com.fuan.notes.data.VaultRepository
import com.fuan.notes.data.ai.AiServices
import com.fuan.notes.data.ai.MicrophoneCapture
import com.fuan.notes.data.ai.VoicePrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 轻量嵌入式语音输入控制器（拍后弹窗、照片意图胶囊、灯箱 AI 读图面板共用）：
 * - 100% 复用 [VoiceAgentRunner] 与设置页 [VoicePrefs.endMode]（自动停顿提交 / 手动点击发送）；
 * - 严格保持与底栏中央麦克风一致的三态切换、未开口静默退出、`VoiceCancelCommand` 取消及识别后直接提交行为。
 */
internal class InlineVoiceController(
    private val repo: VaultRepository,
    private val context: Context,
    private val scope: CoroutineScope,
    private val onUtterance: (String) -> Unit,
    private val onNotice: (String) -> Unit,
    private val onMissingSpeechConfig: () -> Unit = { onNotice("请在设置 → AI 服务中配置语音识别") },
) {
    var runnerState by mutableStateOf(VoiceAgentRunner.State.IDLE)
        private set
    var audioLevel by mutableFloatStateOf(0f)
        private set

    val listening: Boolean get() = runnerState == VoiceAgentRunner.State.LISTENING
    val recognizing: Boolean get() = runnerState == VoiceAgentRunner.State.RECOGNIZING
    val active: Boolean get() = runnerState != VoiceAgentRunner.State.IDLE

    private var runner: VoiceAgentRunner? = null
    private var eventJob: Job? = null

    fun currentEndMode(): VoiceEndMode {
        VoicePrefs.init(context)
        return VoicePrefs.endMode
    }

    fun press() {
        val existing = runner
        when (existing?.state) {
            VoiceAgentRunner.State.LISTENING -> {
                existing.press({ MicrophoneCapture.open(context) }, {})
                return
            }
            VoiceAgentRunner.State.RECOGNIZING, VoiceAgentRunner.State.RUNNING -> {
                stop()
                return
            }
            else -> Unit
        }

        AiServices.init(context)
        VoicePrefs.init(context)
        val config = AiServices.config
        if (!config.isConfigured(AiService.SPEECH)) {
            onMissingSpeechConfig()
            return
        }
        if (!MicrophoneCapture.granted(context)) {
            MicrophoneCapture.requestPermission(context)
            onNotice("需要麦克风权限才能语音输入")
            return
        }

        stop()
        val hub = AgentEventHub()
        val bridgeAgent = object : VoiceAgent {
            override suspend fun run(utterance: String): AgentOutcome {
                val text = utterance.trim()
                if (text.isNotEmpty()) {
                    withContext(Dispatchers.Main.immediate) {
                        onUtterance(text)
                    }
                }
                return AgentOutcome.Completed(emptyList())
            }

            override fun stop() = Unit
            override suspend fun reset() = Unit
        }
        val activeRunner = VoiceAgentRunner(bridgeAgent, hub, scope) {
            SpeechSession(
                config = config,
                hotwords = SpeechHotwords.from(repo.index),
                events = hub,
                endpointing = UtteranceEndpointer.Tuning(mode = VoicePrefs.endMode),
            )
        }
        runner = activeRunner
        eventJob = scope.launch {
            hub.stream().collect { ev ->
                runnerState = activeRunner.state
                when (ev) {
                    is AgentEvent.AudioLevel -> audioLevel = ev.level.toFloat()
                    is AgentEvent.VoiceCancelled -> onNotice("已取消")
                    is AgentEvent.Phase -> {
                        if (ev.phase == AgentPhase.DID_NOT_HEAR) {
                            onNotice("没听清，请再说一次")
                        }
                    }
                    is AgentEvent.Finished -> {
                        runnerState = activeRunner.state
                        audioLevel = 0f
                        val outcome = ev.outcome
                        if (outcome is AgentOutcome.Failed) {
                            onNotice(formatSpeechError(outcome.error))
                        }
                    }
                    else -> Unit
                }
            }
        }
        activeRunner.press({ MicrophoneCapture.open(context) }, {})
    }

    fun stop() {
        runner?.stop()
        runner = null
        eventJob?.cancel()
        eventJob = null
        runnerState = VoiceAgentRunner.State.IDLE
        audioLevel = 0f
    }

    fun dispose() {
        stop()
    }

    private fun formatSpeechError(error: AgentError): String = when (error) {
        AgentError.Timeout -> "语音识别超时，请重试"
        AgentError.NotConfigured -> "尚未配置语音识别"
        is AgentError.Http -> "语音识别服务返回 ${error.status}"
        is AgentError.Transport -> "麦克风或网络不可用"
        is AgentError.BadResponse -> "语音识别失败，请重试"
    }
}
