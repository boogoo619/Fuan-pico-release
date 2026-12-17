package com.fuan.notes.core.sync

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import java.security.MessageDigest

internal object Hashing {
    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
    fun sha256Hex(bytes: ByteArray): String = hex(sha256(bytes))
    fun hmac(key: ByteArray, message: String): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            doFinal(message.toByteArray(Charsets.UTF_8))
        }
    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

/**
 * AWS Signature Version 4（S3 风格：对象键只编码一次，`/` 保留）。
 * 纯函数，时间由调用方给，便于用 AWS 官方测试向量核对。
 */
object SigV4 {

    class Signed(val canonicalRequest: String, val stringToSign: String, val signature: String, val authorization: String)

    /** RFC 3986 非保留字符以外全部按 UTF-8 百分号编码（大写十六进制），与 visionOS 版一致。 */
    fun encode(text: String): String {
        val out = StringBuilder()
        for (b in text.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xff
            if (c in 'A'.code..'Z'.code || c in 'a'.code..'z'.code || c in '0'.code..'9'.code ||
                c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code
            ) out.append(c.toChar()) else out.append('%').append("%02X".format(c))
        }
        return out.toString()
    }

    /** 对象键 → 规范路径：逐段编码，保留分隔符。空键即桶根 `/`。 */
    fun canonicalPath(key: String): String = "/" + key.split('/').joinToString("/") { encode(it) }

    /** 查询参数按键排序后编码；这一串同时用作实际请求的查询字符串。 */
    fun canonicalQuery(query: Map<String, String>): String =
        query.entries.sortedBy { it.key }.joinToString("&") { "${encode(it.key)}=${encode(it.value)}" }

    /**
     * @param headers 参与签名的全部请求头（含 host、x-amz-date）；名字会转小写、值去两端空白。
     * @param timestamp `yyyyMMdd'T'HHmmss'Z'`
     */
    fun sign(
        method: String,
        path: String,
        query: String,
        headers: Map<String, String>,
        payloadHash: String,
        accessKeyId: String,
        secret: String,
        region: String,
        service: String,
        timestamp: String,
    ): Signed {
        val fields = headers.entries.associate { it.key.lowercase() to it.value.trim() }.toSortedMap()
        val signedHeaders = fields.keys.joinToString(";")
        val canonical = listOf(
            method, path, query,
            fields.entries.joinToString("") { "${it.key}:${it.value}\n" },
            signedHeaders, payloadHash,
        ).joinToString("\n")
        val day = timestamp.take(8)
        val scope = "$day/$region/$service/aws4_request"
        val stringToSign = "AWS4-HMAC-SHA256\n$timestamp\n$scope\n" + Hashing.sha256Hex(canonical.toByteArray(Charsets.UTF_8))
        var key = "AWS4$secret".toByteArray(Charsets.UTF_8)
        for (part in listOf(day, region, service, "aws4_request")) key = Hashing.hmac(key, part)
        val signature = Hashing.hex(Hashing.hmac(key, stringToSign))
        val authorization = "AWS4-HMAC-SHA256 Credential=$accessKeyId/$scope, SignedHeaders=$signedHeaders, Signature=$signature"
        return Signed(canonical, stringToSign, signature, authorization)
    }
}
