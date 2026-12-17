package com.fuan.notes.core.editor

/**
 * 单个标签 / 窗口内的后退 / 前进历史。
 * 条目是仓库相对路径；`null` 表示起始页。
 */
class NavHistory {

    private val back = ArrayDeque<String?>()
    private val forward = ArrayDeque<String?>()

    var current: String? = null
        private set

    val canBack: Boolean get() = back.isNotEmpty()
    val canForward: Boolean get() = forward.isNotEmpty()

    fun visit(path: String?) {
        if (path == current) return
        back.addLast(current)
        forward.clear()
        current = path
    }

    fun back(): String? {
        if (back.isEmpty()) return current
        val target = back.removeLast()
        forward.addLast(current)
        current = target
        return target
    }

    fun forward(): String? {
        if (forward.isEmpty()) return current
        val target = forward.removeLast()
        back.addLast(current)
        current = target
        return target
    }

    /** 文件或文件夹被重命名 / 移动后，把历史中的路径一并更新。 */
    fun rename(oldPath: String, newPath: String) {
        fun map(p: String?): String? = when {
            p == null -> null
            p == oldPath -> newPath
            p.startsWith("$oldPath/") -> newPath + p.substring(oldPath.length)
            else -> p
        }
        current = map(current)
        back.replaceAll(::map)
        forward.replaceAll(::map)
    }

    /** 文件被删除后，从历史中移除；若正在显示它，退回上一个可用条目。返回新的 current。 */
    fun remove(path: String): String? {
        fun gone(p: String?) = p != null && (p == path || p.startsWith("$path/"))
        back.removeAll(::gone)
        forward.removeAll(::gone)
        if (gone(current)) current = if (back.isEmpty()) null else back.removeLast()
        // 删除后相邻的重复条目没有意义
        dedupe(back)
        return current
    }

    private fun dedupe(stack: ArrayDeque<String?>) {
        val copy = stack.toList()
        stack.clear()
        copy.forEach { if (stack.lastOrNull() != it || stack.isEmpty()) stack.addLast(it) }
        while (stack.lastOrNull() == current && stack.isNotEmpty()) stack.removeLast()
    }
}
