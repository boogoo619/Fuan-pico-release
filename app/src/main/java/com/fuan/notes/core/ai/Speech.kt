package com.fuan.notes.core.ai

import com.fuan.notes.core.vault.VaultIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/** 语音结束方式（settings.md / star-map-ai.md 第 1–2 节）。 */
enum class VoiceEndMode(val raw: String, val label: String) {
    AUTO("auto", "自动"),
    MANUAL("manual", "手动");

    companion object {
        fun fromRaw(raw: String?): VoiceEndMode = entries.firstOrNull { it.raw == raw } ?: AUTO
    }
}

/**
 * 全局语音取消口令识别：在语音识别返回后、进大模型前本地拦截，不消耗模型请求。
 * 故意不包含单独的「取消」「放弃」，以免干扰笔记窗口待确认草稿/新建笔记的确认口令。
 */
object VoiceCancelCommand {
    private val trailingPunctuation = charArrayOf('。', '！', '!', '？', '?', '，', ',', '、', '…', '～', '~', '.', ' ')

    private val exactPhrases = setOf(
        "算了", "算了吧", "算了算了", "那算了", "还是算了",
        "不用了", "先不用了", "那不用了", "还是不用了", "不用了谢谢",
        "当我没说", "就当我没说", "当我没说过", "刚才当我没说",
        "没事了", "没什么事", "没啥事",
        "别管了", "先别管了", "不用管了",
        "取消录音", "取消这次", "取消发送", "不发了", "不说了", "作废",
    )

    private val suffixPhrases = listOf(
        "就当我没说", "当我没说过", "当我没说",
        "算了不用了", "算了算了", "还是算了", "那算了", "算了吧", "算了",
        "还是不用了", "先不用了", "那不用了", "不用了",
        "不用管了", "先别管了", "别管了",
        "取消录音", "不发了", "没事了",
    )

    private val strongMetaSuffixes = setOf(
        "当我没说", "就当我没说", "当我没说过", "算了不用了", "取消录音", "不发了",
    )

    private val separatorChars = setOf('，', ',', '。', '；', ';', '…', '—', '-', ':', '：', ' ', '\t', '\n')
    private val fillerSuffixes = listOf("呃", "额", "嗯", "啊", "唉", "哎")
    private val dictationCueRegex = Regex("(?:写一句|记一句|记下|原样记下|加上一句|改成)\\s*[:：\"“「『]")

    fun matches(text: String): Boolean {
        val cleaned = text.trim().trimEnd(*trailingPunctuation)
        if (cleaned.isEmpty()) return false
        if (cleaned in exactPhrases) return true
        val suffix = suffixPhrases.firstOrNull { cleaned.endsWith(it) && cleaned.length > it.length } ?: return false
        val prefix = cleaned.substring(0, cleaned.length - suffix.length)
        if (hasUnclosedLeftQuote(prefix)) return false
        if (dictationCueRegex.containsMatchIn(prefix)) return false
        if (suffix in strongMetaSuffixes) return true
        val trimmedPrefix = prefix.trimEnd()
        if (trimmedPrefix.isEmpty()) return true
        if (prefix.last() in separatorChars) return true
        val bare = trimmedPrefix.trimEnd(*trailingPunctuation)
        return fillerSuffixes.any { bare.endsWith(it) }
    }

    private fun hasUnclosedLeftQuote(s: String): Boolean {
        val pairs = listOf('「' to '」', '『' to '』', '“' to '”')
        if (pairs.any { (l, r) -> s.count { it == l } > s.count { it == r } }) return true
        return s.count { it == '"' } % 2 == 1
    }
}

/**
 * 端上判断一句话什么时候说完（star-map-ai.md 第 2 节、边界）：
 * - 自动模式：基础停顿约 2.2 秒；开口后降低续说阈值防轻声磕巴截断；结合流式文字在犹豫/未完处延到 3.8 秒、短口令 1.1 秒；最长 60 秒；
 * - 手动模式：不因停顿自动提交，仅保留 15 秒未开口防忘关超时与 60 秒上限。
 * 纯逻辑，按音量电平、时间与流式识别文本推进。
 */
