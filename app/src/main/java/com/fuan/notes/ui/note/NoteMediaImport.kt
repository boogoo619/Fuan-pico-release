package com.fuan.notes.ui.note

import android.content.Context
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.ui.canvas.CanvasImport
import com.fuan.notes.ui.canvas.PickerKind
import com.fuan.notes.ui.canvas.PickerWindow
import com.fuan.notes.ui.page.PageState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 笔记从系统相册 / 文件选择器导入图片：
 * - 复用独立悬浮任务窗口 [PickerWindow] 避免撑满主笔记窗；
 * - 复用 [CanvasImport.copyToVault] 拷贝到当前仓库 `附件/` 并自动去重命名与刷新索引；
 * - 批量选图合并为一次 `ctrl.insert(...)`，记为一步撤销，并在插入后归还编辑器焦点。
 */
object NoteMediaImport {

    /** 将导入仓库的图片路径拼成笔记 Markdown 嵌入文本，多张换行分隔；空列表返回空串。 */
    fun formatMarkdown(vaultPaths: List<String>): String =
        vaultPaths.filter { it.isNotBlank() }.joinToString("\n") { "![[${VaultPaths.fileName(it)}]]" }

    fun importImages(
        context: Context,
        scope: CoroutineScope,
        page: PageState,
        ctrl: EditorController,
        kind: PickerKind,
    ) {
        runCatching {
            PickerWindow.open(context, kind) { uris ->
                scope.launch {
                    val imported = mutableListOf<String>()
                    var failed = 0
                    for (uri in uris) {
                        runCatching { CanvasImport.copyToVault(context, page.repo, uri) }
                            .onSuccess { imported += it }
                            .onFailure { failed++ }
                    }
                    if (imported.isNotEmpty()) {
                        ctrl.insert(formatMarkdown(imported))
                        ctrl.requestEditorFocus()
                    }
                    if (failed > 0) {
                        val source = if (kind == PickerKind.PHOTOS) "相册" else "文件"
                        val message = if (imported.isEmpty()) {
                            "从${source}导入图片失败"
                        } else {
                            "已导入 ${imported.size} 张图片，$failed 张失败"
                        }
                        page.notify(message, null, null)
                    }
                }
            }
        }.onFailure {
            val source = if (kind == PickerKind.PHOTOS) "相册" else "文件选择器"
            page.notify("无法打开$source", null, null)
        }
    }
}
