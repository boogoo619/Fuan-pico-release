package com.fuan.notes.data

import com.fuan.notes.core.json.Json
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID

/** 目录里的一个仓库。[location] 决定它在磁盘上的位置。 */
data class VaultEntry(val id: String, val name: String, val location: Location) {
    enum class Location(val key: String) {
        /** 最早的 `files/vault`，首次启动时拷入示例仓库的那一个。 */
        ORIGINAL("original"),
        /** 在「设置 → 仓库」中新建的仓库：`files/Vaults/<id>`。 */
        MANAGED("managed");

        companion object {
            fun of(key: String?): Location? = entries.firstOrNull { it.key == key }
        }
    }
}

/** 仓库列表与当前仓库。不可变；修改后整体替换，便于作为 Compose 状态观察。 */
data class VaultCatalog(
    val entries: List<VaultEntry>,
    val currentId: String,
    val pendingDeletions: List<VaultEntry> = emptyList(),
) {

    val current: VaultEntry get() = entries.first { it.id == currentId }

    fun entry(id: String): VaultEntry? = entries.firstOrNull { it.id == id }

    fun encode(): String = Json.write(
        linkedMapOf(
            "vaults" to entries.map(::encodeEntry),
            "selected" to currentId,
            "pendingDeletions" to pendingDeletions.map(::encodeEntry),
        )
    )

    companion object {
        const val ORIGINAL_ID = "original"

        private fun encodeEntry(entry: VaultEntry) = linkedMapOf(
            "id" to entry.id, "name" to entry.name, "location" to entry.location.key,
        )

        private fun decodeEntry(item: Any?): VaultEntry? {
            val fields = item as? Map<*, *> ?: return null
            val id = fields["id"] as? String ?: return null
            val name = fields["name"] as? String ?: return null
            val location = VaultEntry.Location.of(fields["location"] as? String) ?: return null
            return VaultEntry(id, name, location)
        }

        /** 解析失败、为空或当前 id 不在列表里都视为损坏，交给调用方报错，不静默重建（否则会丢掉用户新建的仓库）。 */
        fun decode(text: String): VaultCatalog {
            val root = runCatching { Json.parse(text) as Map<*, *> }.getOrNull() ?: error("仓库目录已损坏")
            val list = (root["vaults"] as? List<*>).orEmpty().mapNotNull(::decodeEntry)
            val pending = when (val field = root["pendingDeletions"]) {
                null -> emptyList()
                is List<*> -> field.map { decodeEntry(it) ?: error("仓库清理记录已损坏") }
                else -> error("仓库清理记录已损坏")
            }
            val selected = root["selected"] as? String
            if (list.isEmpty() || list.none { it.id == selected }) error("仓库目录已损坏")
            return VaultCatalog(list, selected!!, pending)
        }
    }
}

/**
 * 仓库目录的读写：`<base>/Vaults/catalog.json`，与原有的 `<base>/vault` 同级。
 * `base` 是应用的外部私有目录（不需要存储权限，开发期可 adb push）。纯 java.io，可在 JVM 上测试。
 */
class VaultCatalogStore(private val base: File) {

    private val catalogFile = File(base, "Vaults/catalog.json")

    fun root(entry: VaultEntry): File = when (entry.location) {
        VaultEntry.Location.ORIGINAL -> File(base, "vault")
        VaultEntry.Location.MANAGED -> File(base, "Vaults/${entry.id}")
    }

    /** 读取目录；还没有目录文件（首次启动或从单仓库版本升级）时返回 null，由调用方 [initialize]。 */
    fun load(): VaultCatalog? = if (catalogFile.exists()) VaultCatalog.decode(catalogFile.readText()) else null

    /** 以现有的 `vault` 为第一个仓库建目录，名字沿用 [VaultRepository.name] 的取法，由调用方传入。 */
    fun initialize(originalName: String): VaultCatalog {
        val first = VaultEntry(VaultCatalog.ORIGINAL_ID, originalName, VaultEntry.Location.ORIGINAL)
        return VaultCatalog(listOf(first), first.id).also(::save)
    }

