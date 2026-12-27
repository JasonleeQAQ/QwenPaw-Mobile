package local.jason.qwenpaw.core

import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** 无损 JSON 表示。服务端随时可能新增字段，所有响应先落到这里再取值，未知内容原样保留。 */
sealed interface Json {
    data object Null : Json
    data class Bool(val value: Boolean) : Json
    /** 保留原始写法，60.0 与超大整数都能原样写回。 */
    data class Num(val raw: String) : Json
    data class Str(val value: String) : Json
    data class Arr(val items: List<Json>) : Json
    data class Obj(val fields: Map<String, Json>) : Json

    operator fun get(key: String): Json? = (this as? Obj)?.fields?.get(key)?.takeIf { it != Null }

    val string: String? get() = (this as? Str)?.value
    val bool: Boolean? get() = (this as? Bool)?.value
    val double: Double? get() = (this as? Num)?.raw?.toDoubleOrNull()
    val int: Int? get() = (this as? Num)?.let { it.raw.toIntOrNull() ?: double?.takeIf { d -> d.isFinite() && kotlin.math.abs(d) < 2e9 }?.toInt() }
    val long: Long? get() = (this as? Num)?.let { it.raw.toLongOrNull() ?: double?.takeIf { d -> d.isFinite() && kotlin.math.abs(d) < 1e15 }?.toLong() }
    val array: List<Json>? get() = (this as? Arr)?.items
    val obj: Map<String, Json>? get() = (this as? Obj)?.fields

    /** 对象上改一个键，其余保持不变。 */
    fun with(key: String, value: Any?): Json = Obj((obj ?: emptyMap()) + (key to of(value)))

    /** 供界面展示：字符串原样返回，其他类型输出格式化 JSON。 */
    val displayText: String get() = string ?: buildString { write(this, this@Json, 0) }

    fun encode(): String = buildString { write(this, this@Json, null) }

