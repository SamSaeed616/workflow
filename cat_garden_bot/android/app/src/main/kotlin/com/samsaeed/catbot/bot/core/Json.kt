package com.samsaeed.catbot.bot.core

/** Minimal JSON codec so the core stays free of Android classes and can be tested on a plain JVM. */
object Json {
    fun encode(value: Any?): String = StringBuilder().also { write(it, value) }.toString()

    private fun write(out: StringBuilder, v: Any?) {
        when (v) {
            null -> out.append("null")
            is Boolean, is Int, is Long -> out.append(v)
            is Number -> out.append(v.toDouble().let { if (it.isFinite()) it else 0.0 })
            is String -> writeString(out, v)
            is Map<*, *> -> {
                out.append('{')
                v.entries.forEachIndexed { i, e ->
                    if (i > 0) out.append(',')
                    writeString(out, e.key.toString())
                    out.append(':')
                    write(out, e.value)
                }
                out.append('}')
            }
            is Iterable<*> -> {
                out.append('[')
                v.forEachIndexed { i, e -> if (i > 0) out.append(','); write(out, e) }
                out.append(']')
            }
            else -> writeString(out, v.toString())
        }
    }

    private fun writeString(out: StringBuilder, s: String) {
        out.append('"')
        for (c in s) when (c) {
            '"' -> out.append("\\\"")
            '\\' -> out.append("\\\\")
            '\n' -> out.append("\\n")
            '\r' -> out.append("\\r")
            '\t' -> out.append("\\t")
            else -> if (c < ' ') out.append("\\u%04x".format(c.code)) else out.append(c)
        }
        out.append('"')
    }

    /** Objects decode to Map, arrays to List, numbers to Double. Throws IllegalArgumentException on bad input. */
    fun decode(text: String): Any? {
        val p = Parser(text)
        val v = p.value(0)
        p.ws()
        require(p.i == text.length) { "trailing data at ${p.i}" }
        return v
    }

    private class Parser(val s: String) {
        var i = 0
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun peek(): Char { require(i < s.length) { "unexpected end" }; return s[i] }
        fun expect(c: Char) { require(peek() == c) { "expected $c at $i" }; i++ }

        fun value(depth: Int): Any? {
            require(depth < 64) { "too deep" }
            ws()
            return when (peek()) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> str()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> num()
            }
        }

        fun literal(word: String, v: Any?): Any? {
            require(s.startsWith(word, i)) { "bad literal at $i" }
            i += word.length
            return v
        }

        fun num(): Double {
            val start = i
            while (i < s.length && s[i] in "+-0123456789.eE") i++
            return requireNotNull(s.substring(start, i).toDoubleOrNull()) { "bad number at $start" }
        }

        fun str(): String {
            expect('"')
            val b = StringBuilder()
            while (true) {
                val c = peek(); i++
                if (c == '"') return b.toString()
                if (c != '\\') { b.append(c); continue }
                val e = peek(); i++
                when (e) {
                    'n' -> b.append('\n')
                    'r' -> b.append('\r')
                    't' -> b.append('\t')
                    'b' -> b.append('\b')
                    'f' -> b.append('\u000C')
                    'u' -> {
                        require(i + 4 <= s.length) { "bad escape" }
                        b.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4
                    }
                    else -> b.append(e)
                }
            }
        }

        fun obj(depth: Int): Map<String, Any?> {
            expect('{')
            val m = LinkedHashMap<String, Any?>()
            ws()
            if (peek() == '}') { i++; return m }
            while (true) {
                ws(); val k = str(); ws(); expect(':')
                m[k] = value(depth + 1); ws()
                if (peek() == ',') { i++; continue }
                expect('}'); return m
            }
        }

        fun arr(depth: Int): List<Any?> {
            expect('[')
            val l = ArrayList<Any?>()
            ws()
            if (peek() == ']') { i++; return l }
            while (true) {
                l.add(value(depth + 1)); ws()
                if (peek() == ',') { i++; continue }
                expect(']'); return l
            }
        }
    }
}

internal fun Map<*, *>.num(key: String, default: Double): Double = (this[key] as? Number)?.toDouble() ?: default
internal fun Map<*, *>.int(key: String, default: Int): Int = (this[key] as? Number)?.toInt() ?: default
internal fun Map<*, *>.bool(key: String, default: Boolean): Boolean = this[key] as? Boolean ?: default
