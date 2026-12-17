package com.fuan.notes.core.vault

import java.net.URLDecoder

/** 仓库相对路径的工具函数。路径用 `/` 分隔，根目录为空字符串。 */
object VaultPaths {

    /** 文件名中不允许出现的字符：系统保留字符，加上会破坏双链语法的 `# ^ [ ] |`。 */
    private val ILLEGAL = Regex("[\\\\/:*?\"<>|#^\\[\\]]")

    fun normalize(path: String): String {
        val parts = ArrayDeque<String>()
        path.replace('\\', '/').split('/').forEach { part ->
            when (part) {
                "", "." -> Unit
                ".." -> parts.removeLastOrNull()
                else -> parts.addLast(part)
            }
        }
        return parts.joinToString("/")
    }

    fun join(folder: String, name: String): String = if (folder.isEmpty()) name else "$folder/$name"

    fun parent(path: String): String = path.substringBeforeLast('/', "")

    fun fileName(path: String): String = path.substringAfterLast('/')

    fun extension(path: String): String = fileName(path).substringAfterLast('.', "")

    /** 笔记标题即文件名去掉 `.md`；其他文件保留扩展名。 */
    fun title(path: String): String {
        val name = fileName(path)
        return if (name.endsWith(".md", ignoreCase = true)) name.dropLast(3) else name
    }

    /** 全部上级文件夹（不含根目录与自身），由浅到深。 */
    fun ancestors(path: String): List<String> {
        val parts = path.split('/').dropLast(1)
        return parts.indices.map { parts.subList(0, it + 1).joinToString("/") }
    }

    fun urlDecode(s: String): String = runCatching { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)

    /** 排序键：忽略大小写，数字按数值比较前先补齐位数，让「第 2 篇」排在「第 10 篇」之前。 */
    fun naturalKey(path: String): String =
        fileName(path).lowercase().replace(Regex("\\d+")) { it.value.padStart(8, '0') }

    /** 返回错误说明；合法时返回 null。 */
    fun validateName(name: String): String? = when {
        name.isBlank() -> "名称不能为空"
        name.startsWith(".") -> "名称不能以「.」开头"
        ILLEGAL.containsMatchIn(name) -> "名称不能包含 \\ / : * ? \" < > | # ^ [ ]"
        name.length > 120 -> "名称过长"
        else -> null
    }
}
