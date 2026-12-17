package com.fuan.notes.core.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

/** 语音按钮背后能跑一句话的 AI（星图的 [StarAgent]、画布的 [CanvasAgent]）。 */
interface VoiceAgent {
    suspend fun run(utterance: String): AgentOutcome
    suspend fun run(utterance: String, excludeOnboarding: Boolean): AgentOutcome = run(utterance)
    fun stop()
    suspend fun reset()
}

/**
 * 左手面板「语音」按钮背后的状态机（visionOS `VoiceAgentRunner`）：听 → 识别 → 运行 Agent，任何时候可以停止。
 * 麦克风由调用方提供（App 侧 AudioRecord 薄壳），这里只要一条 16 kHz 16 位单声道 PCM 的 [Flow]（约 100 ms 一块）。
 *
 * 按钮语义（star-map-ai.md 第 2 节）：空闲时开始说话；说话中再点一次 = 说完了、提交；
 * 识别中或 AI 运行中点 = 停止（已完成的动画保留）。
 * [press] / [stop] 不挂起，可直接在点击回调里调用。
 */
class VoiceAgentRunner(
    private val agent: VoiceAgent,
    private val events: AgentEventHub,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val makeSpeech: () -> SpeechSession,
) {
    enum class State { IDLE, LISTENING, RECOGNIZING, RUNNING }

    private val lock = Any()
    @Volatile var state: State = State.IDLE
        private set
    private var task: Job? = null
    private var speech: SpeechSession? = null
    private var stopAudio: (() -> Unit)? = null
    private var feedLoop: Job? = null
    private var generation = 0
    @Volatile private var manualSubmit = false

    /** 面板的语音按钮。`audio` 在开始听时调用一次，返回麦克风的 PCM 流；抛异常按「麦克风不可用」处理。 */
    fun press(audio: () -> Flow<ByteArray>, stopAudio: () -> Unit) {
        when (synchronized(lock) { state }) {
            State.IDLE -> synchronized(lock) {
                generation++
                val gen = generation
                manualSubmit = false
                this.stopAudio = stopAudio
                setState(State.LISTENING)
                task = scope.launch {
                    try {
                        listen(audio, gen)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // 不该发生（建连、识别、Agent 都自己接住了错误）；兜一层，免得漏到作用域外让应用崩溃
                        fail(gen, AgentError.Transport("语音"))
                    }
                }
            }
            // 说完了：不等下一块音频，立刻结束录音并提交。
            State.LISTENING -> {
                manualSubmit = true
                synchronized(lock) { feedLoop }?.cancel()
            }
            State.RECOGNIZING, State.RUNNING -> stop()
        }
    }

    /** 不经语音直接跑一句并返回执行结果（剧本模式、调试、照片意图路由）。 */
    suspend fun runAndReturn(text: String, excludeOnboarding: Boolean = false): AgentOutcome {
        stop()
        val gen = synchronized(lock) {
            generation++
            setState(State.RUNNING)
            generation
        }
        return try {
            agent.run(text, excludeOnboarding)
        } finally {
            synchronized(lock) { if (generation == gen) setState(State.IDLE) }
        }
    }

    /** 不经语音直接跑一句（剧本模式、调试、自动化）。 */
    suspend fun run(text: String, excludeOnboarding: Boolean = false) {
        runAndReturn(text, excludeOnboarding)
    }

    /** 停止：放弃录音 / 识别，或中断 Agent。 */
    fun stop() {
        val was: State
        val s: SpeechSession?
        val stopMic: (() -> Unit)?
        synchronized(lock) {
            was = state
            generation++
            task?.cancel()
            task = null
            feedLoop?.cancel()
            feedLoop = null
            s = speech
            stopMic = stopAudio
            speech = null
            stopAudio = null
        }
        if (was == State.LISTENING || was == State.RECOGNIZING) {
            stopMic?.invoke()
            s?.cancel()
            events.emit(AgentEvent.Phase(AgentPhase.STOPPED))
            events.emit(AgentEvent.Finished(AgentOutcome.Stopped))
        }
        if (was == State.RUNNING) agent.stop()
        synchronized(lock) { if (was != State.IDLE) setState(State.IDLE) }
    }

    /** 退出星图：停止并清空对话。 */
    suspend fun exit() {
        stop()
        agent.reset()
    }

    private fun setState(s: State) {
        val wasBusy = state != State.IDLE
        state = s
        if (wasBusy != (s != State.IDLE)) events.emit(AgentEvent.Busy(s != State.IDLE))
    }

    private fun current(gen: Int) = synchronized(lock) { generation == gen }

    /** 出错收尾：停麦克风、发「出错」、回到空闲（只对还是这一次的按下生效）。 */
    private fun fail(gen: Int, error: AgentError) {
        val stopMic = synchronized(lock) {
            if (generation != gen) return
            speech = null
            task = null
            stopAudio.also { stopAudio = null }
        }
        stopMic?.invoke()
        events.emit(AgentEvent.Phase(AgentPhase.FAILED))
        events.emit(AgentEvent.Finished(AgentOutcome.Failed(error)))
        synchronized(lock) { if (generation == gen) setState(State.IDLE) }
    }

    private suspend fun listen(audio: () -> Flow<ByteArray>, gen: Int) {
        val session = makeSpeech()
        synchronized(lock) { speech = session }
        session.start()
        val flow = try {
            audio()
        } catch (e: Exception) {
            session.cancel()
            fail(gen, AgentError.Transport("麦克风"))
            return
        }
        val micError = AtomicReference<Throwable?>(null)
        val loop = scope.launch {
            try {
                flow.takeWhile { chunk -> session.feed(chunk) == UtteranceEndpointer.Decision.Listening }.collect()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 录音途中麦克风出错（AudioRecord 读失败等）
                micError.set(e)
            }
        }
        synchronized(lock) { feedLoop = loop }
        loop.join()
        synchronized(lock) { feedLoop = null }
        if (!current(gen) || !currentCoroutineContext().isActive) return
        if (micError.get() != null) {
            session.cancel()
            fail(gen, AgentError.Transport("麦克风"))
            return
        }
        val stopMic = synchronized(lock) { stopAudio.also { stopAudio = null } }
        stopMic?.invoke()
        // 误触后未开口直接点击发送，或手动模式未开口超时：静默退出，不报「没听清」。
        val silentExit = (manualSubmit && !session.hasSpoken) || (session.endMode == VoiceEndMode.MANUAL && !session.hasSpoken)
        if (silentExit) {
            session.cancel()
            synchronized(lock) { speech = null }
            events.emit(AgentEvent.Phase(AgentPhase.STOPPED))
            events.emit(AgentEvent.Finished(AgentOutcome.Stopped))
            synchronized(lock) {
                if (generation == gen) {
                    task = null
                    setState(State.IDLE)
                }
            }
            return
        }
        synchronized(lock) { setState(State.RECOGNIZING) }
        events.emit(AgentEvent.Phase(AgentPhase.UNDERSTANDING))
        val result = session.finish()
        if (!current(gen) || !currentCoroutineContext().isActive) return
        synchronized(lock) { speech = null }
        when (result) {
            is SpeechResult.Text -> {
                if (VoiceCancelCommand.matches(result.text)) {
                    events.emit(AgentEvent.VoiceCancelled)
                    events.emit(AgentEvent.Phase(AgentPhase.STOPPED))
                    events.emit(AgentEvent.Finished(AgentOutcome.Stopped))
                } else {
                    synchronized(lock) { setState(State.RUNNING) }
                    agent.run(result.text)
                }
            }
            SpeechResult.NoSpeech -> {
                events.emit(AgentEvent.Phase(AgentPhase.DID_NOT_HEAR))
                events.emit(AgentEvent.Finished(AgentOutcome.DidNotHear))
            }
            is SpeechResult.Failed -> {
                events.emit(AgentEvent.Phase(AgentPhase.FAILED))
                events.emit(AgentEvent.Finished(AgentOutcome.Failed(result.error)))
            }
        }
        synchronized(lock) {
            if (generation == gen) {
                task = null
                setState(State.IDLE)
            }
        }
    }
}
