package com.chmouel.liseur.data

import java.math.BigDecimal
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

internal object CanonicalJson {
    private const val HEX_CHARS = "0123456789abcdef"

    /** Serializes a Kotlin value (`Map`, `List`, `JSONObject`, `JSONArray`, primitives, `null`) canonically. */
    fun encode(value: Any?): String = buildString {
        writeValue(this, value)
    }

    /** Formats a finite [Double] canonically (`-0.0` -> `"0"`, `1.0` -> `"1"`, `0.50` -> `"0.5"`). */
    fun formatDouble(value: Double): String {
        require(value.isFinite()) { "Canonical JSON rejects non-finite double: $value" }
        if (value == 0.0) return "0"
        val stripped = BigDecimal.valueOf(value).stripTrailingZeros()
        return if (stripped.compareTo(BigDecimal.ZERO) == 0) "0" else stripped.toPlainString()
    }

    /** Recursively canonicalizes an embedded JSON string (or returns `""` for empty strings). */
    fun canonicalizeJsonString(raw: String): String {
        if (raw.isEmpty()) return ""
        val parsed = runCatching { JSONTokener(raw).nextValue() }.getOrNull() ?: return raw
        return when (parsed) {
            is JSONObject, is JSONArray -> encode(parsed)
            else -> raw
        }
    }

    private fun writeValue(out: StringBuilder, value: Any?) {
        when (value) {
            null, JSONObject.NULL -> out.append("null")
            is Boolean -> out.append(if (value) "true" else "false")
            is String -> writeString(out, value)
            is Int -> out.append(value)
            is Long -> out.append(value)
            is Short -> out.append(value.toInt())
            is Byte -> out.append(value.toInt())
            is Double -> out.append(formatDouble(value))
            is Float -> out.append(formatDouble(value.toDouble()))
            is BigDecimal -> {
                val stripped = value.stripTrailingZeros()
                out.append(if (stripped.compareTo(BigDecimal.ZERO) == 0) "0" else stripped.toPlainString())
            }
            is Number -> out.append(formatDouble(value.toDouble()))
            is Map<*, *> -> {
                out.append('{')
                val sortedKeys = value.keys.map { it.toString() }.sorted()
                var first = true
                for (key in sortedKeys) {
                    if (!first) out.append(',')
                    first = false
                    writeString(out, key)
                    out.append(':')
                    writeValue(out, value[key])
                }
                out.append('}')
            }
            is JSONObject -> {
                out.append('{')
                val sortedKeys = buildList {
                    val iter = value.keys()
                    while (iter.hasNext()) add(iter.next())
                }.sorted()
                var first = true
                for (key in sortedKeys) {
                    if (!first) out.append(',')
                    first = false
                    writeString(out, key)
                    out.append(':')
                    writeValue(out, if (value.isNull(key)) null else value.get(key))
                }
                out.append('}')
            }
            is Iterable<*> -> {
                out.append('[')
                var first = true
                for (item in value) {
                    if (!first) out.append(',')
                    first = false
                    writeValue(out, item)
                }
                out.append(']')
            }
            is JSONArray -> {
                out.append('[')
                for (i in 0 until value.length()) {
                    if (i > 0) out.append(',')
                    writeValue(out, if (value.isNull(i)) null else value.get(i))
                }
                out.append(']')
            }
            else -> throw IllegalArgumentException("Unsupported canonical JSON value: ${value.javaClass.name}")
        }
    }

    private fun writeString(out: StringBuilder, text: String) {
        out.append('"')
        for (ch in text) {
            when (ch) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> {
                    val code = ch.code
                    if (code < 0x20) {
                        out.append("\\u00")
                        out.append(HEX_CHARS[(code ushr 4) and 0x0f])
                        out.append(HEX_CHARS[code and 0x0f])
                    } else {
                        out.append(ch)
                    }
                }
            }
        }
        out.append('"')
    }
}
