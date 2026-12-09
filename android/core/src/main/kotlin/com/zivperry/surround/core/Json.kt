package com.zivperry.surround.core

/**
 * A small JSON reader and writer, so the core depends on no library.
 *
 * Objects are maps that keep their key order, arrays are lists, and numbers are `Long` when
 * written without a fraction or exponent and `Double` otherwise. Long values therefore survive a
 * round trip exactly, which the nanosecond timestamps need.
 */
object Json {
    fun write(value: Any?, pretty: Boolean = true): String {
        val sb = StringBuilder()
        write(sb, value, if (pretty) 0 else -1)
        if (pretty) sb.append('\n')
        return sb.toString()
    }

    fun parse(text: String): Any? {
        val parser = Parser(text)
        val value = parser.value()
        parser.skipSpace()
        require(parser.atEnd()) { "unexpected text after the JSON value at offset ${parser.position}" }
        return value
    }

    @Suppress("UNCHECKED_CAST")
    fun parseObject(text: String): Map<String, Any?> =
        parse(text) as? Map<String, Any?> ?: throw IllegalArgumentException("the JSON text is not an object")

    private fun write(sb: StringBuilder, v: Any?, level: Int) {
        when (v) {
            null -> sb.append("null")
            is Boolean -> sb.append(v)
            is Byte, is Short, is Int, is Long -> sb.append(v)
            is Float -> number(sb, v.toDouble())
            is Double -> number(sb, v)
            is CharSequence -> quote(sb, v)
            is Enum<*> -> quote(sb, v.name.lowercase())
            is Map<*, *> -> container(sb, '{', '}', v.entries, level, inline = v.isEmpty()) { e, inner ->
                quote(sb, e.key.toString())
                sb.append(if (level < 0) ":" else ": ")
                write(sb, e.value, inner)
            }
            is LongArray -> write(sb, v.asList(), level)
            is IntArray -> write(sb, v.asList(), level)
            is DoubleArray -> write(sb, v.asList(), level)
            is FloatArray -> write(sb, v.asList(), level)
            is Array<*> -> write(sb, v.asList(), level)
            is Iterable<*> -> {
                val items = v.toList()
                // Lists of plain values stay on one line; lists of containers get a line per item.
                val plain = items.none { it is Map<*, *> || it is Iterable<*> || it is Array<*> }
                val leafLists = items.all { it is LongArray || it is DoubleArray || it is IntArray || it is FloatArray }
                container(sb, '[', ']', items, level, inline = plain && !(leafLists && items.isNotEmpty())) { e, inner ->
                    write(sb, e, if (e is Map<*, *>) inner else -1)
                }
            }
            else -> quote(sb, v.toString())
        }
    }

    private fun <T> container(
        sb: StringBuilder,
        open: Char,
        close: Char,
        items: Collection<T>,
        level: Int,
        inline: Boolean,
        item: (T, Int) -> Unit,
    ) {
        sb.append(open)
        val oneLine = inline || level < 0
        var first = true
        for (e in items) {
            if (!first) sb.append(if (oneLine && level >= 0) ", " else ",")
            first = false
            if (!oneLine) newline(sb, level + 1)
            item(e, if (oneLine) -1 else level + 1)
        }
        if (!oneLine && items.isNotEmpty()) newline(sb, level)
        sb.append(close)
    }

    private fun newline(sb: StringBuilder, level: Int) {
        sb.append('\n')
        repeat(level) { sb.append("  ") }
    }

    private fun number(sb: StringBuilder, d: Double) {
        if (d.isNaN() || d.isInfinite()) sb.append("null") else sb.append(d)
    }

    private fun quote(sb: StringBuilder, s: CharSequence) {
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c < ' ') sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
            }
        }
        sb.append('"')
    }

    private class Parser(private val s: String) {
        var position = 0
            private set

        fun atEnd() = position >= s.length

        fun skipSpace() {
            while (position < s.length && s[position].isWhitespace()) position++
        }

        fun value(): Any? {
            skipSpace()
            require(!atEnd()) { "the JSON text ends too early" }
            return when (val c = s[position]) {
                '{' -> obj()
                '[' -> array()
                '"' -> string()
                't' -> word("true", true)
                'f' -> word("false", false)
                'n' -> word("null", null)
                else -> if (c == '-' || c.isDigit()) number() else fail("unexpected '$c'")
            }
        }

        private fun obj(): Map<String, Any?> {
            val out = LinkedHashMap<String, Any?>()
            position++
            skipSpace()
            if (peek() == '}') {
                position++
                return out
            }
            while (true) {
                skipSpace()
                if (peek() != '"') fail("an object key must be a string")
                val key = string()
                skipSpace()
                if (peek() != ':') fail("missing ':' after the key \"$key\"")
                position++
                out[key] = value()
                skipSpace()
                when (peek()) {
                    ',' -> position++
                    '}' -> {
                        position++
                        return out
                    }
                    else -> fail("missing ',' or '}' in an object")
                }
            }
        }

        private fun array(): List<Any?> {
            val out = ArrayList<Any?>()
            position++
            skipSpace()
            if (peek() == ']') {
                position++
                return out
            }
            while (true) {
                out.add(value())
                skipSpace()
                when (peek()) {
                    ',' -> position++
                    ']' -> {
                        position++
                        return out
                    }
                    else -> fail("missing ',' or ']' in an array")
                }
            }
        }

        private fun string(): String {
            val sb = StringBuilder()
            position++
            while (true) {
                if (atEnd()) fail("a string is not closed")
                when (val c = s[position++]) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (atEnd()) fail("a string is not closed")
                        when (val e = s[position++]) {
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000c')
                            'u' -> {
                                if (position + 4 > s.length) fail("a \\u escape is cut short")
                                sb.append(s.substring(position, position + 4).toInt(16).toChar())
                                position += 4
                            }
                            else -> sb.append(e)
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }

        private fun number(): Any {
            val start = position
            var integer = true
            while (position < s.length) {
                val c = s[position]
                if (c == '.' || c == 'e' || c == 'E') integer = false
                if (c.isDigit() || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') position++ else break
            }
            val text = s.substring(start, position)
            return (if (integer) text.toLongOrNull() else null) ?: text.toDoubleOrNull() ?: fail("'$text' is not a number")
        }

        private fun word(word: String, value: Any?): Any? {
            if (!s.startsWith(word, position)) fail("unexpected text")
            position += word.length
            return value
        }

        private fun peek(): Char = if (atEnd()) '\u0000' else s[position]

        private fun fail(message: String): Nothing =
            throw IllegalArgumentException("$message at offset $position of the JSON text")
    }
}

// Typed access to parsed JSON objects. Each returns null when the key is absent or of another type.

@Suppress("UNCHECKED_CAST")
fun Map<String, Any?>.obj(key: String): Map<String, Any?> = this[key] as? Map<String, Any?> ?: emptyMap()

fun Map<String, Any?>.list(key: String): List<Any?> = this[key] as? List<Any?> ?: emptyList()

fun Map<String, Any?>.str(key: String): String? = this[key] as? String

fun Map<String, Any?>.num(key: String): Double? = (this[key] as? Number)?.toDouble()

fun Map<String, Any?>.long(key: String): Long? = (this[key] as? Number)?.toLong()

fun Map<String, Any?>.int(key: String): Int? = (this[key] as? Number)?.toInt()

fun Map<String, Any?>.bool(key: String): Boolean? = this[key] as? Boolean
