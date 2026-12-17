package com.fuan.notes.core.vault

/**
 * 笔记里点了不存在的链接时，能不能按「新建同名笔记」处理（canvas-ai.md「平台差异」：点不存在的 `[[x.canvas]]`；
 * 同 visionOS `NoteLinkTarget`）。
 *
 * 链接目标带非 `.md` 的扩展名（如 `[[x.canvas]]`、`[[a.png]]`）又找不到文件时，那是别的文件的链接写错了，
 * 不该新建一篇「x.canvas.md」；不带扩展名（或带 `.md`）才按「目标不存在」新建。
 */
object NoteLinkTarget {
    fun canCreateNote(target: String): Boolean {
        val ext = VaultPaths.extension(target).lowercase()
        return ext.isEmpty() || ext == "md"
    }

    /** 新建同名笔记时的文件名：去掉 `.md`，其余（含别的扩展名）原样保留给 [VaultPaths.validateName] 判断。 */
    fun baseName(target: String): String = VaultPaths.fileName(target).replace(".md", "")
}
