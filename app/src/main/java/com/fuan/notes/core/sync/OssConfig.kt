package com.fuan.notes.core.sync

import com.fuan.notes.core.json.Json

/** 同步中可以直接展示给用户的错误（中文说明）。 */
class SyncException(message: String) : Exception(message)

/**
 * 阿里云 OSS（S3 兼容接口）的连接配置，字段与 Remotely Save 的 S3 设置一一对应。
 * 一律走 HTTPS：[endpoint] 只存主机名，不接受 `http://`。
 */
data class OssConfig(
    val endpoint: String = "",
    val region: String = "",
    val bucket: String = "",
    val prefix: String = "",
    val accessKeyId: String = "",
    val accessKeySecret: String = "",
) {

    /**
     * 规整并校验：去空白、去掉 `https://` 与末尾 `/`；前缀去掉两端 `/` 后补一个 `/`。
     * 前缀规则与 visionOS 版一致，保证两端写到同一组对象键。
     */
    fun validated(): OssConfig {
        var host = endpoint.trim().lowercase().removePrefix("https://")
        host = host.removeSuffix("/")
        var path = prefix.trim().trim('/')
        val value = OssConfig(host, region.trim(), bucket.trim(), path, accessKeyId.trim(), accessKeySecret.trim())
        if (!ENDPOINT.matches(value.endpoint) || !BUCKET.matches(value.bucket) || !REGION.matches(value.region) ||
            value.accessKeyId.isEmpty() || value.accessKeySecret.isEmpty()
        ) throw SyncException("请填写阿里云 OSS 的 Endpoint、Region、Bucket 和两项 AccessKey。")
        if (path.isNotEmpty()) {
            if (path.split('/').any { it.isEmpty() || it == "." || it == ".." }) throw SyncException("远端前缀含无效目录。")
            path += "/"
        }
        return value.copy(prefix = path)
    }

    /**
     * 远端位置的标识（`endpoint/bucket/prefix` 的 SHA-256）。同步记录按它分文件保存：
     * 换了桶或前缀，就是另一份基线，不会把旧基线误用到新位置上。须在 [validated] 之后调用。
     */
    val remoteId: String get() = Hashing.sha256Hex("$endpoint/$bucket/$prefix".toByteArray(Charsets.UTF_8))

    /** 设置页显示用：`bucket/前缀`。 */
    val label: String get() = bucket + if (prefix.isEmpty()) "" else "/" + prefix.trimEnd('/')

    fun encode(): String = Json.write(
        linkedMapOf(
            "endpoint" to endpoint, "region" to region, "bucket" to bucket, "prefix" to prefix,
            "accessKeyId" to accessKeyId, "accessKeySecret" to accessKeySecret,
        )
    )

    /** 不在日志或界面里泄露密钥。 */
    override fun toString(): String = "OssConfig(endpoint=$endpoint, region=$region, bucket=$bucket, prefix=$prefix)"

    companion object {
        private val ENDPOINT = Regex("^oss-[a-z0-9-]+\\.aliyuncs\\.com$")
        private val BUCKET = Regex("^[a-z0-9][a-z0-9-]{1,61}[a-z0-9]$")
        private val REGION = Regex("^[A-Za-z0-9-]+$")

        fun decode(text: String): OssConfig {
            val map = Json.parse(text) as? Map<*, *> ?: throw SyncException("OSS 配置已损坏。")
            fun field(name: String) = map[name] as? String ?: ""
            return OssConfig(
                field("endpoint"), field("region"), field("bucket"), field("prefix"),
                field("accessKeyId"), field("accessKeySecret"),
            )
        }
    }
}