    /** 将仓库列表和待清理记录一次替换，失败时保留原目录文件。 */
    fun save(catalog: VaultCatalog) {
        catalogFile.parentFile?.mkdirs()
        val tmp = File(catalogFile.parentFile, "catalog.json.tmp")
        try {
            tmp.outputStream().use { output ->
                output.write(catalog.encode().toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            Files.move(tmp.toPath(), catalogFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: IOException) {
            throw IOException("无法保存仓库目录。", e)
        } finally {
            tmp.delete()
        }
    }

    /** 新建空仓库并设为当前。名字去空白、不能为空、不能与已有仓库重名（忽略大小写）。 */
    fun create(catalog: VaultCatalog, name: String): VaultCatalog {
        val title = name.trim()
        require(title.isNotEmpty()) { "请输入仓库名称。" }
        require(catalog.entries.none { it.name.equals(title, ignoreCase = true) }) { "已有同名仓库。" }
        val entry = VaultEntry(UUID.randomUUID().toString(), title, VaultEntry.Location.MANAGED)
        check(root(entry).mkdirs() || root(entry).isDirectory) { "无法创建仓库目录。" }
        return catalog.copy(entries = catalog.entries + entry, currentId = entry.id).also(::save)
    }

    fun select(catalog: VaultCatalog, id: String): VaultCatalog {
        require(catalog.entry(id) != null) { "找不到该仓库。" }
        return catalog.copy(currentId = id).also(::save)
    }

    /** 先更新目录。文件与凭据由 [cleanPendingDeletions] 清理，可在重启后重试。 */
    fun delete(catalog: VaultCatalog, id: String): VaultCatalog {
        require(catalog.entries.size > 1) { "至少保留一个仓库。" }
        require(catalog.currentId != id) { "请先切换到另一个仓库。" }
        val target = requireNotNull(catalog.entry(id)) { "找不到该仓库。" }
        check(load() == catalog) { "仓库列表已变化，请重试。" }
        val remaining = catalog.entries.filterNot { it.id == id }
        requireDeletableRoot(target, remaining)
        return catalog.copy(entries = remaining, pendingDeletions = catalog.pendingDeletions + target).also(::save)
    }

    fun cleanPendingDeletions(
        catalog: VaultCatalog,
        clearCredentials: (String) -> Unit,
        onFailure: (Exception) -> Unit,
    ): VaultCatalog {
        if (catalog.pendingDeletions.isEmpty()) return catalog
        check(load() == catalog) { "仓库列表已变化，请重试。" }
        val stillPending = catalog.pendingDeletions.filter { entry ->
            try {
                requireDeletableRoot(entry, catalog.entries)
                deleteRoot(root(entry).toPath())
                clearCredentials(entry.id)
                false
            } catch (e: Exception) {
                onFailure(e)
                true
            }
        }
        if (stillPending == catalog.pendingDeletions) return catalog
        return catalog.copy(pendingDeletions = stillPending).also(::save)
    }

    private fun requireDeletableRoot(entry: VaultEntry, remaining: List<VaultEntry>) {
        val validId = when (entry.location) {
            VaultEntry.Location.ORIGINAL -> entry.id == VaultCatalog.ORIGINAL_ID
            VaultEntry.Location.MANAGED -> runCatching { UUID.fromString(entry.id).toString() == entry.id }.getOrDefault(false)
        }
        check(validId) { "仓库目录无效。" }
        check(remaining.none { it.id.equals(entry.id, ignoreCase = true) || root(it).canonicalFile == root(entry).canonicalFile }) {
            "该目录仍有仓库正在使用。"
        }
        val parent = checkNotNull(root(entry).parentFile) { "仓库的上级目录无效。" }
        check(!Files.isSymbolicLink(parent.toPath())) { "仓库的上级目录无效。" }
    }

    /** 逐个删除，符号链接只删除链接本身。已清理的路径允许重试。 */
    private fun deleteRoot(root: Path) {
        if (Files.notExists(root, LinkOption.NOFOLLOW_LINKS)) return
        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.delete(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                if (exc != null) throw exc
                Files.delete(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }
}
