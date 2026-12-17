package com.fuan.notes.core.sync

import com.fuan.notes.core.json.Json

/** 同步中可以直接展示给用户的错误（中文说明）。 */
class SyncException(message: String) : Exception(message)

/** 常用 S3 / OSS 对象存储预设（仅填充示例 Endpoint、默认 Region 与访问风格，用户可自由修改）。 */
enum class OssProviderPreset(
    val id: String,
    val label: String,
    val endpointExample: String,
    val defaultRegion: String,
    val forcePathStyle: Boolean,
    val hint: String,
) {
    ALIYUN(
        id = "aliyun",
        label = "阿里云 OSS",
        endpointExample = "oss-cn-hangzhou.aliyuncs.com",
        defaultRegion = "cn-hangzhou",
        forcePathStyle = false,
        hint = "使用阿里云 OSS 标准端点（Virtual-Hosted），默认关闭路径风格访问。",
    ),
    R2(
        id = "r2",
        label = "Cloudflare R2",
        endpointExample = "<account_id>.r2.cloudflarestorage.com",
        defaultRegion = "auto",
        forcePathStyle = true,
        hint = "Cloudflare R2 建议 Region 填 auto，并开启路径风格访问（Path-Style）。",
    ),
    AWS_S3(
        id = "aws",
        label = "AWS S3",
        endpointExample = "s3.ap-northeast-1.amazonaws.com",
        defaultRegion = "ap-northeast-1",
        forcePathStyle = false,
        hint = "使用标准 AWS S3 区域端点，Region 须与桶所在区域一致。",
    ),
    TENCENT_COS(
        id = "cos",
        label = "腾讯云 COS",
        endpointExample = "cos.ap-guangzhou.myqcloud.com",
        defaultRegion = "ap-guangzhou",
        forcePathStyle = false,
        hint = "腾讯云 COS S3 兼容端点，默认关闭路径风格访问。",
    ),
    HUAWEI_OBS(
        id = "obs",
        label = "华为云 OBS",
        endpointExample = "obs.cn-east-3.myhuaweicloud.com",
        defaultRegion = "cn-east-3",
        forcePathStyle = false,
        hint = "华为云 OBS S3 兼容端点，默认关闭路径风格访问。",
    ),
    MINIO(
        id = "minio",
        label = "MinIO / 自建 S3",
        endpointExample = "minio.example.com:9000",
        defaultRegion = "us-east-1",
        forcePathStyle = true,
        hint = "自建 MinIO / RustFS / Ceph 支持指定端口，通常需开启路径风格访问（Path-Style）。",
    );

    companion object {
        fun detect(config: OssConfig): OssProviderPreset? {
            val host = config.endpoint.trim().lowercase().removePrefix("https://").removeSuffix("/").substringBefore(':')
            return when {
                host.endsWith(".aliyuncs.com") -> ALIYUN
                host.endsWith(".r2.cloudflarestorage.com") -> R2
                host.endsWith(".amazonaws.com") -> AWS_S3
                host.endsWith(".myqcloud.com") -> TENCENT_COS
                host.endsWith(".myhuaweicloud.com") -> HUAWEI_OBS
                config.forcePathStyle && host.isNotEmpty() -> MINIO
                else -> null
            }
        }
    }
}

/**
 * 兼容标准 S3 SigV4 协议的对象存储连接配置（阿里云 OSS、Cloudflare R2、AWS S3、腾讯云 COS、华为云 OBS、MinIO 等），
 * 字段与 Remotely Save 的 S3 设置一一对应。一律走 HTTPS：[endpoint] 只存主机名（可选 `:port`），不接受 `http://`。
 */
