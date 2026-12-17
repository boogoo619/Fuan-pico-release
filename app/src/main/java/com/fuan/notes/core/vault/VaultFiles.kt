package com.fuan.notes.core.vault

import com.fuan.notes.core.json.Json
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes

/**
 * 读进来的笔记文本：编辑器内部统一用 `\n`，保存时还原原文件的换行与 BOM，
 * 保证不改写未编辑的文本。
 */
data class LoadedText(val text: String, val crlf: Boolean, val bom: Boolean) {
    fun encode(edited: String): ByteArray {
        val body = if (crlf) edited.replace("\n", "\r\n") else edited
        val bytes = body.toByteArray(Charsets.UTF_8)
        return if (bom) BOM + bytes else bytes
    }

    companion object {
        private val BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

        fun decode(bytes: ByteArray): LoadedText {
            val bom = bytes.size >= 3 && bytes[0] == BOM[0] && bytes[1] == BOM[1] && bytes[2] == BOM[2]
            val raw = String(bytes, if (bom) 3 else 0, bytes.size - if (bom) 3 else 0, Charsets.UTF_8)
            val crlf = raw.contains("\r\n")
            return LoadedText(if (crlf) raw.replace("\r\n", "\n") else raw, crlf, bom)
        }
    }
}

/** 删除进回收站后的凭据，用于「撤销」。 */
data class TrashEntry(val originalPath: String, val trashedFile: File)

/**
 * 仓库的文件读写，基于 java.io，不依赖 Android（可在 JVM 上测试）。
 *
 * - 写入采用写临时文件再原子替换，临时文件放在 `.fuan/tmp/`，不在用户目录留下杂物；
 * - 删除先移入 `.fuan/trash/`，以便撤销；
 * - 应用私有数据只写在 `.fuan/`。
 */
class VaultFiles(val root: File) {

    val fuanDir: File get() = File(root, ".fuan")
    private val tmpDir: File get() = File(fuanDir, "tmp")
    private val trashDir: File get() = File(fuanDir, "trash")

    fun file(path: String): File = if (path.isEmpty()) root else File(root, path)

    /** 递归列出仓库文件，跳过以 `.` 开头的文件与文件夹（`.fuan/`、`.obsidian/` 等）。 */
    fun scan(): Pair<List<VaultFile>, List<String>> {
        val files = mutableListOf<VaultFile>()
        val folders = mutableListOf<String>()
        fun walk(dir: File, rel: String) {
            dir.listFiles()?.forEach { f ->
                if (f.name.startsWith(".")) return@forEach
                val path = VaultPaths.join(rel, f.name)
                if (f.isDirectory) {
                    folders += path
                    walk(f, path)
                } else {
                    files += describe(path, f)
                }
            }
        }
        walk(root, "")
        return files to folders
    }

    fun describe(path: String): VaultFile = describe(path, file(path))

    /** 时间先取文件系统；笔记 frontmatter 里有演示时间键（[NoteTimeKeys]）时分别覆盖。 */
    private fun describe(path: String, f: File): VaultFile {
        var created = runCatching {
            Files.readAttributes(f.toPath(), BasicFileAttributes::class.java).creationTime().toMillis()
        }.getOrDefault(f.lastModified())
        var modified = f.lastModified()
        if (path.endsWith(".md")) {
            val demo = NoteTimeKeys.read(readHead(f))
            demo.created?.let { created = it }
            demo.modified?.let { modified = it }
        }
        return VaultFile(path, FileKind.of(path), modified, created)
    }

    /** 只读开头 [NoteTimeKeys.HEAD_BYTES] 字节，不读整篇。 */
    private fun readHead(f: File): ByteArray = runCatching {
        f.inputStream().use { s ->
            val buf = ByteArray(NoteTimeKeys.HEAD_BYTES)
            var n = 0
            while (n < buf.size) {
                val r = s.read(buf, n, buf.size - n)
                if (r < 0) break
                n += r
            }
            buf.copyOf(n)
        }
    }.getOrDefault(ByteArray(0))

    fun read(path: String): LoadedText = LoadedText.decode(file(path).readBytes())

    fun readText(path: String): String = read(path).text

