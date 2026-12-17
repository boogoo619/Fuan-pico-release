package com.fuan.notes.data.sync

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import com.fuan.notes.core.sync.OssConfig
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 按仓库保存 OSS 配置（含 AccessKey），整份配置加密后存进应用内部的 SharedPreferences。
 *
 * 密钥是 Android Keystore 里生成的 AES-256-GCM 密钥，不可导出，所以 prefs 文件被拷走也解不开；
 * 每次加密用新的随机 IV，存储格式为 Base64(IV ‖ 密文含 GCM 标签)。
 * prefs 已从备份中排除：密钥不随备份迁移，恢复到新设备的密文只会是解不开的垃圾。
 */
class OssCredentialStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 读不出（密钥丢失、数据损坏）时当作未配置，并清掉这条，免得每次启动都报错。 */
    fun read(vaultId: String): OssConfig? {
        val stored = prefs.getString(vaultId, null) ?: return null
        return try {
            val raw = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, raw, 0, IV_BYTES))
            val plain = cipher.doFinal(raw, IV_BYTES, raw.size - IV_BYTES)
            OssConfig.decode(String(plain, Charsets.UTF_8)).validated()
        } catch (e: Exception) {
            Log.w("Fuan", "OSS 配置无法解密，已视为未配置：$vaultId", e)
            prefs.edit().remove(vaultId).apply()
            null
        }
    }

    /** [config] 为 null 即删除（断开连接）。 */
    fun write(vaultId: String, config: OssConfig?) {
        if (config == null) {
            check(prefs.edit().remove(vaultId).commit()) { "无法删除 OSS 配置。" }
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        check(iv.size == IV_BYTES) { "加密参数异常。" }
        val sealed = iv + cipher.doFinal(config.encode().toByteArray(Charsets.UTF_8))
        check(prefs.edit().putString(vaultId, Base64.encodeToString(sealed, Base64.NO_WRAP)).commit()) { "无法保存 OSS 配置。" }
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
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        const val PREFS = "oss_credentials"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val ALIAS = "fuan.oss.credentials"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
    }
}