    companion object {
        fun of(value: Any?): Json = when (value) {
            null -> Null
            is Json -> value
            is String -> Str(value)
            is Boolean -> Bool(value)
            is Number -> Num(value.toString())
            is Map<*, *> -> Obj(value.entries.associate { it.key as String to of(it.value) })
            is Iterable<*> -> Arr(value.map(::of))
            else -> error("unsupported")
        }

        fun obj(vararg pairs: Pair<String, Any?>): Json = Obj(pairs.associate { it.first to of(it.second) })
        fun arr(vararg items: Any?): Json = Arr(items.map(::of))
        fun parse(text: String): Json = Parser(text).document()
        fun parseOrNull(text: String): Json? = try { parse(text) } catch (_: IllegalArgumentException) { null }

        /** 与另一份配置比较时，60 与 60.0 等价。 */
        fun same(a: Json?, b: Json?): Boolean = when {
            a is Num && b is Num -> a.raw == b.raw || (a.raw.toBigDecimalOrNull()?.compareTo(b.raw.toBigDecimalOrNull() ?: return false) == 0)
            a is Arr && b is Arr -> a.items.size == b.items.size && a.items.indices.all { same(a.items[it], b.items[it]) }
            a is Obj && b is Obj -> a.fields.keys == b.fields.keys && a.fields.all { same(it.value, b.fields[it.key]) }
            else -> a == b
        }

        /** [indent] 为 null 时输出紧凑格式。 */
        private fun write(out: StringBuilder, j: Json, indent: Int?) {
            fun line(n: Int) { out.append('\n'); repeat(n) { out.append("  ") } }
            when (j) {
                Null -> out.append("null")
                is Bool -> out.append(j.value)
                is Num -> out.append(j.raw)
                is Str -> quote(out, j.value)
                is Arr -> {
                    out.append('[')
                    j.items.forEachIndexed { i, v ->
                        if (i > 0) out.append(',')
                        if (indent != null) line(indent + 1)
                        write(out, v, indent?.plus(1))
                    }
                    if (indent != null && j.items.isNotEmpty()) line(indent)
                    out.append(']')
                }
                is Obj -> {
                    out.append('{')
                    j.fields.entries.forEachIndexed { i, (k, v) ->
                        if (i > 0) out.append(',')
                        if (indent != null) line(indent + 1)
                        quote(out, k)
                        out.append(if (indent == null) ":" else ": ")
                        write(out, v, indent?.plus(1))
                    }
                    if (indent != null && j.fields.isNotEmpty()) line(indent)
                    out.append('}')
                }
            }
        }

        private fun quote(out: StringBuilder, s: String) {
            out.append('"')
            for (c in s) when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c == '\n' -> out.append("\\n")
                c == '\r' -> out.append("\\r")
                c == '\t' -> out.append("\\t")
                c < ' ' -> out.append("\\u%04x".format(c.code))
                else -> out.append(c)
            }
            out.append('"')
        }
    }

    private class Parser(private val s: String) {
        private var i = 0
        private fun fail(): Nothing = throw IllegalArgumentException("无效 JSON，位置 $i")
        private fun space() { while (i < s.length && s[i] in " \t\r\n") i++ }

        fun document(): Json {
            val v = value(0)
            space()
            if (i != s.length) fail()
            return v
        }

        private fun value(depth: Int): Json {
            if (depth > 256) fail()
            space()
            return when (if (i < s.length) s[i] else fail()) {
                '{' -> {
                    i++
                    val out = LinkedHashMap<String, Json>()
                    space()
                    if (peek('}')) return Obj(out)
                    while (true) {
                        space()
                        val key = text()
                        space()
                        if (!peek(':')) fail()
                        out[key] = value(depth + 1)
                        space()
                        if (peek(',')) continue
                        if (peek('}')) return Obj(out)
                        fail()
                    }
                    @Suppress("UNREACHABLE_CODE") Null
                }
                '[' -> {
                    i++
                    val out = ArrayList<Json>()
                    space()
                    if (peek(']')) return Arr(out)
                    while (true) {
                        out += value(depth + 1)
                        space()
                        if (peek(',')) continue
                        if (peek(']')) return Arr(out)
                        fail()
                    }
                    @Suppress("UNREACHABLE_CODE") Null
                }
                '"' -> Str(text())
                't' -> word("true", Bool(true))
                'f' -> word("false", Bool(false))
                'n' -> word("null", Null)
                else -> number()
            }
        }

        private fun peek(c: Char): Boolean = (i < s.length && s[i] == c).also { if (it) i++ }
        private fun word(w: String, v: Json): Json { if (!s.startsWith(w, i)) fail(); i += w.length; return v }

        private fun number(): Json {
            val start = i
            while (i < s.length && (s[i] in '0'..'9' || s[i] in "+-.eE")) i++
            val raw = s.substring(start, i)
            if (raw.toDoubleOrNull() == null) fail()
            return Num(raw)
        }

        private fun text(): String {
            if (!peek('"')) fail()
            // 只在本字符串内找反斜杠。用 indexOf 会一直扫到文档末尾，大文档的耗时按平方增长。
            var end = i
            while (end < s.length && s[end] != '"' && s[end] != '\\') end++
            if (end == s.length) fail()
            if (s[end] == '"') return s.substring(i, end).also { i = end + 1 }
            val out = StringBuilder()
            while (true) {
                if (i >= s.length) fail()
                when (val c = s[i++]) {
                    '"' -> return out.toString()
                    '\\' -> when (val e = if (i < s.length) s[i++] else fail()) {
                        'n' -> out.append('\n'); 't' -> out.append('\t'); 'r' -> out.append('\r')
                        'b' -> out.append('\b'); 'f' -> out.append('\u000C')
                        '"', '\\', '/' -> out.append(e)
                        'u' -> {
                            if (i + 4 > s.length) fail()
                            out.append((s.substring(i, i + 4).toIntOrNull(16) ?: fail()).toChar())
                            i += 4
                        }
                        else -> fail()
                    }
                    else -> out.append(c)
                }
            }
        }
    }
}

object ServerDate {
    /** 兼容微秒小数和缺省时区（按 UTC 处理）。 */
    fun parse(text: String?): Instant? {
        val s = text?.replace(' ', 'T')?.takeIf { it.length >= 19 } ?: return null
        return runCatching { OffsetDateTime.parse(s).toInstant() }.getOrNull()
            ?: runCatching { LocalDateTime.parse(s).toInstant(ZoneOffset.UTC) }.getOrNull()
    }
}
