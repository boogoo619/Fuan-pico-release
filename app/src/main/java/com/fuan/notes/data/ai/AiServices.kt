package com.fuan.notes.data.ai

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fuan.notes.core.ai.AiConfig
import com.fuan.notes.core.ai.AiConnectionTester
import com.fuan.notes.core.ai.AiGatewayTokens
import com.fuan.notes.core.ai.AiService
import com.fuan.notes.core.ai.AiTestOutcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 对外的 AI 配置入口（visionOS `AIServices.shared`）：
 * - [isReady]：三项核心服务是否就绪，决定星图/画布/笔记 AI 入口是否可用（云服务模式下默认就绪）；
 * - [missing]：还缺哪几项（自定义模式置灰提示用）；
 * - [config]：当前配置，给各控制器读取。
 * 第一次用到时从 Keystore 加密存储读入（[init]）并注册云服务令牌管理器；只在本设备，不进仓库与同步。
 */
object AiServices {
    private var store: AiKeyStore? = null
    private var gatewayAuth: AiGatewayAuth? = null

    var config: AiConfig by mutableStateOf(AiConfig.cloudDefault())
        private set

    val isReady: Boolean get() = config.isComplete
    val isVisionReady: Boolean get() = config.isVisionReady
    val missing: List<AiService> get() = config.missing

    /** 读入保存的配置（只做一次）；设置页与 AI 入口打开时调用。 */
    @Synchronized
    fun init(context: Context) {
        if (store != null) return
        val appContext = context.applicationContext
        val s = AiKeyStore(appContext)
        val versionName = runCatching {
            appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName ?: "unknown"
        }.getOrDefault("unknown")
        val auth = AiGatewayAuth(s, appVersion = versionName)
        store = s
        gatewayAuth = auth
        AiGatewayTokens.provider = auth
        val loaded = s.read()
        config = loaded
        if (loaded.isCloud) {
            auth.prewarm(loaded.effectiveCloudBaseUrl())
        }
    }

    /** 保存。key 清理空白与引号；地址与模型名留空则回到默认值。 */
    suspend fun save(context: Context, draft: AiConfig): AiConfig {
        init(context)
        val c = draft.cleaned()
        withContext(Dispatchers.IO) { checkNotNull(store).write(c) }
        config = c
        if (c.isCloud) {
            gatewayAuth?.prewarm(c.effectiveCloudBaseUrl())
        }
        return c
    }

    /** 测试连接（用已保存的配置；设置页先 [save] 再测，「测过的」就是「存下的」），一行结果。 */
    suspend fun test(service: AiService, saved: AiConfig): AiTestOutcome =
        withContext(Dispatchers.IO) { AiConnectionTester().test(service, saved) }
}