class UtteranceEndpointer(val tuning: Tuning = Tuning()) {
    data class Tuning(
        val mode: VoiceEndMode = VoiceEndMode.AUTO,
        /** 开口音量电平（0–1，见 [AudioLevel.level]）高于此值算在说话。 */
        val voiceLevel: Double = 0.18,
        /** 已经开口后的续说阈值，低于开口阈值以容忍轻声打磕巴。 */
        val continueVoiceLevel: Double = 0.10,
        /** 连续高于阈值这么久才算开口（滤掉咳嗽、碰麦）。 */
        val minVoice: Double = 0.12,
        val pause: Double = 2.2,
        val hesitantPause: Double = 3.8,
        val quickPause: Double = 1.1,
        /** 静音超过此值后开始给出收拢预告。 */
        val settleLead: Double = 1.0,
        val maxDuration: Double = 60.0,
        val noSpeechTimeout: Double = 8.0,
        val manualNoSpeechTimeout: Double = 15.0,
    )

    enum class Reason { PAUSE, MAX_DURATION, NO_SPEECH }

    sealed class Decision {
        data object Listening : Decision()
        data class End(val reason: Reason) : Decision()
    }

    var hasSpoken = false
        private set
    /** 自动模式下静音进入收尾预告的进度（0–1），供引路光与卡片提示使用。 */
    var settleProgress: Float = 0f
        private set
    private var voiceStart: Double? = null
    private var lastVoice = 0.0
    private var pauseRecoveries = 0
    private var lastPartialLen = 0

    /** `t` 是从开始录音起的秒数，`partial` 为当前流式识别出的文本（可空）。 */
    fun feed(level: Double, t: Double, partial: String = ""): Decision {
        val trimmedLen = partial.trim().length
        val partialGrew = hasSpoken && trimmedLen > lastPartialLen
        if (trimmedLen > lastPartialLen) lastPartialLen = trimmedLen

        val resumeThreshold = minOf(tuning.voiceLevel, tuning.continueVoiceLevel)
        if (!hasSpoken) {
            if (level >= tuning.voiceLevel) {
                if (voiceStart == null) voiceStart = t
                if (t - voiceStart!! >= tuning.minVoice) hasSpoken = true
                lastVoice = t
            } else {
                voiceStart = null
            }
        } else if (level >= resumeThreshold || partialGrew) {
            if (t - lastVoice >= 0.6) pauseRecoveries++
            lastVoice = t
        }

        if (t >= tuning.maxDuration) {
            settleProgress = 0f
            return Decision.End(if (hasSpoken) Reason.MAX_DURATION else Reason.NO_SPEECH)
        }
        if (!hasSpoken) {
            settleProgress = 0f
            val timeout = if (tuning.mode == VoiceEndMode.MANUAL) tuning.manualNoSpeechTimeout else tuning.noSpeechTimeout
            return if (t >= timeout) Decision.End(Reason.NO_SPEECH) else Decision.Listening
        }
        if (tuning.mode == VoiceEndMode.MANUAL) {
            settleProgress = 0f
            return Decision.Listening
        }

        val target = effectivePause(partial)
        val silence = (t - lastVoice).coerceAtLeast(0.0)
        val lead = minOf(tuning.settleLead, target * 0.5)
        settleProgress = if (silence <= lead || target <= lead) {
            0f
        } else {
            ((silence - lead) / (target - lead)).coerceIn(0.0, 1.0).toFloat()
        }
        return if (silence >= target) Decision.End(Reason.PAUSE) else Decision.Listening
    }

    private fun effectivePause(partial: String): Double {
        val s = partial.trim()
        if (s.isNotEmpty()) {
            if (VoiceCancelCommand.matches(s) || isQuickCommand(s)) return tuning.quickPause
            if (isLikelyIncomplete(s)) return tuning.hesitantPause
        }
        return if (pauseRecoveries >= 2) minOf(tuning.hesitantPause, tuning.pause + 0.8) else tuning.pause
    }

    private fun isQuickCommand(s: String): Boolean {
        val bare = s.trimEnd('。', '！', '!', '？', '?', '，', ',', '、', ' ')
        if (bare in QUICK_COMMANDS) return true
        return ORDINAL_COMMAND_REGEX.matches(bare)
    }

