package com.fuan.notes.core.sync

import com.fuan.notes.core.json.Json
import com.fuan.notes.core.vault.VaultFiles
import com.fuan.notes.core.vault.VaultPaths
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.yield

/** 一次同步的计数。 */
data class SyncReport(
    val downloads: Int = 0,
    val uploads: Int = 0,
    val deletions: Int = 0,
    val conflicts: Int = 0,
    val skipped: Int = 0,
) {
    val transfers: Int get() = downloads + uploads + deletions
}

/** 同步结果的文案，与 visionOS 版一致。 */
object SyncMessages {
    const val RUNNING = "正在同步…"
    const val UP_TO_DATE = "已是最新"
    const val FAILED_TOAST = "同步未完成，可在设置中查看原因"
    const val SAVED = "配置已保存，点「同步」更新仓库。"
    const val DISCONNECTED = "已断开连接，仓库已保留在本机。"

    /** 设置页里的详细结果。 */
    fun status(r: SyncReport): String = buildString {
        append("已同步 · 下载 ${r.downloads} · 上传 ${r.uploads} · 删除 ${r.deletions}")
        if (r.conflicts > 0) append(" · 冲突副本 ${r.conflicts}")
        if (r.skipped > 0) append(" · 超限跳过 ${r.skipped}")
    }

    /** 提示条上的一句话：有冲突或跳过时给全量，什么都没变时说「已是最新」。 */
    fun toast(r: SyncReport): String = when {
        r.conflicts > 0 || r.skipped > 0 -> status(r)
        r.transfers == 0 -> UP_TO_DATE
        else -> status(r)
    }

    fun failure(reason: String?): String = "同步未完成 · " + (reason ?: "未知错误")
}

/**
 * 一次手动同步的结果，给界面用。
 * @property message 发起同步的窗口显示 3 秒的一句话
 * @property failed 是否失败（失败时 [message] 固定提示去设置里看原因）
 * @property detail 设置页「阿里云 OSS」里显示的详细结果（含失败原因）
 * @property report 成功时的计数
 */
data class SyncOutcome(val message: String, val failed: Boolean, val detail: String, val report: SyncReport?) {
    companion object {
        fun success(report: SyncReport) = SyncOutcome(SyncMessages.toast(report), false, SyncMessages.status(report), report)
        fun failure(reason: String?) = SyncOutcome(SyncMessages.FAILED_TOAST, true, SyncMessages.failure(reason), null)
    }
}

/**
 * 本地仓库与远端的三方合并。基线（同步记录）= 每个文件上次同步成功时的内容哈希与远端 ETag：
 *
 * - 只有一方变了：把变化带到另一方（含删除；本地删除进回收站）；
 * - 双方都改了且内容不同：远端版本落在原路径，本地版本另存为冲突副本并上传；
 * - 一方改、一方删：保留修改；
 * - 跳过隐藏路径（`.` 开头）、下划线路径与超过 100 MB 的文件。
 *
 * 阻塞式文件与网络 IO，调用方应放在 IO 线程。[flush] 在读每个本地文件前调用，把编辑器里未保存的内容先落盘；
 * [changed] 在同步改写或删除本地文件后调用，让已打开的笔记换上新内容。
 */