    /** 原子写入：先写 `.fuan/tmp/`，fsync，再替换目标文件。 */
    fun write(path: String, bytes: ByteArray) {
        val target = file(path)
        target.parentFile?.mkdirs()
        tmpDir.mkdirs()
        val tmp = File.createTempFile("save-", ".tmp", tmpDir)
        try {
            tmp.outputStream().use { out ->
                out.write(bytes)
                out.fd.sync()
            }
            try {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (e: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            tmp.delete()
        }
    }

    fun writeText(path: String, text: String) = write(path, text.toByteArray(Charsets.UTF_8))

    fun exists(path: String): Boolean = file(path).exists()

    /** 在文件夹中找一个不冲突的名字：`未命名.md`、`未命名 1.md`、`未命名 2.md`…… */
    fun uniquePath(folder: String, baseName: String, extension: String?): String {
        val ext = extension?.let { ".$it" } ?: ""
        var candidate = VaultPaths.join(folder, "$baseName$ext")
        var n = 1
        while (exists(candidate)) {
            candidate = VaultPaths.join(folder, "$baseName $n$ext")
            n++
        }
        return candidate
    }

    fun createNote(folder: String, baseName: String = "未命名", content: String = ""): String {
        val path = uniquePath(folder, baseName, "md")
        writeText(path, content)
        return path
    }

    fun createCanvas(folder: String, baseName: String = "未命名画布"): String {
        val path = uniquePath(folder, baseName, "canvas")
        writeText(path, "{\n\t\"nodes\":[],\n\t\"edges\":[]\n}\n")
        return path
    }

    fun createFolder(parent: String, baseName: String = "新建文件夹"): String {
        val path = uniquePath(parent, baseName, null)
        check(file(path).mkdirs()) { "无法创建文件夹：$path" }
        return path
    }

    /** 重命名（同一文件夹内）。返回新路径；目标已存在时抛出异常，不覆盖。 */
    fun rename(path: String, newName: String): String {
        val newPath = VaultPaths.join(VaultPaths.parent(path), newName)
        if (newPath == path) return path
        val target = file(newPath)
        // 只改大小写时，大小写不敏感的文件系统上 target.exists() 会为真，需要放行
        if (target.exists() && !newPath.equals(path, ignoreCase = true)) error("已存在同名文件：$newName")
        Files.move(file(path).toPath(), target.toPath())
        return newPath
    }

    fun trash(path: String): TrashEntry {
        val cleanPath = VaultPaths.normalize(path)
        require(cleanPath.isNotEmpty()) { "无效路径：$path" }
        val src = file(cleanPath)
        require(src.exists()) { "文件不存在：$cleanPath" }
        val isDir = src.isDirectory
        val now = System.currentTimeMillis()
        val slot = allocateTrashSlot(now)
        val dest = File(slot, cleanPath)
        dest.parentFile?.mkdirs()
        Files.move(src.toPath(), dest.toPath())
        val meta = Json.write(
            linkedMapOf(
                "path" to cleanPath,
                "isDir" to isDir,
                "deletedAt" to now,
            )
        )
        File(slot, TRASH_META_FILE).writeText(meta, Charsets.UTF_8)
        return TrashEntry(cleanPath, dest)
    }

    /**
     * 复原回收站条目到原位置；当原路径已有同名项时：
     * - [renameOnConflict] 为 false 时抛出 [TrashRestoreConflictException]；
     * - 为 true 时自动改名（如 `名称 (已复原).md`）保留两者。
     * 返回实际复原到的仓库相对路径。
     */
    fun restore(entry: TrashEntry, renameOnConflict: Boolean = false): String {
        if (!entry.trashedFile.exists()) error("该项目已不在回收站")
        val isDir = entry.trashedFile.isDirectory
        val targetPath = if (file(entry.originalPath).exists()) {
            if (!renameOnConflict) throw TrashRestoreConflictException(entry.originalPath)
            resolveConflictPath(entry.originalPath, isDir) { file(it).exists() }
        } else {
            entry.originalPath
        }
        val target = file(targetPath)
        target.parentFile?.mkdirs()
        Files.move(entry.trashedFile.toPath(), target.toPath())
        cleanupEmptyTrashParents(entry.trashedFile.parentFile)
        return targetPath
    }

    /** 扫描 `.fuan/trash/`，按删除时间倒序返回全部已删除项目（兼容早先无 `.meta.json` 的槽位）。 */
    fun listTrash(): List<TrashItem> {
        if (!trashDir.isDirectory) return emptyList()
        val slots = trashDir.listFiles()?.filter { it.isDirectory }.orEmpty()
        val items = mutableListOf<TrashItem>()
        for (slot in slots) {
            val metaFile = File(slot, TRASH_META_FILE)
            if (metaFile.isFile) {
                val parsed = parseTrashMeta(metaFile)
                if (parsed != null) {
                    val trashed = File(slot, parsed.path)
                    if (trashed.exists() && isInsideDir(slot, trashed)) {
                        items += buildTrashItem(
                            id = slot.name,
                            originalPath = parsed.path,
                            isDirectory = parsed.isDir || trashed.isDirectory,
                            deletedAtMillis = parsed.deletedAt,
                            trashedFile = trashed,
                            slotDir = slot,
                        )
                    } else if (!hasUserEntries(slot)) {
                        slot.deleteRecursively()
                    }
                    continue
                }
            }
            // 向后兼容：旧版本只保存了 `slot/<原相对路径>` 而无 `.meta.json`
            val fallbackTime = slot.name.substringBefore('-').toLongOrNull() ?: slot.lastModified()
            val legacyTargets = collectLegacyTrashTargets(slot)
            if (legacyTargets.isEmpty()) {
                if (!hasUserEntries(slot)) slot.deleteRecursively()
            } else {
                legacyTargets.forEach { target ->
                    val rel = target.relativeTo(slot).invariantSeparatorsPath
                    if (rel.isNotEmpty()) {
                        items += buildTrashItem(
                            id = "${slot.name}:$rel",
                            originalPath = rel,
                            isDirectory = target.isDirectory,
                            deletedAtMillis = fallbackTime,
                            trashedFile = target,
                            slotDir = slot,
                        )
                    }
                }
            }
        }
        return items.sortedWith(compareByDescending<TrashItem> { it.deletedAtMillis }.thenByDescending { it.id })
    }

    fun trashCount(): Int = listTrash().size

    /** 彻底删除单个回收站项目。 */
    fun deleteTrashItem(item: TrashItem) {
        if (!isInsideDir(trashDir, item.slotDir)) error("非法回收站路径")
        val metaFile = File(item.slotDir, TRASH_META_FILE)
        if (metaFile.isFile) {
            item.slotDir.deleteRecursively()
            return
        }
        if (isInsideDir(item.slotDir, item.trashedFile) && item.trashedFile.exists()) {
            item.trashedFile.deleteRecursively()
        }
        cleanupEmptyTrashParents(item.trashedFile.parentFile)
    }

    /** 清空当前仓库回收站，返回本次删除的项目数。 */
    fun emptyTrash(): Int {
        if (!trashDir.isDirectory) return 0
        val count = listTrash().size
        trashDir.listFiles()?.forEach { child ->
            if (isInsideDir(trashDir, child)) child.deleteRecursively()
        }
        return count
    }

    private fun allocateTrashSlot(timestamp: Long): File {
        trashDir.mkdirs()
        var candidate = File(trashDir, timestamp.toString())
        var seq = 1
        while (candidate.exists()) {
            candidate = File(trashDir, "$timestamp-$seq")
            seq++
        }
        candidate.mkdirs()
        return candidate
    }

    private data class TrashMeta(val path: String, val isDir: Boolean, val deletedAt: Long)

    private fun parseTrashMeta(metaFile: File): TrashMeta? {
        val obj = runCatching { Json.parse(metaFile.readText(Charsets.UTF_8)) as? Map<*, *> }.getOrNull() ?: return null
        val rawPath = obj["path"] as? String ?: return null
        val clean = VaultPaths.normalize(rawPath)
        if (clean.isEmpty()) return null
        val isDir = obj["isDir"] as? Boolean ?: false
        val deletedAt = (obj["deletedAt"] as? Number)?.toLong() ?: metaFile.lastModified()
        return TrashMeta(clean, isDir, deletedAt)
    }

    private fun buildTrashItem(
        id: String,
        originalPath: String,
        isDirectory: Boolean,
        deletedAtMillis: Long,
        trashedFile: File,
        slotDir: File,
    ): TrashItem {
        val childCount = if (isDirectory) {
            trashedFile.walkTopDown()
                .onEnter { dir -> dir == trashedFile || !dir.name.startsWith(".") }
                .count { it != trashedFile && !it.name.startsWith(".") }
        } else {
            0
        }
        val sizeBytes = if (isDirectory) 0L else trashedFile.length()
        return TrashItem(
            id = id,
            originalPath = originalPath,
            isDirectory = isDirectory,
            kind = if (isDirectory) null else FileKind.of(originalPath),
            deletedAtMillis = deletedAtMillis,
            trashedFile = trashedFile,
            slotDir = slotDir,
            childCount = childCount,
            sizeBytes = sizeBytes,
        )
    }

    private fun collectLegacyTrashTargets(slot: File): List<File> {
        val result = mutableListOf<File>()
        fun walk(dir: File) {
            val children = dir.listFiles()?.filter { !it.name.startsWith(".") }.orEmpty()
            if (children.isEmpty()) {
                if (dir != slot) result += dir
                return
            }
            for (child in children) {
                if (child.isDirectory) walk(child) else result += child
            }
        }
        walk(slot)
        return result
    }

    private fun cleanupEmptyTrashParents(startDir: File?) {
        var dir = startDir
        while (dir != null && isInsideDir(trashDir, dir)) {
            if (dir.parentFile?.canonicalFile == trashDir.canonicalFile) {
                if (!hasUserEntries(dir)) dir.deleteRecursively()
                break
            }
            if (hasUserEntries(dir)) break
            val parent = dir.parentFile
            dir.deleteRecursively()
            dir = parent
        }
    }

    private fun hasUserEntries(dir: File): Boolean =
        dir.listFiles()?.any { !it.name.startsWith(".") } == true

    private fun isInsideDir(parent: File, child: File): Boolean {
        val p = runCatching { parent.canonicalFile.path }.getOrNull() ?: return false
        val c = runCatching { child.canonicalFile.path }.getOrNull() ?: return false
        return c.startsWith(p + File.separator)
    }
}
