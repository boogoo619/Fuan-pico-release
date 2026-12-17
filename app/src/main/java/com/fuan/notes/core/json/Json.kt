package com.fuan.notes.core.json

import java.util.Locale

/**
 * 够用的最小 JSON 读写，不依赖 Android（可在 JVM 上测试）。
 *
 * 读入的结果：对象为保持键顺序的 `Map<String, Any?>`，数组为 `List<Any?>`，
 * 整数为 `Long`、小数为 `Double`，以及 `String` / `Boolean` / `null`。
 * 写出时保持对象的键顺序，以便读取时忽略不认识的字段并原样写回。
 */
object Json {

    /** 解析失败时抛出 [IllegalArgumentException]。 */
    fun parse(text: String): Any? = Parser(text).parse()

    /** 紧凑写出（不换行）。 */
    fun write(value: Any?): String = StringBuilder().also { writeTo(it, value) }.toString()

    fun writeTo(out: StringBuilder, value: Any?) {
        when (value) {
            null -> out.append("null")
            is String -> quote(out, value)
            is Boolean -> out.append(value)
            is Int, is Long, is Short, is Byte -> out.append(value)
            is Number -> out.append(number(value.toDouble()))
            is Map<*, *> -> {
                out.append('{')
                var first = true
                value.forEach { (k, v) ->
                    if (!first) out.append(',')
                    first = false
                    quote(out, k.toString())
                    out.append(':')
                    writeTo(out, v)
                }
                out.append('}')
            }
            is Iterable<*> -> {
                out.append('[')
                value.forEachIndexed { i, v ->
                    if (i > 0) out.append(',')
                    writeTo(out, v)
                }
                out.append(']')
            }
            else -> quote(out, value.toString())
        }
    }

    /** 整数值写成整数；其余最多保留 4 位小数，去掉末尾的 0。 */
    fun number(v: Double): String {
        if (!v.isFinite()) return "0"
        if (v == Math.rint(v) && kotlin.math.abs(v) < 1e15) return v.toLong().toString()
        return String.format(Locale.ROOT, "%.4f", v).trimEnd('0').trimEnd('.')
    }

    fun quote(s: String): String = StringBuilder().also { quote(it, s) }.toString()

    private fun quote(out: StringBuilder, s: String) {
        out.append('"')
        s.forEach { c ->
            when (c) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> if (c < ' ') out.append(String.format(Locale.ROOT, "\\u%04x", c.code)) else out.append(c)
            }
        }
        out.append('"')
    }

    private class Parser(private val s: String) {
        private var i = 0

        fun parse(): Any? {
            val v = value()
            ws()
            require(i == s.length) { "trailing data" }
            return v
        }

        private fun ws() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        private fun peek(): Char {
            require(i < s.length) { "eof" }
            return s[i]
        }

        private fun next(): Char = peek().also { i++ }

        private fun value(): Any? {
            ws()
            return when (val c = peek()) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> if (c == '-' || c.isDigit()) num() else throw IllegalArgumentException("unexpected $c")
            }
        }

        private fun literal(word: String, v: Any?): Any? {
            require(s.startsWith(word, i)) { "bad literal" }
            i += word.length
            return v
        }

        private fun obj(): Map<String, Any?> {
            i++
            val out = LinkedHashMap<String, Any?>()
            ws()
            if (peek() == '}') { i++; return out }
            while (true) {
                ws()
                val key = str()
                ws()
                require(next() == ':') { "expected :" }
                out[key] = value()
                ws()
                when (next()) {
                    ',' -> continue
                    '}' -> return out
                    else -> throw IllegalArgumentException("expected , or }")
                }
            }
        }

        private fun arr(): List<Any?> {
            i++
            val out = ArrayList<Any?>()
            ws()
            if (peek() == ']') { i++; return out }
            while (true) {
                out += value()
                ws()
                when (next()) {
                    ',' -> continue
                    ']' -> return out
                    else -> throw IllegalArgumentException("expected , or ]")
                }
            }
        }

        private fun str(): String {
            require(next() == '"') { "expected string" }
            val sb = StringBuilder()
            while (true) {
                when (val c = next()) {
                    '"' -> return sb.toString()
                    '\\' -> when (val e = next()) {
                        '"', '\\', '/' -> sb.append(e)
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000c')
                        'u' -> {
                            require(i + 4 <= s.length) { "bad escape" }
                            sb.append(s.substring(i, i + 4).toInt(16).toChar())
                            i += 4
                        }
                        else -> throw IllegalArgumentException("bad escape")
                    }
                    else -> sb.append(c)
                }
            }
        }

        private fun num(): Number {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            val text = s.substring(start, i)
            if (text.none { it == '.' || it == 'e' || it == 'E' }) text.toLongOrNull()?.let { return it }
            return text.toDouble()
        }
    }
}
