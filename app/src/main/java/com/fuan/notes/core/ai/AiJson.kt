package com.fuan.notes.core.ai

import com.fuan.notes.core.json.Json

// 星图 AI 里的 JSON 一律用 `core.json.Json` 的表示：对象是保持键顺序的 Map、数组是 List、
// 数字是 Long / Double、另有 String / Boolean / null。工具 schema、大模型的原始消息（原样回传）、工具参数都这样存。
// 这里只放取值的小工具；数字统一按 Number 读（Jev 偶尔回整数 1，不能只认 Double）。

internal typealias JObject = Map<String, Any?>

/** 取对象里的一个字段；不是对象时返回 null。 */
@Suppress("UNCHECKED_CAST")
internal operator fun Any?.get(key: String): Any? = (this as? Map<Any?, Any?>)?.get(key)

internal val Any?.str: String? get() = this as? String

internal val Any?.num: Double?
    get() = when (this) {
        is Number -> toDouble()
        is String -> toDoubleOrNull()
        else -> null
    }

internal val Any?.list: List<Any?>? get() = this as? List<Any?>

@Suppress("UNCHECKED_CAST")
internal val Any?.obj: JObject? get() = this as? Map<String, Any?>

/** 字符串数组；单个字符串也当作一项（大模型偶尔这样传）。 */
internal val Any?.strings: List<String>?
    get() = when (this) {
        is List<*> -> filterIsInstance<String>()
        is String -> listOf(this)
        else -> null
    }

/** 保持键顺序的对象字面量。 */
internal fun jobj(vararg pairs: Pair<String, Any?>): JObject = linkedMapOf(*pairs)

internal object AiJson {
    fun parse(text: String): Any? = Json.parse(text)
    fun parseOrNull(text: String): Any? = try { Json.parse(text) } catch (e: Exception) { null }
    fun write(value: Any?): String = Json.write(value)
}