    private fun isLikelyIncomplete(s: String): Boolean {
        if (s.last() in INCOMPLETE_TRAILING_CHARS) return true
        val bare = s.trimEnd('。', '！', '!', '？', '?')
        if (bare.isEmpty()) return false
        return INCOMPLETE_TAIL_WORDS.any { bare.endsWith(it) }
    }

    private companion object {
        val QUICK_COMMANDS = setOf(
            "应用", "就用这个", "就用这个吧", "放弃", "放弃草稿", "取消修改",
            "改回去", "撤销", "撤销修改", "创建", "确认创建", "取消创建",
            "打开", "还原", "复位",
        )
        val ORDINAL_COMMAND_REGEX = Regex("^(?:打开|选|选中)?第[一二三123](?:篇|个|条)(?:笔记)?$")
        val INCOMPLETE_TRAILING_CHARS = setOf('，', ',', '、', '…', '—', '：', ':')
        val INCOMPLETE_TAIL_WORDS = listOf(
            "请帮我", "帮我把", "呃", "额", "嗯", "啊",
            "那个", "这个", "就是", "然后", "还有", "以及", "或者",
            "但是", "不过", "因为", "所以", "如果", "只要", "比如说", "比如",
            "顺便", "另外", "按照", "关于", "帮我", "给我", "我想", "我要",
            "再", "先", "把", "给", "对", "向", "从", "往", "按",
        )
    }
}

object AudioLevel {
    /** 16 kHz 单声道 16 位小端 PCM 的电平：RMS 换算成 dBFS，−50 dB → 0，−10 dB → 1。 */
    fun level(pcm16: ByteArray): Double {
        val n = pcm16.size / 2
        if (n == 0) return 0.0
        val buf = ByteBuffer.wrap(pcm16).order(ByteOrder.LITTLE_ENDIAN)
        var sum = 0.0
        for (i in 0 until n) {
            val v = buf.getShort(i * 2) / 32768.0
            sum += v * v
        }
        val rms = sqrt(sum / n)
        if (rms <= 0) return 0.0
        val db = 20 * log10(rms)
        return ((db + 50) / 40).coerceIn(0.0, 1.0)
    }

    /** 秒数（16 kHz、16 位单声道）。 */
    fun seconds(pcm16Bytes: Int): Double = pcm16Bytes / 32_000.0
}

/**
 * 语音识别的热词：仓库所有笔记的标题与标签（第 4 节末）。标签按层拆开、排序在前，标题按最近修改排；去重，
 * 总长有上限（corpus 长度上限未测，先取约 2,000 字）。
 */
object SpeechHotwords {
    const val MAX_CHARACTERS = 2_000

    fun from(index: VaultIndex, maxCharacters: Int = MAX_CHARACTERS): List<String> {
        val seen = HashSet<String>()
        val out = mutableListOf<String>()
        var total = 0
        fun add(s: String) {
            val w = s.trim()
            if (w.isEmpty() || total + w.length + 1 > maxCharacters || !seen.add(w)) return
            out += w
            total += w.length + 1
        }
        index.notes.values.flatMap { n -> n.parsed.tags.flatMap { it.split('/') } }.toSortedSet().forEach(::add)
        index.recentNotes(index.noteCount).forEach { add(it.title) }
        return out
    }
}

/** qwen3-asr-flash-realtime 的事件（WebSocket，见 star-map-ai.md 平台差异「语音识别选型」）。 */
object RealtimeAsr {
    fun append(pcm: ByteArray, id: Int): String =
        AiJson.write(jobj("event_id" to "a$id", "type" to "input_audio_buffer.append", "audio" to Base64.getEncoder().encodeToString(pcm)))

    val COMMIT: String = AiJson.write(jobj("event_id" to "commit", "type" to "input_audio_buffer.commit"))
    val FINISH: String = AiJson.write(jobj("event_id" to "finish", "type" to "session.finish"))

    sealed class ServerEvent {
        data object Ready : ServerEvent()
        /** 边说边出的文字（本设计不显示，只用于调试）。 */
        data class Partial(val text: String) : ServerEvent()
        data class Completed(val text: String) : ServerEvent()
        data object Finished : ServerEvent()
        data class Error(val message: String) : ServerEvent()
        data object Other : ServerEvent()
    }

