package com.fuan.notes.core.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** AI 运行中的错误。文案不含 key 与完整地址。 */
sealed class AgentError(message: String) : Exception(message) {
    /** 单次调用超过约 20 秒。 */
    data object Timeout : AgentError("超时")
    /** 网络层失败；`kind` 是粗分类（timeout 以外的 unknownHost / connect / io / 自定义说明）。 */
    data class Transport(val kind: String) : AgentError("网络：$kind")
    /** 服务返回非 2xx。 */
    data class Http(val status: Int, val detail: String) : AgentError("HTTP $status")
    /** 返回的内容解析不了。 */
    data class BadResponse(val what: String) : AgentError("解析失败：$what")
    data object NotConfigured : AgentError("没有配置")
}

/**
 * 一次 HTTP 请求。`toString` 不带头部（Authorization 里有 key），断言信息、日志里打出来也不泄露。
 */
class AiRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String>,
    val body: String? = null,
    /** 单次请求的空闲超时（秒）；总时限另由 [Deadline] 管。 */
    val timeoutSeconds: Double = 20.0,
) {
    fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
    override fun toString(): String = "AiRequest($method ${url.substringBefore('?')})"
}

class AiResponse(val status: Int, val body: String)

class AiBinaryResponse(val status: Int, val bytes: ByteArray)

/** 发 HTTP 请求的最小接口；测试里换成假实现。 */
fun interface AiHttp {
    suspend fun send(request: AiRequest): AiResponse
}

/** 二进制下载接口（用于 `.glb` 模型下载，避免字符串解码破坏二进制内容）。 */
fun interface AiBinaryHttp {
    suspend fun download(request: AiRequest, maxBytes: Int): AiBinaryResponse
}

/** OkHttp 客户端（进程内共用一个）。并发上限要高于 Jev 的闸门（24），否则 20 篇并行会被 OkHttp 默认的每主机 5 个拆成好几批。 */
object AiOkHttp {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dispatcher(Dispatcher().apply { maxRequests = 64; maxRequestsPerHost = 48 })
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    /** 网络异常 → [AgentError]。 */
    fun map(e: IOException): AgentError = when (e) {
        is SocketTimeoutException -> AgentError.Timeout
        is UnknownHostException -> AgentError.Transport("unknownHost")
        is ConnectException -> AgentError.Transport("connect")
        else -> AgentError.Transport("io")
    }
}

/** 云服务网关的访问令牌提供者（由 Android 端 [com.fuan.notes.data.ai.AiGatewayAuth] 注册）。 */
interface CloudGatewayTokenProvider {
    suspend fun getToken(baseUrl: String, forceRefresh: Boolean = false): String
}

object AiGatewayTokens {
    @Volatile
    var provider: CloudGatewayTokenProvider? = null

    fun isSentinelAuth(headerValue: String?): Boolean {
        val raw = headerValue?.trim() ?: return false
        return raw.equals("Bearer ${AiDefaults.CLOUD_AUTH_SENTINEL}", ignoreCase = true)
    }

    fun originOf(url: String): String {
        val uri = URI(url)
        val scheme = when (uri.scheme?.lowercase()) {
            "wss" -> "https"
            "ws" -> "http"
            else -> uri.scheme ?: "https"
        }
        val port = if (uri.port != -1) ":${uri.port}" else ""
        return "$scheme://${uri.host}$port"
    }

    fun isTokenRetryable(status: Int, body: String): Boolean {
        if (status != 401) return false
        val code = AiTestInterpreter.errorCode(body)
        return code == "token_expired" || code == "invalid_token"
    }
}

class OkHttpAiHttp(
    private val client: OkHttpClient = AiOkHttp.client,
    private val tokenProvider: (() -> CloudGatewayTokenProvider?) = { AiGatewayTokens.provider },
) : AiHttp {
    override suspend fun send(request: AiRequest): AiResponse {
        val useCloudAuth = AiGatewayTokens.isSentinelAuth(request.header("Authorization"))
        val provider = if (useCloudAuth) tokenProvider() else null
        if (useCloudAuth && provider != null) {
            val origin = AiGatewayTokens.originOf(request.url)
            val first = execute(request, provider.getToken(origin, false))
            if (AiGatewayTokens.isTokenRetryable(first.status, first.body)) {
                return execute(request, provider.getToken(origin, true))
            }
            return first
        }
        return execute(request, overrideBearerToken = null)
    }

    private suspend fun execute(request: AiRequest, overrideBearerToken: String?): AiResponse {
        val body = request.body?.toRequestBody((request.header("Content-Type") ?: "application/json").toMediaType())
        val builder = Request.Builder().url(request.url).method(request.method, body)
        request.headers.forEach { (k, v) ->
            val value = if (overrideBearerToken != null && k.equals("Authorization", ignoreCase = true)) {
                "Bearer $overrideBearerToken"
            } else {
                v
            }
            builder.header(k, value)
        }
        val call = client.newBuilder()
            .readTimeout((request.timeoutSeconds * 1000).toLong(), TimeUnit.MILLISECONDS)
            .build()
            .newCall(builder.build())
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(AiOkHttp.map(e))
                }

                override fun onResponse(call: Call, response: Response) {
                    // OkHttp 线程读完并关闭响应，取消覆盖响应体读取阶段。
                    val result = try {
                        response.use { AiResponse(it.code, it.body?.string().orEmpty()) }
                    } catch (e: IOException) {
                        onFailure(call, e)
                        return
                    }
                    continuation.resume(result)
                }
            })
        }
    }
}

