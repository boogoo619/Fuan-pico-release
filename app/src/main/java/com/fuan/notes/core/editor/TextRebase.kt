package com.fuan.notes.core.editor

/**
 * 另一个窗口改动了同一篇笔记后，把本窗口的光标位置平移到新文本上。
 * 用公共前缀 / 后缀找出被改动的区间：改动之前的位置不变，之后的位置整体平移，
 * 落在改动区间内的位置移到新内容的末尾。
 */
object TextRebase {

    fun rebase(oldText: String, newText: String, pos: Int): Int {
        if (oldText == newText) return pos.coerceIn(0, newText.length)
        val maxPrefix = minOf(oldText.length, newText.length)
        var prefix = 0
        while (prefix < maxPrefix && oldText[prefix] == newText[prefix]) prefix++
        var suffix = 0
        while (suffix < maxPrefix - prefix &&
            oldText[oldText.length - 1 - suffix] == newText[newText.length - 1 - suffix]
        ) suffix++
        val oldChangedEnd = oldText.length - suffix
        val newChangedEnd = newText.length - suffix
        return when {
            pos <= prefix -> pos
            pos >= oldChangedEnd -> pos + (newText.length - oldText.length)
            else -> newChangedEnd
        }.coerceIn(0, newText.length)
    }
}