    fun parse(text: String): ServerEvent {
        val v = AiJson.parseOrNull(text)
        return when (v["type"].str) {
            "session.updated" -> ServerEvent.Ready
            "conversation.item.input_audio_transcription.text" -> ServerEvent.Partial((v["text"].str ?: "") + (v["stash"].str ?: ""))
            "conversation.item.input_audio_transcription.completed" -> ServerEvent.Completed(v["transcript"].str ?: "")
            "session.finished" -> ServerEvent.Finished
            "error", "conversation.item.input_audio_transcription.failed" ->
                ServerEvent.Error((v["error"]["message"].str ?: "语音识别出错").take(80))
            else -> ServerEvent.Other
        }
    }
}

/** 兜底：qwen-audio-3.1-asr-flash 整段识别。 */
object FlashAsr {
    const val MODEL = "qwen-audio-3.1-asr-flash"
    const val ENDPOINT = "https://dashscope.aliyuncs.com/api/v1/services/aigc/multimodal-generation/generation"

    fun request(config: AiConfig, pcm16: ByteArray, hotwords: List<String>): AiRequest =
        request(
            key = config.effectiveSpeechKey(),
            pcm16 = pcm16,
            hotwords = hotwords,
            endpoint = config.effectiveSpeechFallbackEndpoint() ?: ENDPOINT,
        )

    fun request(key: String, pcm16: ByteArray, hotwords: List<String>, endpoint: String = ENDPOINT): AiRequest {
        val k = AiConfig.cleanedKey(key)
        if (k.isEmpty()) throw AgentError.NotConfigured
        val params = linkedMapOf<String, Any?>("format" to "wav", "sample_rate" to 16000)
        // 词表权重 1–5；词太多时只取前 200 个。
        if (hotwords.isNotEmpty()) params["vocabulary"] = hotwords.take(200).associateWith { 4 }
        val audio = "data:audio/wav;base64," + Base64.getEncoder().encodeToString(wav(pcm16))
        val body = jobj(
            "model" to MODEL,
            "input" to jobj("messages" to listOf(jobj("role" to "user", "content" to listOf(jobj("type" to "input_audio", "input_audio" to jobj("data" to audio)))))),
            "parameters" to params,
        )
        return AiRequest(
            "POST", endpoint,
            linkedMapOf("Authorization" to "Bearer $k", "Content-Type" to "application/json", "X-DashScope-SSE" to "disable"),
            AiJson.write(body), 20.0,
        )
    }

    /** 实测返回 `output.output.sentence.text`；也兼容 `output.sentence.text` 与 `output.choices[0].message.content[0].text`。 */
    fun parse(body: String): String {
        val out = AiJson.parseOrNull(body)["output"] ?: throw AgentError.BadResponse("语音识别")
        (out["output"]["sentence"]["text"].str ?: out["sentence"]["text"].str)?.let { return it }
        val c = out["choices"].list?.firstOrNull()["message"]["content"]
        c.str?.let { return it }
        val t = c.list?.mapNotNull { it["text"].str }?.joinToString("")
        if (!t.isNullOrEmpty()) return t
        throw AgentError.BadResponse("语音识别")
    }

    /** 16 kHz 单声道 16 位 PCM 加 44 字节 WAV 头。 */
    fun wav(pcm16: ByteArray, sampleRate: Int = 16_000): ByteArray {
        val b = ByteBuffer.allocate(44 + pcm16.size).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + pcm16.size).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(sampleRate).putInt(sampleRate * 2).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(pcm16.size).put(pcm16)
        return b.array()
    }
}

// —— WebSocket ——

/** WebSocket 的最小接口；测试里换成假实现。 */
interface SpeechSocket {
    suspend fun send(text: String)
    /** 下一条文本消息；连接断了抛 [SpeechSocketException]。 */
    suspend fun receive(): String
    fun close()
}

fun interface SpeechSocketFactory {
    fun open(request: AiRequest): SpeechSocket
}

/** 建连或连接中失败；`status` 是握手时的 HTTP 状态码（有的话），给「测试连接」判读。 */
class SpeechSocketException(val status: Int?, message: String, cause: Throwable? = null) : IOException(message, cause)