data class OssConfig(
    val endpoint: String = "",
    val region: String = "",
    val bucket: String = "",
    val prefix: String = "",
    val accessKeyId: String = "",
    val accessKeySecret: String = "",
    val forcePathStyle: Boolean = false,
) {
    /** 是否为阿里云 OSS 端点（仅阿里云发送 `x-oss-forbid-overwrite` 私有头）。 */
    val isAliyunOss: Boolean
        get() = endpoint.substringBefore(':').let { it == "aliyuncs.com" || it.endsWith(".aliyuncs.com", ignoreCase = true) }

    /** 界面展示用的服务商简称。 */
    val providerDisplayName: String
        get() = when {
            isAliyunOss -> "阿里云 OSS"
            endpoint.substringBefore(':').endsWith(".r2.cloudflarestorage.com", ignoreCase = true) -> "Cloudflare R2"
            endpoint.substringBefore(':').endsWith(".amazonaws.com", ignoreCase = true) -> "AWS S3"
            endpoint.substringBefore(':').endsWith(".myqcloud.com", ignoreCase = true) -> "腾讯云 COS"
            endpoint.substringBefore(':').endsWith(".myhuaweicloud.com", ignoreCase = true) -> "华为云 OBS"
            forcePathStyle -> "自建 S3 / MinIO"
            else -> "S3 兼容存储"
        }

    /**
     * 规整并校验：去空白、去掉 `https://` 与末尾 `/`；前缀去掉两端 `/` 后补一个 `/`。
     * 前缀规则与 visionOS 版一致，保证两端写到同一组对象键。
     */
    fun validated(): OssConfig {
        val rawEndpoint = endpoint.trim().lowercase()
        if (rawEndpoint.startsWith("http://")) {
            throw SyncException("Endpoint 仅支持 HTTPS，不接受 http://。")
        }
        var host = rawEndpoint.removePrefix("https://")
        host = host.removeSuffix("/")
        var path = prefix.trim().trim('/')
        val value = OssConfig(host, region.trim(), bucket.trim(), path, accessKeyId.trim(), accessKeySecret.trim(), forcePathStyle)
        if (!isValidEndpoint(value.endpoint) || !isValidBucket(value.bucket) || !REGION.matches(value.region) ||
            value.accessKeyId.isEmpty() || value.accessKeySecret.isEmpty()
        ) throw SyncException("请填写对象存储的 Endpoint、Region、Bucket 和两项 AccessKey。")
        if (path.isNotEmpty()) {
            if (path.split('/').any { it.isEmpty() || it == "." || it == ".." }) throw SyncException("远端前缀含无效目录。")
            path += "/"
        }
        return value.copy(prefix = path)
    }

    /**
     * 远端位置的标识（`endpoint/bucket/prefix` 的 SHA-256；开启 Path-Style 时追加 `#path` 隔离基线）。
     * 同步记录按它分文件保存：换了桶、前缀或访问风格就是另一份基线，不会误用旧基线。须在 [validated] 之后调用。
     */
    val remoteId: String
        get() {
            val base = "$endpoint/$bucket/$prefix" + if (forcePathStyle) "#path" else ""
            return Hashing.sha256Hex(base.toByteArray(Charsets.UTF_8))
        }

    /** 设置页显示用：`bucket/前缀`。 */
    val label: String get() = bucket + if (prefix.isEmpty()) "" else "/" + prefix.trimEnd('/')

    fun encode(): String = Json.write(
        linkedMapOf(
            "endpoint" to endpoint,
            "region" to region,
            "bucket" to bucket,
            "prefix" to prefix,
            "accessKeyId" to accessKeyId,
            "accessKeySecret" to accessKeySecret,
            "forcePathStyle" to forcePathStyle,
        )
    )

    /** 不在日志或界面里泄露密钥。 */
    override fun toString(): String =
        "OssConfig(endpoint=$endpoint, region=$region, bucket=$bucket, prefix=$prefix, forcePathStyle=$forcePathStyle)"

    companion object {
        private val HOST_LABEL = Regex("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+$")
        private val BUCKET = Regex("^[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]$")
        private val REGION = Regex("^[A-Za-z0-9-]+$")

        private fun isValidEndpoint(endpoint: String): Boolean {
            if (endpoint.isEmpty() || endpoint.contains('/') || endpoint.contains('?') || endpoint.contains('#') || endpoint.contains('@')) {
                return false
            }
            val colonIdx = endpoint.indexOf(':')
            val host = if (colonIdx >= 0) {
                val portStr = endpoint.substring(colonIdx + 1)
                if (endpoint.indexOf(':', colonIdx + 1) >= 0) return false
                val port = portStr.toIntOrNull() ?: return false
                if (port !in 1..65535) return false
                endpoint.substring(0, colonIdx)
            } else {
                endpoint
            }
            return host == "localhost" || HOST_LABEL.matches(host)
        }

        private fun isValidBucket(bucket: String): Boolean =
            BUCKET.matches(bucket) && !bucket.contains("..")

        fun decode(text: String): OssConfig {
            val map = Json.parse(text) as? Map<*, *> ?: throw SyncException("OSS 配置已损坏。")
            fun field(name: String) = map[name] as? String ?: ""
            return OssConfig(
                endpoint = field("endpoint"),
                region = field("region"),
                bucket = field("bucket"),
                prefix = field("prefix"),
                accessKeyId = field("accessKeyId"),
                accessKeySecret = field("accessKeySecret"),
                forcePathStyle = map["forcePathStyle"] as? Boolean ?: false,
            )
        }
    }
}
