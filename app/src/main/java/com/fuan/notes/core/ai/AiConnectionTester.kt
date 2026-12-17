package com.fuan.notes.core.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 设置页的「测试连接」（visionOS `AIConnectionTester`）。只返回一行结果，错误信息里不含 key 与完整地址。
 * 纯 JVM（OkHttp），可在电脑上用真 key 试。
 */
class AiConnectionTester(
    private val http: AiHttp = OkHttpAiHttp(),
    private val sockets: SpeechSocketFactory = OkHttpSpeechSockets(),
) {
    suspend fun test(service: AiService, config: AiConfig): AiTestOutcome = try {
        when (service) {
            AiService.SPEECH -> testSpeech(config)
            AiService.LLM -> {
                val (first, body) = sendWithBody(AiRequests.llmModels(config), AiService.LLM)
                val listed = AiJson.parseOrNull(body ?: "")["data"].list?.mapNotNull { it["id"].str }.orEmpty()
                when {
                    // 有些兼容服务没有 /models：404 时退到一次最小 chat。
                    first is AiTestOutcome.Failure && first.reason.contains("404") -> send(AiRequests.llmMinimalChat(config), AiService.LLM)
                    // key 对了但列表里没有这个模型名：用一次最小 chat 确认（有的服务列表不全），写错时给出服务的原话。
                    first.isSuccess && listed.isNotEmpty() && config.effectiveLlmModel() !in listed -> send(AiRequests.llmMinimalChat(config), AiService.LLM)
                    else -> first
                }
            }
            AiService.JUDGE -> send(AiRequests.judgeMinimal(config), AiService.JUDGE)
            AiService.VISION -> send(AiRequests.visionMinimal(config), AiService.VISION)
            AiService.MODEL_3D -> testModel3d(config)
        }
    } catch (e: AiConfigError) {
        AiTestOutcome.Failure(e.reason.message)
    }

    private suspend fun send(request: AiRequest, service: AiService): AiTestOutcome = sendWithBody(request, service).first

    private suspend fun testModel3d(config: AiConfig): AiTestOutcome {
        val (outcome, body) = sendWithBody(AiRequests.model3dCheck(config), AiService.MODEL_3D)
        if (!outcome.isSuccess || body.isNullOrBlank()) return outcome
        val obj = AiJson.parseOrNull(body).obj ?: return outcome
        val data = obj["data"].obj ?: obj
        val bal = data["balance"].num?.toDouble() ?: return outcome
        val text = if (bal % 1.0 == 0.0) bal.toLong().toString() else String.format(java.util.Locale.ROOT, "%.2f", bal)
        return AiTestOutcome.Success("剩余 $text 点数")
    }

    private suspend fun sendWithBody(request: AiRequest, service: AiService): Pair<AiTestOutcome, String?> = try {
        val r = Deadline.run(20.0) { http.send(request) }
        AiTestInterpreter.http(r.status, r.body, service) to r.body
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AiTestInterpreter.transport(e) to null
    }

    /** WebSocket 建连 + 发出会话配置，收到 `session.updated` 即成功。 */
    private suspend fun testSpeech(config: AiConfig): AiTestOutcome {
        val request = AiRequests.speechSocket(config)
        val socket = sockets.open(request)
        try {
            return withTimeoutOrNull(12_000) {
                try {
                    socket.send(AiRequests.speechSessionUpdate())
                    var outcome: AiTestOutcome? = null
                    while (outcome == null) outcome = AiTestInterpreter.speechEvent(socket.receive())
                    outcome
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SpeechSocketException) {
                    val status = e.status
                    if (status != null && status != 101) AiTestInterpreter.http(status, "", AiService.SPEECH)
                    else AiTestInterpreter.transport(e.cause?.let { c -> (c as? java.io.IOException)?.let(AiOkHttp::map) }, "连接被拒绝，key 可能无效")
                } catch (e: Exception) {
                    AiTestInterpreter.transport(e, "连接被拒绝，key 可能无效")
                }
            } ?: AiTestOutcome.Failure("超时，网络可能不通")
        } finally {
            socket.close()
        }
    }
}