/** OkHttp 的 WebSocket：消息在建连前就可以发（OkHttp 会排队），收到的消息进一条通道；云服务模式在 IO 协程按需获取并刷新 JWT。 */
class OkHttpSpeechSockets(
    private val client: OkHttpClient = AiOkHttp.client.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).pingInterval(15, TimeUnit.SECONDS).build(),
    private val tokenProvider: (() -> CloudGatewayTokenProvider?) = { AiGatewayTokens.provider },
) : SpeechSocketFactory {
    override fun open(request: AiRequest): SpeechSocket {
        val useCloudAuth = AiGatewayTokens.isSentinelAuth(request.header("Authorization"))
        val provider = if (useCloudAuth) tokenProvider() else null
        if (!useCloudAuth || provider == null) {
            return openDirect(request)
        }
        return openWithCloudAuth(request, provider)
    }

    private fun openDirect(request: AiRequest): SpeechSocket {
        val inbox = Channel<String>(Channel.UNLIMITED)
        val ws = connectSocket(request, overrideBearer = null, inbox = inbox, onFailureOverride = null)
        return object : SpeechSocket {
            override suspend fun send(text: String) {
                if (!ws.send(text)) throw SpeechSocketException(null, "发送失败")
            }

            override suspend fun receive(): String = try {
                inbox.receive()
            } catch (e: kotlinx.coroutines.channels.ClosedReceiveChannelException) {
                throw SpeechSocketException(null, "连接关闭", e)
            }

            override fun close() {
                ws.cancel()
                inbox.close()
            }
        }
    }

    private fun openWithCloudAuth(request: AiRequest, provider: CloudGatewayTokenProvider): SpeechSocket {
        val inbox = Channel<String>(Channel.UNLIMITED)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val lock = Any()
        var wsDeferred = CompletableDeferred<WebSocket>()
        var currentWs: WebSocket? = null
        var closed = false
        var retried401 = false
        val earlyMessages = mutableListOf<String>()
        var receivedServerData = false

        fun launchConnect(forceRefresh: Boolean) {
            val targetDeferred = synchronized(lock) { wsDeferred }
            scope.launch {
                val token = try {
                    provider.getToken(AiGatewayTokens.originOf(request.url), forceRefresh)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val err = SpeechSocketException(null, "获取云服务令牌失败", e)
                    targetDeferred.completeExceptionally(err)
                    inbox.close(err)
                    return@launch
                }
                if (synchronized(lock) { closed }) return@launch
                val ws = connectSocket(
                    request = request,
                    overrideBearer = token,
                    inbox = inbox,
                    onMessageHook = {
                        synchronized(lock) {
                            if (!receivedServerData) {
                                receivedServerData = true
                                earlyMessages.clear()
                            }
                        }
                    },
                    onFailureOverride = { t, response ->
                        val status = response?.code
                        val shouldRetry = synchronized(lock) {
                            if (status == 401 && !retried401 && !closed) {
                                retried401 = true
                                wsDeferred = CompletableDeferred()
                                true
                            } else {
                                false
                            }
                        }
                        if (shouldRetry) {
                            launchConnect(forceRefresh = true)
                            true
                        } else {
                            val err = SpeechSocketException(status, "连接断开", t)
                            targetDeferred.completeExceptionally(err)
                            false
                        }
                    },
                )
                val replay = synchronized(lock) {
                    currentWs = ws
                    if (forceRefresh) earlyMessages.toList() else emptyList()
                }
                replay.forEach { ws.send(it) }
                targetDeferred.complete(ws)
            }
        }

        launchConnect(forceRefresh = false)

        return object : SpeechSocket {
            override suspend fun send(text: String) {
                val deferred = synchronized(lock) {
                    if (closed) throw SpeechSocketException(null, "连接关闭")
                    if (!receivedServerData && earlyMessages.size < 64) earlyMessages.add(text)
                    wsDeferred
                }
                val ws = try {
                    deferred.await()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SpeechSocketException) {
                    throw e
                } catch (e: Exception) {
                    throw SpeechSocketException(null, "发送失败", e)
                }
                if (!ws.send(text)) throw SpeechSocketException(null, "发送失败")
            }

            override suspend fun receive(): String = try {
                inbox.receive()
            } catch (e: kotlinx.coroutines.channels.ClosedReceiveChannelException) {
                throw SpeechSocketException(null, "连接关闭", e)
            }

            override fun close() {
                val wsToCancel = synchronized(lock) {
                    closed = true
                    wsDeferred.cancel()
                    currentWs.also { currentWs = null }
                }
                scope.cancel()
                wsToCancel?.cancel()
                inbox.close()
            }
        }
    }

    private fun connectSocket(
        request: AiRequest,
        overrideBearer: String?,
        inbox: Channel<String>,
        onMessageHook: (() -> Unit)? = null,
        onFailureOverride: ((Throwable, Response?) -> Boolean)?,
    ): WebSocket {
        val builder = Request.Builder().url(request.url)
        request.headers.forEach { (k, v) ->
            val value = if (overrideBearer != null && k.equals("Authorization", ignoreCase = true)) {
                "bearer $overrideBearer"
            } else {
                v
            }
            builder.header(k, value)
        }
        return client.newWebSocket(builder.build(), object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                onMessageHook?.invoke()
                inbox.trySend(text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                onMessageHook?.invoke()
                inbox.trySend(bytes.utf8())
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                inbox.close(SpeechSocketException(null, "连接关闭"))
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                inbox.close(SpeechSocketException(null, "连接关闭"))
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (onFailureOverride?.invoke(t, response) == true) return
                inbox.close(SpeechSocketException(response?.code, "连接断开", t))
            }
        })
    }
}

