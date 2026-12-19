package com.fuan.notes.data.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import com.fuan.notes.core.ai.AiConfig
import com.fuan.notes.core.ai.AiDefaults
import com.fuan.notes.core.ai.AiServiceMode
import com.fuan.notes.core.ai.FlashAsr
import com.fuan.notes.core.ai.Model3dPreset
import com.fuan.notes.core.ai.TripoRegion
import com.fuan.notes.core.json.Json
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AI 服务配置（含模式 `off` / `cloud` / `custom` 及自定义端点与 Key），整份加密后存进应用内部的 SharedPreferences（与 [com.fuan.notes.data.sync.OssCredentialStore] 同一做法）：
 * 密钥是 Android Keystore 里生成的 AES-256-GCM 密钥，不可导出；每次加密用新的随机 IV，存储格式为 Base64(IV ‖ 密文含 GCM 标签)。
 *
 * - 本设备一份（不按仓库分），**不进仓库、不进 `.fuan/`、不随 OSS 同步、不进日志**（star-map-ai.md 第 1 节）；
 * - 切换为 `off` 模式时完整保留已存储的自定义端点与 Key，切回 `custom` 即可恢复；
 * - prefs 已从备份与设备迁移中排除（res/xml/backup_rules.xml、data_extraction_rules.xml）。
 */
data class GatewayAuthState(
    val deviceId: String,
    val token: String = "",
    val expiresAtSeconds: Long = 0L,
)

class AiKeyStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 读不出（密钥丢失、数据损坏）或首次安装时，默认启用「浮案云服务」开箱可用。 */
    fun read(): AiConfig {
        val stored = prefs.getString(ENTRY, null) ?: return AiConfig.cloudDefault()
        return try {
            decode(decrypt(stored))
        } catch (e: Exception) {
            // 不带异常详情以外的任何内容：日志里不能出现 key
            Log.w("Fuan", "AI 服务配置无法解密，已恢复默认云服务（${e.javaClass.simpleName}）")
            prefs.edit().remove(ENTRY).apply()
            AiConfig.cloudDefault()
        }
    }

    fun write(config: AiConfig) {
        val sealed = encrypt(encode(config))
        check(prefs.edit().putString(ENTRY, sealed).commit()) { "无法保存 AI 服务配置。" }
    }

    fun readGatewayState(): GatewayAuthState? {
        val stored = prefs.getString(GATEWAY_ENTRY, null) ?: return null
        return try {
            decodeGateway(decrypt(stored))
        } catch (e: Exception) {
            Log.w("Fuan", "云服务令牌无法解密，将重新领取（${e.javaClass.simpleName}）")
            prefs.edit().remove(GATEWAY_ENTRY).apply()
            null
        }
    }

    fun writeGatewayState(state: GatewayAuthState) {
        val sealed = encrypt(encodeGateway(state))
        check(prefs.edit().putString(GATEWAY_ENTRY, sealed).commit()) { "无法保存云服务令牌。" }
    }

    private fun encrypt(plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        check(iv.size == IV_BYTES) { "加密参数异常。" }
        val sealed = iv + cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(sealed, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        val raw = Base64.decode(encoded, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, raw, 0, IV_BYTES))
        return String(cipher.doFinal(raw, IV_BYTES, raw.size - IV_BYTES), Charsets.UTF_8)
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    companion object {
        const val PREFS = "ai_credentials"
        private const val ENTRY = "config"
        private const val GATEWAY_ENTRY = "gateway_auth"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val ALIAS = "fuan.ai.credentials"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128

        fun encode(c: AiConfig): String = Json.write(
            linkedMapOf(
                "version" to 4,
                "mode" to c.mode.raw,
                "cloudBaseUrl" to c.cloudBaseUrl,
                "speechEndpoint" to c.speechEndpoint,
                "speechFallbackEndpoint" to c.speechFallbackEndpoint,
                "speechModel" to c.speechModel,
                "speechKey" to c.speechKey,
                "llmBaseUrl" to c.llmBaseUrl,
                "llmModel" to c.llmModel,
                "llmKey" to c.llmKey,
                "judgeEndpoint" to c.judgeEndpoint,
                "judgeModel" to c.judgeModel,
                "judgeKey" to c.judgeKey,
                "visionUseLlm" to c.visionUseLlm,
                "visionBaseUrl" to c.visionBaseUrl,
                "visionModel" to c.visionModel,
                "visionKey" to c.visionKey,
                "model3dRegion" to c.model3dRegion.raw,
                "model3dCustomBaseUrl" to c.model3dCustomBaseUrl,
                "model3dKey" to c.model3dKey,
                "model3dPreset" to c.model3dPreset.raw,
            ),
        )

        fun decode(text: String): AiConfig {
            val o = Json.parse(text) as? Map<*, *> ?: return AiConfig.cloudDefault()
            fun s(k: String) = o[k] as? String ?: ""
            fun b(k: String, default: Boolean) = o[k] as? Boolean ?: default
            val speechKey = s("speechKey")
            val llmKey = s("llmKey")
            val judgeKey = s("judgeKey")
            val visionKey = s("visionKey")
            val model3dKey = s("model3dKey")
            val rawMode = o["mode"] as? String
            val mode = if (rawMode != null) {
                AiServiceMode.fromRaw(rawMode)
            } else {
                val hasLegacyKey = listOf(speechKey, llmKey, judgeKey, visionKey, model3dKey).any { it.isNotBlank() }
                if (hasLegacyKey) AiServiceMode.CUSTOM else AiServiceMode.CLOUD
            }
            return AiConfig(
                mode = mode,
                cloudBaseUrl = s("cloudBaseUrl").ifEmpty { AiDefaults.CLOUD_BASE_URL },
                speechKey = speechKey,
                llmBaseUrl = s("llmBaseUrl").ifEmpty { AiDefaults.LLM_BASE_URL },
                llmModel = s("llmModel").ifEmpty { AiDefaults.LLM_MODEL },
                llmKey = llmKey,
                judgeKey = judgeKey,
                visionUseLlm = b("visionUseLlm", false),
                visionBaseUrl = s("visionBaseUrl").ifEmpty { AiDefaults.VISION_BASE_URL },
                visionModel = s("visionModel").ifEmpty { AiDefaults.VISION_MODEL },
                visionKey = visionKey,
                model3dRegion = TripoRegion.fromRaw(o["model3dRegion"] as? String),
                model3dCustomBaseUrl = s("model3dCustomBaseUrl"),
                model3dKey = model3dKey,
                model3dPreset = Model3dPreset.fromRaw(o["model3dPreset"] as? String),
                speechEndpoint = s("speechEndpoint").ifEmpty { AiDefaults.SPEECH_ENDPOINT },
                speechFallbackEndpoint = s("speechFallbackEndpoint").ifEmpty { FlashAsr.ENDPOINT },
                speechModel = s("speechModel").ifEmpty { AiDefaults.SPEECH_MODEL },
                judgeEndpoint = s("judgeEndpoint").ifEmpty { AiDefaults.JUDGE_ENDPOINT },
                judgeModel = s("judgeModel").ifEmpty { AiDefaults.JUDGE_MODEL },
            )
        }

        fun encodeGateway(state: GatewayAuthState): String = Json.write(
            linkedMapOf(
                "deviceId" to state.deviceId,
                "token" to state.token,
                "expiresAtSeconds" to state.expiresAtSeconds,
            ),
        )

        fun decodeGateway(text: String): GatewayAuthState? {
            val o = Json.parse(text) as? Map<*, *> ?: return null
            val deviceId = (o["deviceId"] as? String)?.trim().orEmpty()
            if (deviceId.isEmpty()) return null
            val token = (o["token"] as? String).orEmpty()
            val exp = (o["expiresAtSeconds"] as? Number)?.toLong() ?: 0L
            return GatewayAuthState(deviceId = deviceId, token = token, expiresAtSeconds = exp)
        }
    }
}
