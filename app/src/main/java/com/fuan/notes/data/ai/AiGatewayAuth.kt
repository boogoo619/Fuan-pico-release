package com.fuan.notes.data.ai

import com.fuan.notes.core.ai.AgentError
import com.fuan.notes.core.ai.AiHttp
import com.fuan.notes.core.ai.AiJson
import com.fuan.notes.core.ai.AiOkHttp
import com.fuan.notes.core.ai.AiRequest
import com.fuan.notes.core.ai.AiTestInterpreter
import com.fuan.notes.core.ai.CloudGatewayTokenProvider
import com.fuan.notes.core.ai.OkHttpAiHttp
import com.fuan.notes.core.ai.get
import com.fuan.notes.core.ai.jobj
import com.fuan.notes.core.ai.num
import com.fuan.notes.core.ai.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * 浮案云服务的设备匿名令牌管理器：
 * - 持久化一个本地随机 UUID 作为匿名设备标识；
 * - 按需向 `POST <cloudBaseUrl>/v1/auth/guest` 领取短期 JWT 并加密缓存；
 * - 距过期不足 5 分钟或服务端返回 `401 token_expired/invalid_token` 时自动刷新；
 * - 使用 [Mutex] 防并发重入（星图/画布 24 路并发 Jev 冷启动只会发出 1 次领票请求）。
 */
class AiGatewayAuth(
    private val store: AiKeyStore,
    private val appVersion: String = "unknown",
    private val http: AiHttp = OkHttpAiHttp(AiOkHttp.client, tokenProvider = { null }),
    private val nowSeconds: () -> Long = { System.currentTimeMillis() / 1000 },
) : CloudGatewayTokenProvider {
    private val mutex = Mutex()
    private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var cachedState: GatewayAuthState? = null

    override suspend fun getToken(baseUrl: String, forceRefresh: Boolean): String = mutex.withLock {
        val state = ensureDeviceStateLocked()
        val now = nowSeconds()
        if (!forceRefresh && state.token.isNotBlank() && (state.expiresAtSeconds - now) > REFRESH_MARGIN_SECONDS) {
            return@withLock state.token
        }

        val normalizedBase = baseUrl.trim().trimEnd('/')
        val req = AiRequest(
            method = "POST",
            url = "$normalizedBase/v1/auth/guest",
            headers = mapOf("Content-Type" to "application/json"),
            body = AiJson.write(
                jobj(
                    "device_id" to state.deviceId,
                    "platform" to "pico",
                    "app_version" to appVersion,
                ),
            ),
            timeoutSeconds = 10.0,
        )
        val resp = withContext(Dispatchers.IO) { http.send(req) }
        if (resp.status !in 200..299) {
            throw AgentError.Http(resp.status, AiTestInterpreter.errorMessage(resp.body) ?: "")
        }
        val parsed = AiJson.parseOrNull(resp.body)
        val token = parsed["token"].str?.trim().orEmpty()
        if (token.isEmpty()) throw AgentError.BadResponse("云服务令牌")
        val expiresAt = parsed["expires_at"].num?.toLong() ?: (now + DEFAULT_TTL_FALLBACK_SECONDS)
        val updated = state.copy(token = token, expiresAtSeconds = expiresAt)
        withContext(Dispatchers.IO) { store.writeGatewayState(updated) }
        cachedState = updated
        token
    }

    fun prewarm(baseUrl: String?) {
        val base = baseUrl?.trim()?.trimEnd('/') ?: return
        if (base.isEmpty()) return
        bgScope.launch {
            try {
                getToken(base, forceRefresh = false)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 预热失败不打断界面初始化，待实际使用时再按需领取
            }
        }
    }

    private suspend fun ensureDeviceStateLocked(): GatewayAuthState {
        cachedState?.let { return it }
        return withContext(Dispatchers.IO) {
            val loaded = store.readGatewayState()
            if (loaded != null) {
                cachedState = loaded
                loaded
            } else {
                val created = GatewayAuthState(deviceId = UUID.randomUUID().toString())
                store.writeGatewayState(created)
                cachedState = created
                created
            }
        }
    }

    private companion object {
        const val REFRESH_MARGIN_SECONDS = 300L
        const val DEFAULT_TTL_FALLBACK_SECONDS = 3600L
    }
}
