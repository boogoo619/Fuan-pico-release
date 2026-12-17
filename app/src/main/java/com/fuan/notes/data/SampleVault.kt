package com.fuan.notes.data

import com.fuan.notes.core.json.Json
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 内置示例仓库的拷入与刷新（规则同 visionOS FuanCore `SampleVault`，
 * 规格见 star-map.md「示例仓库随应用更新」）。纯 java.io，JVM 单测可跑。
 *
 * - 仓库目录为空：拷入内置示例仓库，在 `.fuan/` 留标记 `sample-vault` 和清单 `sample-vault.json`（每个文件的 SHA-256 + 整体版本）。
 * - 没有标记：是用户自己的仓库，**一律不动**。
 * - 有标记、版本与内置的一样：不动。
 * - 有标记、版本变了（应用更新带来了新版示例仓库）：刷新——
 *   - 新版里有、仓库里没有的文件：拷入；但旧清单里有、仓库里没有（用户删掉的）且这一版没改的，不再拷回。
 *   - 新版里有、仓库里内容不同的文件：**这一版改了它**（或没有旧清单，分不清）就换成新版，原文件先备份到 `.fuan/sample-backup/<时间>/`；
 *     这一版没改它（与旧清单一致）就是用户改的，保留用户的版本。
 *   - 旧清单里有、新版里没有的文件：仓库里的与旧清单一致（用户没动过）就删掉；用户改过就保留。
 *   - 用户自己新建的文件（两版清单里都没有）：保留。
 *   - 删掉星图布局缓存 `.fuan/starmap.json`：旧笔记的位置是按旧时间算的，整库重新排布。
 *   - PICO 早期版本只留标记、没有清单：当作「分不清」，所有内容不同的文件换成新版（先备份）。
 */
object SampleVault {
    const val MARKER = ".fuan/sample-vault"
    const val MANIFEST = ".fuan/sample-vault.json"
    const val BACKUP_DIR = ".fuan/sample-backup"
    const val LAYOUT_CACHE = ".fuan/starmap.json"
    const val WELCOME_PENDING = ".fuan/welcome-pending"
    const val WELCOME_NOTE = "欢迎使用 浮案.md"

    /** 内置的示例仓库（Android 上是 assets，测试里是一个目录）。路径是仓库相对路径，不含隐藏文件。 */
    interface Bundled {
        fun files(): List<String>
        fun bytes(path: String): ByteArray
    }

    class DirBundled(private val root: File) : Bundled {
        override fun files(): List<String> = root.walkTopDown()
            .onEnter { it == root || !it.name.startsWith(".") }
            .filter { it.isFile && !it.name.startsWith(".") }
            .map { it.relativeTo(root).invariantSeparatorsPath }.sorted().toList()
        override fun bytes(path: String): ByteArray = File(root, path).readBytes()
    }

    data class Manifest(val version: String, val files: Map<String, String>) {
        companion object {
            /** 所有文件路径与哈希一起算出的版本（同 visionOS：路径 \0 哈希 \n，按路径排序）。 */
            fun of(files: Map<String, String>): Manifest {
                val md = MessageDigest.getInstance("SHA-256")
                for (path in files.keys.sorted()) {
                    md.update(path.toByteArray()); md.update(0)
                    md.update(files.getValue(path).toByteArray()); md.update(10)
                }
                return Manifest(hex(md.digest()), files)
            }

            fun decode(text: String): Manifest? = runCatching {
                val root = Json.parse(text) as Map<*, *>
                val files = (root["files"] as Map<*, *>).entries.associate { (k, v) -> k as String to v as String }
                Manifest(root["version"] as String, files)
            }.getOrNull()
        }

        fun encode(): String = Json.write(linkedMapOf("files" to files.toSortedMap(), "version" to version))
    }

    sealed interface Outcome {
        data object Seeded : Outcome
        data object NotSample : Outcome
        data object UpToDate : Outcome
        data class Refreshed(val updated: Int, val added: Int, val removed: Int, val kept: Int, val backup: String?) : Outcome
    }

    fun manifest(bundled: Bundled): Manifest = Manifest.of(bundled.files().associateWith { hex(sha(bundled.bytes(it))) })

    /** 启动时调用：按上面的规则拷入 / 刷新示例仓库。`now` 给备份目录命名。 */
    fun prepare(root: File, bundled: Bundled, now: Date = Date()): Outcome {
        val visible = root.listFiles()?.filterNot { it.name.startsWith(".") }.orEmpty()
        val current = manifest(bundled)
        if (visible.isEmpty()) {
            root.mkdirs()
            for (path in current.files.keys) install(root, bundled, path)
            writeMarker(root, current)
            if (WELCOME_NOTE in current.files) {
                File(root, WELCOME_PENDING).writeText("1\n")
            }
            return Outcome.Seeded
        }
        if (!File(root, MARKER).exists()) return Outcome.NotSample
        val manifestFile = File(root, MANIFEST)
        val old = if (manifestFile.exists()) Manifest.decode(manifestFile.readText()) else null
        if (old?.version == current.version) return Outcome.UpToDate

        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now)
        val backupRoot = "$BACKUP_DIR/$stamp"
        var backedUp = false
        fun backup(path: String) {
            val dest = File(root, "$backupRoot/$path")
            dest.parentFile?.mkdirs()
            runCatching { File(root, path).copyTo(dest, overwrite = true) }.onSuccess { backedUp = true }
        }

        var updated = 0; var added = 0; var removed = 0; var kept = 0
        for (path in current.files.keys.sorted()) {
            val new = current.files.getValue(path)
            val before = old?.files?.get(path)
            val file = File(root, path)
            if (!file.exists()) {
                // 仓库里没有：用户删掉的（旧清单里有、这一版没改）不拷回
                if (before != null && before == new) continue
                install(root, bundled, path); added++
                continue
            }
            val mine = hex(sha(file.readBytes()))
            if (mine == new) continue
            if (before != null && before == new) { kept++; continue } // 这一版没改它，内容不同 = 用户改的：保留
            backup(path)
            install(root, bundled, path); updated++
        }
        for ((path, before) in old?.files.orEmpty()) {
            if (current.files.containsKey(path)) continue
            val file = File(root, path)
            if (!file.exists()) continue
            if (hex(sha(file.readBytes())) == before) { file.delete(); removed++ } else kept++
        }
        File(root, LAYOUT_CACHE).delete()
        writeMarker(root, current)
        return Outcome.Refreshed(updated, added, removed, kept, if (backedUp) backupRoot else null)
    }

    private fun install(root: File, bundled: Bundled, path: String) {
        val dest = File(root, path)
        dest.parentFile?.mkdirs()
        dest.writeBytes(bundled.bytes(path))
    }

    private fun writeMarker(root: File, m: Manifest) {
        File(root, ".fuan").mkdirs()
        File(root, MARKER).writeText("由 浮案 拷入的内置示例仓库，版本 ${m.version.take(12)}\n")
        File(root, MANIFEST).writeText(m.encode())
    }

    private fun sha(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)
    private fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }
}
