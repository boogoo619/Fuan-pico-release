package com.fuan.notes.core.sync

import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/** 远端对象的版本：ETag（含引号，原样比较）与字节数。 */
data class RemoteObject(val tag: String, val size: Long)

/** 同步引擎看到的远端。生产用 [OssClient]，测试用内存实现。 */
interface SyncRemote {
    /** 仓库前缀下的全部对象，键为仓库内相对路径。 */
    suspend fun list(): Map<String, RemoteObject>
    suspend fun get(path: String, expected: RemoteObject): ByteArray
    /** [replacing] 为 null 表示远端此前没有该对象；与实际不符时抛出，不覆盖别人的新版本。 */
    suspend fun put(path: String, data: ByteArray, modifiedMillis: Long, replacing: RemoteObject?): RemoteObject
    suspend fun delete(path: String, replacing: RemoteObject)
}

/** 一次 HTTP 往返，抽出来是为了在单元测试里替换掉网络。 */
fun interface HttpTransport {
    class Response(val status: Int, val headers: Map<String, String>, val body: ByteArray) {
        /** 头名不区分大小写。 */
        fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
    }

    @Throws(IOException::class)
    fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?): Response
}

/** 基于 HttpURLConnection 的传输，不引入第三方库。 */
object UrlConnectionTransport : HttpTransport {
    override fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?): HttpTransport.Response {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 15_000
            conn.readTimeout = 60_000
            conn.useCaches = false
            conn.instanceFollowRedirects = false
            // Host 由连接自己按 URL 填写，与签名里的 host 相同；手动设置在部分 JDK 上会被忽略
            headers.forEach { (k, v) -> if (!k.equals("host", ignoreCase = true)) conn.setRequestProperty(k, v) }
            if (body != null) {
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(body.size)
                conn.outputStream.use { it.write(body) }
            }
            val status = conn.responseCode
            val stream = if (status >= 400) conn.errorStream else if (method == "HEAD") null else conn.inputStream
            val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            val fields = conn.headerFields.entries.filter { it.key != null && it.value.isNotEmpty() }
                .associate { it.key to it.value.first() }
            return HttpTransport.Response(status, fields, bytes)
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * 通用 S3 SigV4 兼容客户端（阿里云 OSS、Cloudflare R2、AWS S3、腾讯云 COS、华为云 OBS、MinIO 等）：
 * 列举 / 下载 / 上传 / 删除 / 连通性测试。
 * 对象键 = 前缀 + 仓库内相对路径，与 Remotely Save 和 visionOS 版的远端布局一致。
 */
class OssClient(
    config: OssConfig,
    private val transport: HttpTransport = UrlConnectionTransport,
    private val now: () -> Long = System::currentTimeMillis,
) : SyncRemote {

    val config: OssConfig = config.validated()
    private val host = if (this.config.forcePathStyle) this.config.endpoint else "${this.config.bucket}.${this.config.endpoint}"

    private fun changed() = SyncException("同步期间远端文件发生变化，请再次同步。")

    private fun canonicalObjectPath(key: String): String {
        if (!config.forcePathStyle) return SigV4.canonicalPath(key)
        val bucketSegment = "/${SigV4.encode(config.bucket)}"
        return if (key.isEmpty()) bucketSegment else bucketSegment + SigV4.canonicalPath(key)
    }

    private fun request(
        method: String,
        key: String = "",
        query: Map<String, String> = emptyMap(),
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
        allowMissing: Boolean = false,
    ): HttpTransport.Response {
        val path = canonicalObjectPath(key)
        val params = SigV4.canonicalQuery(query)
        val timestamp = SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(now()))
        val payload = Hashing.sha256Hex(body ?: ByteArray(0))
        val fields = LinkedHashMap(headers)
        fields["host"] = host
        fields["x-amz-content-sha256"] = payload
        fields["x-amz-date"] = timestamp
        val signed = SigV4.sign(method, path, params, fields, payload, config.accessKeyId, config.accessKeySecret, config.region, "s3", timestamp)
        fields["Authorization"] = signed.authorization
        // OSS 对可压缩的内容做动态 gzip 时会省略 ETag，下载与核对必须拿原始表示
        if (method == "GET" || method == "HEAD") fields["Accept-Encoding"] = "identity"
        // 不指定时 HttpURLConnection 会填 form 类型，OSS 会原样记成对象的 Content-Type
        if (body != null) fields["Content-Type"] = "application/octet-stream"
        val url = "https://$host$path" + if (params.isEmpty()) "" else "?$params"
        val response = try {
            transport.send(method, url, fields, body)
        } catch (e: IOException) {
            throw SyncException("无法连接 OSS（${e.message ?: e.javaClass.simpleName}），请检查网络后重试。")
        }
        if (response.status !in 200..299 && !(allowMissing && response.status == 404)) {
            throw SyncException("OSS 请求失败（HTTP ${response.status}），请检查配置、权限或重试。")
        }
        return response
    }

    /** 轻量连通性测试：列举至多 1 个对象并校验返回 XML，不写任何远端数据。 */
    suspend fun testConnection() {
        val query = linkedMapOf(
            "list-type" to "2",
            "prefix" to config.prefix,
            "max-keys" to "1",
            "encoding-type" to "url",
        )
        parseListPage(request("GET", query = query).body)
    }

    override suspend fun list(): Map<String, RemoteObject> {
        val result = HashMap<String, RemoteObject>()
        val query = linkedMapOf("list-type" to "2", "prefix" to config.prefix, "encoding-type" to "url")
        val seen = HashSet<String>()
        while (true) {
            val page = parseListPage(request("GET", query = query).body)
            for ((key, obj) in page.objects) {
                if (!key.startsWith(config.prefix)) throw SyncException("OSS 返回了仓库以外的对象。")
                val path = key.removePrefix(config.prefix)
                // 以 `/` 结尾的是控制台建的「目录」占位对象，不是文件
                if (path.isEmpty() || path.endsWith("/")) continue
                if (result.put(path, obj) != null) throw SyncException("远端文件名重复。")
            }
            if (!page.truncated) return result
            if (page.token.isEmpty() || !seen.add(page.token)) throw SyncException("OSS 分页标记无效。")
            query["continuation-token"] = page.token
        }
    }

    override suspend fun get(path: String, expected: RemoteObject): ByteArray {
        val response = request("GET", config.prefix + path, headers = mapOf("if-match" to expected.tag))
        if (response.header("ETag") != expected.tag || response.body.size.toLong() != expected.size) throw changed()
        return response.body
    }

    /** 写入或删除前再核对一次版本：该端点不支持条件 PUT（返回 400），只能分两步。 */
    private fun check(path: String, expected: RemoteObject?) {
        val response = request("HEAD", config.prefix + path, allowMissing = true)
        val tag = if (response.status == 404) null else response.header("ETag")
        if ((response.status == 404) != (expected == null) || tag != expected?.tag) throw changed()
    }

    override suspend fun put(path: String, data: ByteArray, modifiedMillis: Long, replacing: RemoteObject?): RemoteObject {
        check(path, replacing)
        // Remotely Save 从 mtime / ctime 元数据读客户端修改时间（秒，可带小数）
        val stamp = secondsText(modifiedMillis)
        val headers = linkedMapOf("x-amz-meta-mtime" to stamp, "x-amz-meta-ctime" to stamp)
        // `x-oss-forbid-overwrite` 为阿里云 OSS 私有扩展头；其余 S3 兼容服务仅依赖前置 HEAD 检查与标准 SigV4
        if (replacing == null && config.isAliyunOss) headers["x-oss-forbid-overwrite"] = "true"
        val response = request("PUT", config.prefix + path, headers = headers, body = data)
        val tag = response.header("ETag") ?: throw changed()
        return RemoteObject(tag, data.size.toLong())
    }

    override suspend fun delete(path: String, replacing: RemoteObject) {
        check(path, replacing)
        request("DELETE", config.prefix + path)
    }

    class ListPage(val objects: List<Pair<String, RemoteObject>>, val truncated: Boolean, val token: String)

    companion object {
        /** 毫秒 → 秒的十进制文本，不用科学计数法（Double.toString 会写成 1.7E9）。 */
        fun secondsText(millis: Long): String =
            java.math.BigDecimal.valueOf(millis, 3).stripTrailingZeros().toPlainString()

        /** 解析 ListObjectsV2 的一页；任何条目缺字段都视为清单不完整，宁可失败也不误判为「远端已删」。 */
        fun parseListPage(xml: ByteArray): ListPage {
            val incomplete = SyncException("OSS 文件清单不完整，请重试。")
            val doc = try {
                DocumentBuilderFactory.newInstance().apply {
                    isNamespaceAware = false
                    // 不解析外部实体；Android 的解析器不认这个特性时本来也不加载外部实体
                    runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                }.newDocumentBuilder().parse(ByteArrayInputStream(xml))
            } catch (e: Exception) {
                throw incomplete
            }
            val root = doc.documentElement
            fun Element.child(name: String): String? {
                val nodes = getElementsByTagName(name)
                for (i in 0 until nodes.length) {
                    val n = nodes.item(i)
                    if (n.parentNode === this) return n.textContent
                }
                return null
            }
            val truncated = when (root.child("IsTruncated")) {
                "true" -> true
                "false" -> false
                else -> throw incomplete
            }
            val contents = root.getElementsByTagName("Contents")
            val objects = (0 until contents.length).map { i ->
                val e = contents.item(i) as Element
                val key = e.child("Key")?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
                val size = e.child("Size")?.toLongOrNull()
                val tag = e.child("ETag")
                if (key == null || size == null || size < 0 || tag.isNullOrEmpty()) throw incomplete
                key to RemoteObject(tag, size)
            }
            return ListPage(objects, truncated, root.child("NextContinuationToken").orEmpty())
        }
    }
}
