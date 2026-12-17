package com.fuan.notes.core.ai

import com.fuan.notes.core.vault.VaultPaths

/**
 * 识别库内的「新手引导」和「欢迎使用 浮案」等引导性笔记，供星图 AI 快捷探索与检索层硬过滤排除。
 */
object OnboardingNotes {
    private const val ONBOARDING_FOLDER = "新手引导"
    private const val WELCOME_TITLE_COMPACT = "欢迎使用浮案"

    fun isOnboarding(path: String): Boolean {
        val trimmed = path.trimStart('/')
        if (trimmed == ONBOARDING_FOLDER || trimmed.startsWith("$ONBOARDING_FOLDER/")) {
            return true
        }
        val compactTitle = VaultPaths.title(path).filterNot { it.isWhitespace() }
        return compactTitle == WELCOME_TITLE_COMPACT
    }
}
