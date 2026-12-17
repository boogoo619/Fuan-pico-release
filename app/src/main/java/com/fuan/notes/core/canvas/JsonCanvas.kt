package com.fuan.notes.core.canvas

import com.fuan.notes.core.json.Json
import java.util.Locale

/**
 * JSON Canvas（https://jsoncanvas.org）的读写，与 AVP 写出的字节一致。
 *
 * - 读进来的每个字段都写回去：不认识的（含 PICO 旧版写的 `fuan.float`、`fuan.members`）放进 extra / fuan；
 * - 写出时制表符缩进、每个节点 / 连线一行；已知键按固定顺序在前，其余按键名排序；嵌套对象键名排序；
 * - 坐标取整（0.5 远离零），同一份内容写两次逐字节相同。
 *
 * JSON 数字一律读成 Double（与 AVP 的 JSONValue 相同），这样读两次、比较快照时不会因为 Long / Double 不等出错。
 */
object JsonCanvas {

    private val NODE_KEY_ORDER = listOf(
        "id", "type", "text", "file", "subpath", "url", "label",
        "background", "backgroundStyle", "x", "y", "width", "height", "color",
    )
    private val EDGE_KEY_ORDER = listOf("id", "fromNode", "fromSide", "fromEnd", "toNode", "toSide", "toEnd", "color", "label")

    // —— 读 ——

    /** 空文件当作空画布（有些工具新建时只建空文件）；格式错抛 [CanvasFormatException]。 */
    fun decode(text: String): CanvasDoc {
        if (text.isBlank()) return CanvasDoc.EMPTY
        val root = try {
            normalize(Json.parse(text))
        } catch (e: Exception) {
            throw CanvasFormatException(e)
        }
        val top = (root as? Map<*, *>)?.let { LinkedHashMap(it.stringKeys()) } ?: throw CanvasFormatException()
        val nodes = top.remove("nodes")?.let { raw ->
            (raw as? List<*> ?: throw CanvasFormatException()).map(::node)
        }.orEmpty()
        val edges = top.remove("edges")?.let { raw ->
            (raw as? List<*> ?: throw CanvasFormatException()).map(::edge)
        }.orEmpty()
        // 与 AVP 一致：顶层 fuan 不是对象时丢掉
        val fuan = (top.remove("fuan") as? Map<*, *>)?.stringKeys().orEmpty()
        return CanvasDoc(nodes, edges, fuan, top)
    }

    private fun node(value: Any?): CanvasNode {
        val o = (value as? Map<*, *>)?.let { LinkedHashMap(it.stringKeys()) } ?: throw CanvasFormatException()
        val id = o.remove("id") as? String ?: throw CanvasFormatException()
        val type = o.remove("type") as? String ?: throw CanvasFormatException()
        // 坐标不是数字就按 0（与 AVP 相同）
        fun num(key: String): Double = (o.remove(key) as? Double)?.takeIf { it.isFinite() } ?: 0.0
        // 不是字符串的留在 extra 里原样写回
        fun str(key: String): String? = (o[key] as? String)?.also { o.remove(key) }
        val x = num("x")
        val y = num("y")
        val w = num("width")
        val h = num("height")
        val color = str("color")
        val text = str("text")
        val file = str("file")
        val label = str("label")
        val fuan = (o["fuan"] as? Map<*, *>)?.stringKeys()?.also { o.remove("fuan") }.orEmpty()
        return CanvasNode(id, type, x, y, w, h, color, text, file, label, fuan, o)
    }

    private fun edge(value: Any?): CanvasEdge {
        val o = (value as? Map<*, *>)?.let { LinkedHashMap(it.stringKeys()) } ?: throw CanvasFormatException()
        val id = o.remove("id") as? String ?: throw CanvasFormatException()
        val from = o.remove("fromNode") as? String ?: throw CanvasFormatException()
        val to = o.remove("toNode") as? String ?: throw CanvasFormatException()
        // 认不出的取值留在 extra 里原样写回
        fun side(key: String) = CanvasSide.of(o[key] as? String)?.also { o.remove(key) }
        fun end(key: String) = CanvasEnd.of(o[key] as? String)?.also { o.remove(key) }
        fun str(key: String): String? = (o[key] as? String)?.also { o.remove(key) }
        val fromSide = side("fromSide")
        val fromEnd = end("fromEnd")
        val toSide = side("toSide")
        val toEnd = end("toEnd")
        val color = str("color")
        val label = str("label")
        return CanvasEdge(id, from, to, fromSide, toSide, fromEnd, toEnd, color, label, o)
    }