class VaultSync(
    private val files: VaultFiles,
    private val remote: SyncRemote,
    private val stateFile: String,
    private val flush: suspend () -> Unit = {},
    private val changed: suspend (String) -> Unit = {},
) {

    private class Baseline(val hash: String, val tag: String)

    private fun isSkillSyncPath(path: String): Boolean {
        if (!path.startsWith(SKILLS_PREFIX) || '\u0000' in path) return false
        val leaf = path.removePrefix(SKILLS_PREFIX)
        return leaf.isNotEmpty() &&
            '/' !in leaf &&
            !leaf.startsWith(".") &&
            !leaf.startsWith("_") &&
            leaf.endsWith(".md", ignoreCase = true)
    }

    private fun shouldDescend(dirPath: String): Boolean =
        dirPath == ".fuan" ||
            dirPath == ".fuan/skills" ||
            dirPath.split('/').all { it.isNotEmpty() && !it.startsWith(".") && !it.startsWith("_") && '\u0000' !in it }

    private fun included(path: String): Boolean =
        isSkillSyncPath(path) ||
            path.split('/').all { it.isNotEmpty() && !it.startsWith(".") && !it.startsWith("_") && '\u0000' !in it }

    /** 读不了的目录直接报错：把扫描不全当成「本地删了」会把删除传播到远端。 */
    private fun inventory(): List<String> {
        val paths = ArrayList<String>()
        fun walk(dir: File, prefix: String) {
            val children = dir.listFiles() ?: throw SyncException("无法读取仓库目录：${prefix.ifEmpty { "/" }}")
            for (child in children) {
                val path = prefix + child.name
                if (Files.isSymbolicLink(child.toPath())) {
                    if (child.isDirectory && shouldDescend(path) || child.isFile && included(path)) {
                        throw SyncException("仓库包含符号链接：$path")
                    }
                    continue
                }
                when {
                    child.isDirectory -> if (shouldDescend(path)) walk(child, "$path/")
                    child.isFile -> if (included(path)) paths += path
                }
            }
        }
        walk(files.root, "")
        return paths
    }

    private fun localData(path: String): ByteArray? {
        val f = files.file(path)
        if (!f.exists()) return null
        if (!f.isFile || f.length() > LIMIT) throw SyncException("本地文件大小或类型已变化：$path")
        return f.readBytes()
    }

    private fun readBaseline(): MutableMap<String, Baseline> {
        if (!files.exists(stateFile)) return HashMap()
        val map = runCatching { Json.parse(files.readText(stateFile)) as Map<*, *> }
            .getOrElse { throw SyncException("同步记录已损坏，请断开后重新连接。") }
        val out = HashMap<String, Baseline>()
        map.forEach { (k, v) ->
            val entry = v as? Map<*, *> ?: return@forEach
            val hash = entry["hash"] as? String ?: return@forEach
            val tag = entry["tag"] as? String ?: return@forEach
            out[k.toString()] = Baseline(hash, tag)
        }
        return out
    }

    private fun writeBaseline(baseline: Map<String, Baseline>) {
        val ordered = baseline.toSortedMap().mapValues { linkedMapOf("hash" to it.value.hash, "tag" to it.value.tag) }
        files.writeText(stateFile, Json.write(ordered))
    }

    /** 同一目录下找一个本地与远端都没有的冲突副本名：`笔记 (浮案 冲突 0123456789).md`。 */
    private fun conflictPath(path: String, hash: String, cloud: Map<String, RemoteObject>): String {
        val name = VaultPaths.fileName(path)
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        val base = "$stem (浮案 冲突 ${hash.take(10)})"
        var suffix = 0
        while (true) {
            val candidate = VaultPaths.join(VaultPaths.parent(path), base + (if (suffix == 0) "" else " $suffix") + ext)
            if (!files.exists(candidate) && candidate !in cloud) return candidate
            suffix++
        }
    }

    suspend fun run(): SyncReport {
        files.root.mkdirs()
        val cloud = remote.list()
        flush()
        val baseline = readBaseline()
        val paths = (inventory() + cloud.keys + baseline.keys).filter(::included).toSortedSet().toMutableList()

        // 在落地任何对象前检查整个命名空间：设备文件系统大小写不敏感，仅大小写不同的两个名字会互相覆盖
        val spelling = HashMap<String, String>()
        val filePaths = paths.toHashSet()
        for (path in paths) {
            val parts = path.split('/')
            var prefix = ""
            parts.forEachIndexed { i, part ->
                prefix = if (prefix.isEmpty()) part else "$prefix/$part"
                val other = spelling.put(prefix.lowercase(), prefix)
                if (other != null && other != prefix) throw SyncException("文件名仅大小写不同：$prefix")
                if (i + 1 < parts.size && prefix in filePaths) throw SyncException("文件和目录重名：$prefix")
            }
        }

        var downloads = 0; var uploads = 0; var deletions = 0; var conflicts = 0; var skipped = 0
        var dirty = false
        fun checkpoint() {
            if (!dirty) return
            writeBaseline(baseline)
            dirty = false
        }

        var cursor = 0
        try {
            while (cursor < paths.size) {
                val path = paths[cursor]
                cursor++
                yield() // 让出线程并响应取消
                flush()
                val obj = cloud[path]
                val localFile = files.file(path)
                val localSize = if (localFile.exists()) localFile.length() else 0L
                if ((obj?.size ?: 0L) > LIMIT || localSize > LIMIT) {
                    skipped++
                    continue
                }
                val bytes = localData(path)
                val hash = bytes?.let(Hashing::sha256Hex)
                val old = baseline[path]
                if (old?.hash == hash && old?.tag == obj?.tag) continue
                var next: Baseline? = null
                when {
                    // 本地删了、远端没动：删远端
                    obj != null && old != null && hash == null && old.tag == obj.tag -> {
                        remote.delete(path, obj)
                        deletions++
                    }
                    // 远端没动（或从未有过）、本地有内容
                    bytes != null && hash != null && (obj == null || (old != null && old.tag == obj.tag)) -> {
                        if (obj == null && old?.hash == hash) {
                            // 远端删了、本地没改：本地进回收站
                            files.trash(path)
                            changed(path)
                            deletions++
                        } else {
                            val uploaded = remote.put(path, bytes, localFile.lastModified(), obj)
                            next = Baseline(hash, uploaded.tag)
                            uploads++
                        }
                    }
                    obj != null -> {
                        val incoming = remote.get(path, obj)
                        val incomingHash = Hashing.sha256Hex(incoming)
                        flush()
                        if (!localData(path).contentEqualsNullable(bytes)) {
                            throw SyncException("同步期间本地文件发生变化，请再次同步。")
                        }
                        if (bytes != null && hash != null && hash != incomingHash && old?.hash != hash) {
                            if (old?.hash == incomingHash) {
                                // 远端只是换了 ETag、内容仍是基线：本地的修改直接上传
                                val uploaded = remote.put(path, bytes, localFile.lastModified(), obj)
                                baseline[path] = Baseline(hash, uploaded.tag)
                                dirty = true
                                uploads++
                                continue
                            }
                            val copy = conflictPath(path, hash, cloud)
                            files.write(copy, bytes)
                            paths += copy // 稍后作为新文件上传
                            conflicts++
                        }
                        if (hash != incomingHash) {
                            files.write(path, incoming)
                            changed(path)
                            downloads++
                        }
                        next = Baseline(incomingHash, obj.tag)
                    }
                    // 两边都删了：只清掉记录
                }
                if (next == null) baseline.remove(path) else baseline[path] = next
                dirty = true
                if (cursor % 64 == 0) checkpoint()
            }
        } catch (e: Throwable) {
            // 已完成的部分记下来，下次从这里继续，不会把已传过的文件当成冲突
            runCatching { checkpoint() }
            throw e
        }
        checkpoint()
        return SyncReport(downloads, uploads, deletions, conflicts, skipped)
    }

    private fun ByteArray?.contentEqualsNullable(other: ByteArray?): Boolean =
        if (this == null || other == null) this == null && other == null else contentEquals(other)

    companion object {
        const val LIMIT = 100_000_000L
        const val SKILLS_PREFIX = ".fuan/skills/"

        /** 同步记录按远端位置分文件，放在仓库的 `.fuan/` 下（不参与同步，随仓库走）。 */
        fun baselinePath(config: OssConfig): String = ".fuan/oss-baselines/${config.remoteId}.json"

        /** 换了远端位置时丢掉该位置的旧记录，按首次同步处理。 */
        fun resetBaseline(files: VaultFiles, config: OssConfig) {
            files.file(baselinePath(config)).delete()
        }
    }
}