class OkHttpAiBinaryHttp(
    private val client: OkHttpClient = AiOkHttp.client,
    private val tokenProvider: (() -> CloudGatewayTokenProvider?) = { AiGatewayTokens.provider },
) : AiBinaryHttp {
    override suspend fun download(request: AiRequest, maxBytes: Int): AiBinaryResponse {
        val useCloudAuth = AiGatewayTokens.isSentinelAuth(request.header("Authorization"))
        val provider = if (useCloudAuth) tokenProvider() else null
        if (useCloudAuth && provider != null) {
            val origin = AiGatewayTokens.originOf(request.url)
            val first = execute(request, provider.getToken(origin, false), maxBytes)
            if (first.status == 401) {
                val errText = runCatching { String(first.bytes, Charsets.UTF_8) }.getOrDefault("")
                if (AiGatewayTokens.isTokenRetryable(first.status, errText)) {
                    return execute(request, provider.getToken(origin, true), maxBytes)
                }
            }
            return first
        }
        return execute(request, overrideBearerToken = null, maxBytes = maxBytes)
    }

    private suspend fun execute(request: AiRequest, overrideBearerToken: String?, maxBytes: Int): AiBinaryResponse {
        val builder = Request.Builder().url(request.url).get()
        request.headers.forEach { (k, v) ->
            val value = if (overrideBearerToken != null && k.equals("Authorization", ignoreCase = true)) {
                "Bearer $overrideBearerToken"
            } else {
                v
            }
            builder.header(k, value)
        }
        val call = client.newBuilder()
            .readTimeout((request.timeoutSeconds * 1000).toLong(), TimeUnit.MILLISECONDS)
            .build()
            .newCall(builder.build())
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(AiOkHttp.map(e))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use { res ->
                            val body = res.body ?: return@use AiBinaryResponse(res.code, ByteArray(0))
                            val len = body.contentLength()
                            if (len > maxBytes) {
                                throw IOException("model_too_large")
                            }
                            val stream = body.byteStream()
                            val out = java.io.ByteArrayOutputStream()
                            val buf = ByteArray(16 * 1024)
                            var total = 0
                            while (true) {
                                val read = stream.read(buf)
                                if (read < 0) break
                                total += read
                                if (total > maxBytes) throw IOException("model_too_large")
                                out.write(buf, 0, read)
                            }
                            AiBinaryResponse(res.code, out.toByteArray())
                        }
                    } catch (e: IOException) {
                        if (e.message == "model_too_large") {
                            if (continuation.isActive) continuation.resumeWithException(AgentError.BadResponse("模型文件超过大小上限"))
                        } else {
                            onFailure(call, e)
                        }
                        return
                    }
                    continuation.resume(result)
                }
            })
        }
    }
}

object Deadline {
    /**
     * 真正的总时限（OkHttp 的读超时只是空闲超时）。超时抛 [AgentError.Timeout]（普通异常，不是取消），
     * 这样「用户点停止」与「超时」分得开。
     */
    suspend fun <T : Any> run(seconds: Double, body: suspend () -> T): T =
        withTimeoutOrNull((seconds * 1000).toLong()) { body() } ?: throw AgentError.Timeout
}

/** 有上限的并发闸门（Jev 实测 40 并发不限流；同一轮多个搜索可能 60 篇，所以设闸）。 */
class ConcurrencyGate(limit: Int) {
    private val semaphore = Semaphore(limit.coerceAtLeast(1))
    suspend fun <T> run(body: suspend () -> T): T = semaphore.withPermit { body() }
}

/**
 * 等一个不一定响应取消的挂起操作（星图的动效、预览卡）：调用方被取消时立刻抛出取消，不再等它；
 * 操作本身在 [scope] 里继续，由实现方自己收尾。
 */
suspend fun <T> awaitCancellable(scope: CoroutineScope, op: suspend () -> T): T {
    val d = scope.async { op() }
    try {
        return d.await()
    } catch (e: CancellationException) {
        d.cancel()
        throw e
    }
}

/** 只把取消往外抛，其余异常装进 Result（`runCatching` 会把取消也吞掉，不能用）。 */
internal inline fun <T> catching(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}