    /** 数字统一成 Double，对象统一成 String 键。 */
    private fun normalize(v: Any?): Any? = when (v) {
        is Number -> v.toDouble()
        is Map<*, *> -> LinkedHashMap<String, Any?>().also { out -> v.forEach { (k, x) -> if (k is String) out[k] = normalize(x) } }
        is List<*> -> v.map(::normalize)
        else -> v
    }

    private fun Map<*, *>.stringKeys(): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        forEach { (k, v) -> if (k is String) out[k] = v }
        return out
    }

    // —— 写 ——

    fun encode(doc: CanvasDoc): String {
        val sb = StringBuilder("{\n")
        val sections = ArrayList<String>()
        sections += "\t\"nodes\":[\n" + doc.nodes.joinToString(",\n") { "\t\t" + obj(nodeFields(it), NODE_KEY_ORDER) } +
            (if (doc.nodes.isEmpty()) "" else "\n") + "\t]"
        sections += "\t\"edges\":[\n" + doc.edges.joinToString(",\n") { "\t\t" + obj(edgeFields(it), EDGE_KEY_ORDER) } +
            (if (doc.edges.isEmpty()) "" else "\n") + "\t]"
        val top = LinkedHashMap(doc.extra)
        if (doc.fuan.isNotEmpty()) top["fuan"] = doc.fuan
        top.keys.sorted().forEach { key -> sections += "\t" + quote(key) + ":" + value(top[key]) }
        sb.append(sections.joinToString(",\n"))
        sb.append("\n}\n")
        return sb.toString()
    }

    private fun nodeFields(n: CanvasNode): Map<String, Any?> {
        val f = LinkedHashMap(n.extra)
        f["id"] = n.id
        f["type"] = n.type
        f["x"] = roundHalfAway(n.x)
        f["y"] = roundHalfAway(n.y)
        f["width"] = roundHalfAway(n.width)
        f["height"] = roundHalfAway(n.height)
        n.color?.let { f["color"] = it }
        n.text?.let { f["text"] = it }
        n.file?.let { f["file"] = it }
        n.label?.let { f["label"] = it }
        if (n.fuan.isNotEmpty()) f["fuan"] = n.fuan
        return f
    }

    private fun edgeFields(e: CanvasEdge): Map<String, Any?> {
        val f = LinkedHashMap(e.extra)
        f["id"] = e.id
        f["fromNode"] = e.fromNode
        f["toNode"] = e.toNode
        e.fromSide?.let { f["fromSide"] = it.raw }
        e.toSide?.let { f["toSide"] = it.raw }
        e.fromEnd?.let { f["fromEnd"] = it.raw }
        e.toEnd?.let { f["toEnd"] = it.raw }
        e.color?.let { f["color"] = it }
        e.label?.let { f["label"] = it }
        return f
    }

    private fun obj(fields: Map<String, Any?>, order: List<String>): String {
        val known = order.filter { it in fields }
        val rest = fields.keys.filter { it !in order }.sorted()
        return (known + rest).joinToString(",", "{", "}") { quote(it) + ":" + value(fields[it]) }
    }

    internal fun value(v: Any?): String = when (v) {
        null -> "null"
        is Boolean -> v.toString()
        is String -> quote(v)
        is Number -> number(v.toDouble())
        is Map<*, *> -> v.keys.map { it.toString() }.sorted()
            .joinToString(",", "{", "}") { k -> quote(k) + ":" + value(v[k]) }
        is Iterable<*> -> v.joinToString(",", "[", "]") { value(it) }
        else -> quote(v.toString())
    }

    /** 整数值写成整数；其余写最短的十进制表示（不像通用 Json 那样截到 4 位，免得改了别人的数）。 */
    private fun number(n: Double): String {
        if (!n.isFinite()) return "0"
        if (n == roundHalfAway(n) && kotlin.math.abs(n) < 1e15) return n.toLong().toString()
        return n.toString()
    }

    private fun quote(s: String): String {
        val out = StringBuilder("\"")
        for (c in s) {
            when (c) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> if (c < ' ') out.append(String.format(Locale.ROOT, "\\u%04x", c.code)) else out.append(c)
            }
        }
        return out.append('"').toString()
    }
}
