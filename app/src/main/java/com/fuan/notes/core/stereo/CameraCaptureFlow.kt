package com.fuan.notes.core.stereo

import com.fuan.notes.core.vault.VaultPaths

/**
 * 发起拍照的入口上下文类型：决定退出取景场回窗后的接入流转。
 */
enum class CaptureEntryKind {
    NOTE_EDIT,
    CANVAS,
    START_PAGE,
    SIDEBAR,
}

data class CaptureOrigin(
    val windowToken: Any,
    val entryKind: CaptureEntryKind,
    val targetPath: String? = null,
    val folderPath: String = "",
)

data class CaptureCompletionEvent(
    val origin: CaptureOrigin,
    val savedPaths: List<String>,
)

enum class CaptureDeliveryBehavior {
    AUTO_INSERT_EDIT,
    AUTO_ADD_CANVAS,
    ASK_CREATE_NOTE,
}

/** 按入口类型决定回窗后的接入策略。 */
fun deliveryBehaviorFor(kind: CaptureEntryKind): CaptureDeliveryBehavior = when (kind) {
    CaptureEntryKind.NOTE_EDIT -> CaptureDeliveryBehavior.AUTO_INSERT_EDIT
    CaptureEntryKind.CANVAS -> CaptureDeliveryBehavior.AUTO_ADD_CANVAS
    CaptureEntryKind.START_PAGE, CaptureEntryKind.SIDEBAR -> CaptureDeliveryBehavior.ASK_CREATE_NOTE
}

private fun formatPhotoEmbeds(vaultPaths: List<String>): String =
    vaultPaths.asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .joinToString("\n") { "![[${VaultPaths.fileName(it)}]]" }

/**
 * 生成起始页或侧栏新建菜单拍摄后新建笔记的正文；[title] 非空时附加一级标题。
 */
fun formatNewPhotoNoteMarkdown(vaultPaths: List<String>, title: String? = null): String {
    val embeds = formatPhotoEmbeds(vaultPaths)
    val cleanTitle = title?.trim().orEmpty()
    return when {
        cleanTitle.isNotEmpty() && embeds.isNotEmpty() -> "# $cleanTitle\n\n$embeds"
        cleanTitle.isNotEmpty() -> "# $cleanTitle"
        else -> embeds
    }
}

private val ILLEGAL_NOTE_NAME_CHARS = Regex("[\\\\/:*?\"<>|#^\\[\\]]")

/** 生成带时间戳的默认照片笔记基础名称（替换文件名非法字符，确保通过 `VaultPaths.validateName`）。 */
fun suggestedPhotoNoteBaseName(timestampLabel: String): String {
    val safeLabel = timestampLabel.trim()
        .replace(':', '-')
        .replace('/', '-')
        .replace(ILLEGAL_NOTE_NAME_CHARS, "")
        .trim()
    return if (safeLabel.isEmpty()) "拍照" else "拍照 $safeLabel"
}
