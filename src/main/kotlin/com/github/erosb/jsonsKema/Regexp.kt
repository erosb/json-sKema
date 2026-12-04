package com.github.erosb.jsonsKema

import java.util.*
import java.util.regex.Pattern

class RegexpMatchingFailure internal constructor() {
    override fun equals(obj: Any?): Boolean {
        return obj is RegexpMatchingFailure
    }
}

interface Regexp {

    fun patternMatchingFailure(input: String): RegexpMatchingFailure?
}

internal abstract class AbstractRegexp(asString: String) : Regexp {
    private val asString: String

    init {
        this.asString = Objects.requireNonNull(asString, "asString cannot be null")
    }

    override fun toString(): String {
        return asString
    }
}

// the ECMA-262 WhiteSpace and LineTerminator code points, matched by \s
private const val ECMA_WHITESPACE =
    "\\t\\n\\x0B\\f\\r\\x20\\xA0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF"

// every other code point, matched by \S
private const val ECMA_NON_WHITESPACE =
    "\\x00-\\x08\\x0E-\\x1F\\x21-\\x9F\\xA1-\\u167F\\u1681-\\u1FFF\\u200B-\\u2027\\u202A-\\u202E" +
        "\\u2030-\\u205E\\u2060-\\u2FFF\\u3001-\\uFEFE\\uFF00-\\x{10FFFF}"

/**
 * Rewrites the ECMA-262 constructs that java.util.regex reads differently:
 * - `$` outside a character class matches only at the end of the input, while Java's `$` also matches
 *   before a final line terminator
 * - `\s` and `\S` use the ECMA-262 whitespace set, while Java's are ASCII-only
 */
internal fun ecmaToJavaPattern(pattern: String): String {
    val out = StringBuilder(pattern.length)
    var inCharClass = false
    var i = 0
    while (i < pattern.length) {
        val ch = pattern[i]
        if (ch == '\\' && i + 1 < pattern.length) {
            when (val escaped = pattern[i + 1]) {
                's' -> out.append(if (inCharClass) ECMA_WHITESPACE else "[$ECMA_WHITESPACE]")
                'S' -> out.append(if (inCharClass) ECMA_NON_WHITESPACE else "[$ECMA_NON_WHITESPACE]")
                else -> out.append(ch).append(escaped)
            }
            i += 2
            continue
        }
        when {
            ch == '[' && !inCharClass -> inCharClass = true
            ch == ']' && inCharClass -> inCharClass = false
        }
        if (ch == '$' && !inCharClass) {
            out.append("\\z")
        } else {
            out.append(ch)
        }
        i++
    }
    return out.toString()
}

internal class JavaUtilRegexp(pattern: String) : AbstractRegexp(pattern) {
    private val pattern: Pattern = Pattern.compile(ecmaToJavaPattern(pattern))

    override fun patternMatchingFailure(input: String): RegexpMatchingFailure? {
        return if (pattern.matcher(input).find()) {
            null
        } else {
            RegexpMatchingFailure()
        }
    }

    override fun equals(o: Any?): Boolean {
        if (this === o) return true
        if (o !is JavaUtilRegexp) return false
        return pattern.pattern() == o.pattern.pattern()
    }

    override fun hashCode(): Int {
        return Objects.hash(pattern)
    }
}

internal interface RegexpFactory {
    fun createHandler(input: String): Regexp
}

internal class JavaUtilRegexpFactory : RegexpFactory {
    override fun createHandler(input: String): Regexp {
        return JavaUtilRegexp(input)
    }
}
