package com.fuan.notes.core.ai

/** 大模型返回的一轮。`raw` 是原始的 assistant 消息，下一次请求原样回传（含 tool_calls 及服务特有字段）。 */
data class AssistantTurn(val raw: JObject, val content: String?, val toolCalls: List<LlmToolCall>) {
    companion object {
        /** 测试与剧本用：按工具调用拼出一条 assistant 消息。 */
        fun calls(calls: List<LlmToolCall>, content: String? = null): AssistantTurn {
            val raw = jobj(
                "role" to "assistant",
                "content" to content,
                "tool_calls" to calls.map { c ->
                    jobj("id" to c.id, "type" to "function", "function" to jobj("name" to c.name, "arguments" to c.arguments))
                },
            )
            return AssistantTurn(raw, content, calls)
        }

        fun text(s: String): AssistantTurn = AssistantTurn(jobj("role" to "assistant", "content" to s), s, emptyList())
    }
}

data class LlmToolCall(
    val id: String,
    val name: String,
    /** JSON 字符串（大模型生成，可能不合法）。 */
    val arguments: String,
) {
    companion object {
        fun of(id: String, name: String, args: Map<String, Any?>) = LlmToolCall(id, name, AiJson.write(args))
    }
}

/** OpenAI 兼容的函数调用接口；测试里换成按剧本回复的假实现。 */
interface ChatModel {
    suspend fun complete(messages: List<JObject>, tools: List<JObject>): AssistantTurn
}

object LlmTuning {
    /** 单次调用总时限（秒）。 */
    const val TIMEOUT = 20.0
    const val TEMPERATURE = 0.3
}

object ChatRequests {
    fun completion(c: AiConfig, messages: List<JObject>, tools: List<JObject>): AiRequest {
        val key = c.effectiveLlmKey()
        if (key.isEmpty()) throw AgentError.NotConfigured
        val model = c.effectiveLlmModel()
        val base = c.effectiveLlmBaseUrl()
        if (model.isEmpty() || base == null) throw AgentError.NotConfigured
        val body = linkedMapOf<String, Any?>(
            "model" to model, "messages" to messages, "stream" to false, "temperature" to LlmTuning.TEMPERATURE,
        )
        if (tools.isNotEmpty()) body["tools"] = tools
        return AiRequest(
            "POST", "$base/chat/completions",
            linkedMapOf("Authorization" to "Bearer $key", "Content-Type" to "application/json"),
            AiJson.write(body), LlmTuning.TIMEOUT,
        )
    }

    fun parse(body: String): AssistantTurn {
        val msg = AiJson.parseOrNull(body)["choices"].list?.firstOrNull()["message"].obj ?: throw AgentError.BadResponse("大模型")
        val calls = (msg["tool_calls"].list ?: emptyList()).mapIndexedNotNull { i, c ->
            val name = c["function"]["name"].str ?: return@mapIndexedNotNull null
            val args = c["function"]["arguments"]
            LlmToolCall(c["id"].str ?: "call_$i", name, args.str ?: args?.let(AiJson::write) ?: "{}")
        }
        val raw = LinkedHashMap(msg)
        raw["role"] = "assistant"
        if (!raw.containsKey("content")) raw["content"] = null
        return AssistantTurn(raw, msg["content"].str, calls)
    }
}

/** OpenAI 兼容接口的真实客户端（默认 DeepSeek `deepseek-flash`），非流式，20 秒总时限。 */
class OpenAiChatModel(private val config: AiConfig, private val http: AiHttp = OkHttpAiHttp()) : ChatModel {
    override suspend fun complete(messages: List<JObject>, tools: List<JObject>): AssistantTurn {
        val req = ChatRequests.completion(config, messages, tools)
        val r = Deadline.run(LlmTuning.TIMEOUT) { http.send(req) }
        if (r.status !in 200..299) throw AgentError.Http(r.status, AiTestInterpreter.errorMessage(r.body) ?: "")
        return ChatRequests.parse(r.body)
    }

    override fun toString(): String = "OpenAiChatModel($config)"
}