sealed class SpeechResult {
    data class Text(val text: String) : SpeechResult()
    /** 没开口或识别为空：「没听清，再说一次」。 */
    data object NoSpeech : SpeechResult()
    data class Failed(val error: AgentError) : SpeechResult()
}

/**
 * 一次说话（visionOS `SpeechSession`）：边录边传 qwen3-asr-flash-realtime（发送按顺序排队：先会话配置、再音频）；
 * 端上按停顿 1.5 秒 / 30 秒结束；流式路断了或 5 秒拿不到结果时，用录下的整段音频走 qwen-audio-3.1-asr-flash 兜底。
 * 音频格式：16 kHz、单声道、16 位小端 PCM（App 侧麦克风薄壳负责转换）。
 */
class SpeechSession(
    private val config: AiConfig,
    private val hotwords: List<String>,
    private val events: AgentEventHub? = null,
    private val sockets: SpeechSocketFactory = OkHttpSpeechSockets(),
    private val http: AiHttp = OkHttpAiHttp(),
    endpointing: UtteranceEndpointer.Tuning = UtteranceEndpointer.Tuning(),
) {
    companion object {
        const val FINISH_TIMEOUT = 5.0
    }

    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val endpointer = UtteranceEndpointer(endpointing)
    private var socket: SpeechSocket? = null
    private var outgoing: Channel<String>? = null
    private val serverEvents = Channel<RealtimeAsr.ServerEvent>(Channel.UNLIMITED)
    @Volatile private var realtimeFailed = false
    private val audio = ByteArrayOutputStream()
    private var chunkId = 0
    @Volatile private var finished = false
    private var lastEmittedSettle = 0f

    /** 调试用：流式路最后一次给出的文字。 */
    @Volatile var partial = ""
        private set
    /** 最近一次结果走的是哪条路（调试 / 报告用）。 */
    @Volatile var usedFallback = false
        private set

    val hasSpoken: Boolean get() = synchronized(lock) { endpointer.hasSpoken }
    val endMode: VoiceEndMode get() = endpointer.tuning.mode

    /** 开始：建连并发出会话配置（不等回应，音频先排队照常发）。 */
    fun start() {
        events?.emit(AgentEvent.Phase(AgentPhase.LISTENING))
        val request = try { AiRequests.speechSocket(config) } catch (e: AiConfigError) { realtimeFailed = true; return }
        val s = sockets.open(request)
        val out = Channel<String>(Channel.UNLIMITED)
        out.trySend(AiRequests.speechSessionUpdate(hotwords))
        synchronized(lock) {
            socket = s
            outgoing = out
        }
        scope.launch {
            for (m in out) {
                try { s.send(m) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    got(RealtimeAsr.ServerEvent.Error("发送失败"))
                    break
                }
            }
        }
        scope.launch {
            try {
                while (isActive) {
                    val e = RealtimeAsr.parse(s.receive())
                    got(e)
                    if (e is RealtimeAsr.ServerEvent.Finished || e is RealtimeAsr.ServerEvent.Error) break
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                got(RealtimeAsr.ServerEvent.Error("连接断开"))
            } finally {
                serverEvents.close()
            }
        }
    }

    private fun got(e: RealtimeAsr.ServerEvent) {
        when (e) {
            is RealtimeAsr.ServerEvent.Partial -> partial = e.text
            is RealtimeAsr.ServerEvent.Error -> realtimeFailed = true
            else -> Unit
        }
        serverEvents.trySend(e)
    }

    /** 喂一段音频：发出音量事件、推进停顿判断、转发给流式识别。返回是否该结束了。 */
    fun feed(pcm: ByteArray): UtteranceEndpointer.Decision = synchronized(lock) {
        if (finished) return UtteranceEndpointer.Decision.End(UtteranceEndpointer.Reason.PAUSE)
        audio.write(pcm)
        val level = AudioLevel.level(pcm)
        events?.emit(AgentEvent.AudioLevel(level))
        val decision = endpointer.feed(level, AudioLevel.seconds(audio.size()), partial)
        val settle = endpointer.settleProgress
        if (abs(settle - lastEmittedSettle) >= 0.02f || (settle == 0f && lastEmittedSettle != 0f)) {
            lastEmittedSettle = settle
            events?.emit(AgentEvent.ListeningSettle(settle))
        }
        val out = outgoing
        if (!realtimeFailed && out != null) {
            chunkId++
            out.trySend(RealtimeAsr.append(pcm, chunkId))
        }
        decision
    }

    /** 说完：拿最终文字。流式路失败或 5 秒内没有结果时走整段兜底。 */
    suspend fun finish(): SpeechResult {
        finished = true
        resetSettle()
        try {
            if (!hasSpoken) return SpeechResult.NoSpeech
            val out = synchronized(lock) { outgoing }
            if (!realtimeFailed && out != null) {
                out.trySend(RealtimeAsr.COMMIT)
                out.trySend(RealtimeAsr.FINISH)
                out.close()
                val text = withTimeoutOrNull((FINISH_TIMEOUT * 1000).toLong()) {
                    var result: String? = null
                    for (e in serverEvents) {
                        if (e is RealtimeAsr.ServerEvent.Completed) { result = e.text; break }
                        if (e is RealtimeAsr.ServerEvent.Error || e is RealtimeAsr.ServerEvent.Finished) break
                    }
                    result
                }
                if (text != null) {
                    val t = text.trim()
                    return if (t.isEmpty()) SpeechResult.NoSpeech else SpeechResult.Text(t)
                }
            }
            return fallback()
        } finally {
            close()
        }
    }

    private suspend fun fallback(): SpeechResult {
        usedFallback = true
        return try {
            val pcm = synchronized(lock) { audio.toByteArray() }
            val req = FlashAsr.request(config, pcm, hotwords)
            val r = Deadline.run(20.0) { http.send(req) }
            if (r.status !in 200..299) return SpeechResult.Failed(AgentError.Http(r.status, AiTestInterpreter.errorMessage(r.body) ?: ""))
            val t = FlashAsr.parse(r.body).trim()
            if (t.isEmpty()) SpeechResult.NoSpeech else SpeechResult.Text(t)
        } catch (e: CancellationException) {
            throw e
        } catch (e: AgentError) {
            SpeechResult.Failed(e)
        } catch (e: Exception) {
            SpeechResult.Failed(AgentError.Transport("语音识别"))
        }
    }

    /** 放弃这次说话（运行中又按、退出星图）。 */
    fun cancel() {
        finished = true
        resetSettle()
        close()
    }

    private fun resetSettle() {
        val reset = synchronized(lock) {
            if (lastEmittedSettle != 0f) {
                lastEmittedSettle = 0f
                true
            } else {
                false
            }
        }
        if (reset) events?.emit(AgentEvent.ListeningSettle(0f))
    }

    private fun close() {
        val s = synchronized(lock) {
            outgoing?.close()
            outgoing = null
            socket.also { socket = null }
        }
        scope.cancel()
        s?.close()
        serverEvents.close()
    }
}
