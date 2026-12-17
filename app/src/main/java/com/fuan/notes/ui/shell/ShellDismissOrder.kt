package com.fuan.notes.ui.shell

/**
 * 主窗口分层关闭优先级目标（按由外到内、由临时浮层到持久化界面的顺序排列）。
 * 同时被物理键盘 `Esc` 与手柄 `B / Y`（`SpatialBackHandler`）共用，确保两模态回退栈完全一致。
 */
internal enum class ShellDismissTarget {
    COMMAND_OR_PHOTO_INTENT,
    POST_CAPTURE_SHEET,
    PHOTO_AI_PANEL,
    PHOTO_LIGHTBOX,
    MODEL_PREVIEW,
    SHELL_OR_PAGE_DIALOG,
    TOOLBAR_PANEL,
    SIDEBAR_SEARCH,
    NOTE_AI_DIFF,
    NOTE_EDITING,
    CANVAS_SUBSTATE,
    RIGHT_AI_PANEL,
    NONE,
}

internal data class ShellDismissSnapshot(
    val hasCommandOrPhotoIntentBar: Boolean,
    val hasPostCaptureSheet: Boolean,
    val photoAiOpen: Boolean,
    val photoLightboxOpen: Boolean,
    val modelPreviewOpen: Boolean,
    val hasShellOrPageDialog: Boolean,
    val hasToolbarPanelOrMenu: Boolean,
    val sidebarSearching: Boolean,
    val hasNoteAiPendingDiff: Boolean,
    val noteEditing: Boolean,
    val hasCanvasSubstate: Boolean,
    val rightAiPanelOpen: Boolean,
)

internal object ShellDismissOrder {
    fun resolve(s: ShellDismissSnapshot): ShellDismissTarget = when {
        s.hasCommandOrPhotoIntentBar -> ShellDismissTarget.COMMAND_OR_PHOTO_INTENT
        s.hasPostCaptureSheet -> ShellDismissTarget.POST_CAPTURE_SHEET
        s.photoAiOpen -> ShellDismissTarget.PHOTO_AI_PANEL
        s.photoLightboxOpen -> ShellDismissTarget.PHOTO_LIGHTBOX
        s.modelPreviewOpen -> ShellDismissTarget.MODEL_PREVIEW
        s.hasShellOrPageDialog -> ShellDismissTarget.SHELL_OR_PAGE_DIALOG
        s.hasToolbarPanelOrMenu -> ShellDismissTarget.TOOLBAR_PANEL
        s.sidebarSearching -> ShellDismissTarget.SIDEBAR_SEARCH
        s.hasNoteAiPendingDiff -> ShellDismissTarget.NOTE_AI_DIFF
        s.noteEditing -> ShellDismissTarget.NOTE_EDITING
        s.hasCanvasSubstate -> ShellDismissTarget.CANVAS_SUBSTATE
        s.rightAiPanelOpen -> ShellDismissTarget.RIGHT_AI_PANEL
        else -> ShellDismissTarget.NONE
    }
}
