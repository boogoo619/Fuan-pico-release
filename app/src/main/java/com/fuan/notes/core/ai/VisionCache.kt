package com.fuan.notes.core.ai

import com.fuan.notes.core.json.Json
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** 纯 JVM SHA-256 摘要工具（用于 `.fuan/vision-cache/<sha256>.json` 缓存键）。 */
object VisionSha256 {
    private const val BUFFER_BYTES = 8192

    fun of(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return toLowerHex(digest)
    }

    fun of(file: File): String? {
        if (!file.isFile) return null
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(BUFFER_BYTES)
        return runCatching {
            file.inputStream().use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    digest.update(buf, 0, read)
                }
            }
            toLowerHex(digest.digest())
        }.getOrNull()
    }

    private fun toLowerHex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            append(HEX[v ushr 4])
            append(HEX[v and 0x0F])
        }
    }

    private const val HEX = "0123456789abcdef"
}

/**
 * 本地视觉 AI 读图结果缓存（纯 JVM）：
 * - 存放在 `VaultFiles.fuanDir/vision-cache/<sha256>.json`，不进用户目录、不随 OSS 同步；
 * - 原子临时文件写入 + 最多保留 500 项，超出时按最后访问/修改时间淘汰最旧项。
 */
class VisionCache(
    private val cacheDir: File,
    private val maxEntries: Int = MAX_ENTRIES,
) {
    private val lock = Any()

    fun get(sha256: String): VisionResult? {
        val target = entryFile(sha256) ?: return null
        synchronized(lock) {
            if (!target.isFile) return null
            val parsed = runCatching { Json.parse(target.readText(Charsets.UTF_8)) }.getOrNull() ?: return null
            val obj = parsed.obj ?: return null
            val version = (obj["version"] as? Number)?.toInt() ?: return null
            if (version != VERSION) return null
            val result = VisionResult.fromJson(obj["result"], cached = true) ?: return null
            runCatching { target.setLastModified(System.currentTimeMillis()) }
            return result
        }
    }

    fun put(sha256: String, result: VisionResult) {
        val cleanHash = validSha256(sha256) ?: return
        val target = entryFile(cleanHash) ?: return
        val payload = Json.write(
            jobj(
                "version" to VERSION,
                "sha256" to cleanHash,
                "updated_at" to System.currentTimeMillis(),
                "result" to result.copy(cached = false).toJson(),
            ),
        )
        synchronized(lock) {
            cacheDir.mkdirs()
            val tmp = File.createTempFile("vision-", ".tmp", cacheDir)
            try {
                tmp.outputStream().use { out ->
                    out.write(payload.toByteArray(Charsets.UTF_8))
                    out.fd.sync()
                }
                try {
                    Files.move(
                        tmp.toPath(),
                        target.toPath(),
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING,
                    )
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            } finally {
                if (tmp.exists()) tmp.delete()
            }
            pruneLocked()
        }
    }

    fun invalidate(sha256: String) {
        val target = entryFile(sha256) ?: return
        synchronized(lock) {
            if (target.exists()) target.delete()
        }
    }

    fun invalidateFile(file: File) {
        val sha = VisionSha256.of(file) ?: return
        invalidate(sha)
    }

    fun clear() {
        synchronized(lock) {
            cacheDir.listFiles()?.forEach { f ->
                if (f.isFile && f.name.endsWith(".json")) {
                    f.delete()
                }
            }
        }
    }

    private fun entryFile(sha256: String): File? {
        val clean = validSha256(sha256) ?: return null
        return File(cacheDir, "$clean.json")
    }

    private fun pruneLocked() {
        val limit = maxEntries.coerceAtLeast(1)
        val entries = cacheDir.listFiles()?.filter { it.isFile && it.name.endsWith(".json") }.orEmpty()
        if (entries.size <= limit) return
        val toDelete = entries.sortedBy { it.lastModified() }.take(entries.size - limit)
        for (f in toDelete) {
            f.delete()
        }
    }

    companion object {
        const val VERSION = 1
        const val MAX_ENTRIES = 500

        private fun validSha256(raw: String): String? {
            val s = raw.trim().lowercase()
            if (s.length != 64 || !s.all { it in '0'..'9' || it in 'a'..'f' }) return null
            return s
        }
    }
}
