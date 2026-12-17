package com.fuan.notes.core.stereo

import com.fuan.notes.core.canvas.CanvasDoc
import com.fuan.notes.core.canvas.CanvasItemKind
import com.fuan.notes.core.markdown.MarkdownScanner
import com.fuan.notes.core.vault.FileKind
import com.fuan.notes.core.vault.VaultIndex
import com.fuan.notes.core.vault.VaultPaths

/**
 * 多图看图翻页列表提取器（纯 JVM，无 Android 依赖）：
 * - 笔记内所有嵌入图片（保持文中出现顺序，去重）；
 * - 无限画布内所有有效的图片节点（保持画布节点顺序，去重）；
 * - 资源库侧栏同目录图片（按自然序排序）。
 */
object PhotoPlaylistExtractor {

    fun fromNote(text: String, notePath: String, index: VaultIndex): List<String> {
        val parsed = MarkdownScanner.scan(text)
        if (parsed.wikiLinks.isEmpty() && parsed.mdLinks.isEmpty()) return emptyList()

        data class Candidate(val start: Int, val resolvedPath: String)

        val candidates = ArrayList<Candidate>()
        for (link in parsed.wikiLinks) {
            if (!link.embed || link.target.isEmpty()) continue
            val resolved = index.resolve(link.target, notePath)
                ?: index.resolve(VaultPaths.urlDecode(link.target), notePath)
                ?: continue
            if (FileKind.of(resolved) == FileKind.IMAGE) {
                candidates += Candidate(link.start, resolved)
            }
        }
        for (link in parsed.mdLinks) {
            if (!link.embed || link.isExternal || link.url.isEmpty()) continue
            val rawTarget = link.url.substringBefore('#')
            val decoded = VaultPaths.urlDecode(rawTarget)
            val resolved = index.resolve(decoded, notePath)
                ?: index.resolve(rawTarget, notePath)
                ?: continue
            if (FileKind.of(resolved) == FileKind.IMAGE) {
                candidates += Candidate(link.start, resolved)
            }
        }

        if (candidates.isEmpty()) return emptyList()
        candidates.sortBy { it.start }
        return candidates.map { it.resolvedPath }.distinct()
    }

    fun fromCanvas(doc: CanvasDoc, index: VaultIndex): List<String> =
        doc.nodes.asSequence()
            .filter { it.kind == CanvasItemKind.IMAGE }
            .mapNotNull { it.file }
            .filter { it in index.files }
            .distinct()
            .toList()

    fun fromVaultFolder(targetPath: String, index: VaultIndex): List<String> {
        val folder = VaultPaths.parent(VaultPaths.normalize(targetPath).ifEmpty { targetPath })
        return index.files.values.asSequence()
            .filter { it.kind == FileKind.IMAGE && VaultPaths.parent(it.path) == folder }
            .map { it.path }
            .sortedWith(compareBy<String>(VaultPaths::naturalKey).thenBy { it })
            .toList()
    }

    fun resolveInitialIndex(path: String, playlist: List<String>): Pair<List<String>, Int> {
        val normalizedTarget = VaultPaths.normalize(path).ifEmpty { path }
        val deduped = LinkedHashSet<String>()
        for (item in playlist) {
            val normalized = VaultPaths.normalize(item).ifEmpty { item }
            if (normalized.isNotEmpty()) {
                deduped += normalized
            }
        }
        if (normalizedTarget.isNotEmpty() && normalizedTarget !in deduped) {
            deduped += normalizedTarget
        }
        val list = deduped.toList()
        val index = if (normalizedTarget.isNotEmpty()) list.indexOf(normalizedTarget).coerceAtLeast(0) else 0
        return list to index
    }
}
