package com.github.erosb.jsonsKema

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RegexpTest {

    private fun matches(pattern: String, input: String): Boolean =
        JavaUtilRegexpFactory().createHandler(pattern).patternMatchingFailure(input) == null

    // U+0009, U+000A-U+000D, U+0020, U+00A0, U+1680, U+2000-U+200A, U+2028, U+2029, U+202F, U+205F, U+3000, U+FEFF
    private val ecmaWhitespace: Set<Int> =
        (listOf(0x09, 0x0B, 0x0C, 0x20, 0xA0, 0x1680, 0x2028, 0x2029, 0x202F, 0x205F, 0x3000, 0xFEFF)
            + (0x0A..0x0D) + (0x2000..0x200A)).toSet()

    @Test
    fun `dollar does not match before a trailing newline`() {
        assertTrue(matches("^abc$", "abc"))
        assertFalse(matches("^abc$", "abc\n"))
        assertFalse(matches("^abc$", "abc\r\n"))
    }

    @Test
    fun `escaped dollar and dollar in a character class are literals`() {
        assertTrue(matches("^a\\$$", "a$"))
        assertFalse(matches("^a\\$$", "a$\n"))
        assertTrue(matches("^[$]$", "$"))
    }

    @Test
    fun `backslash s matches ECMA-262 whitespace`() {
        listOf(" ", " ", " ", " ", " ", " ", " ", "　", "﻿", "\u000B")
            .forEach { assertTrue(matches("^\\s$", it), "\\s should match U+%04X".format(it[0].code)) }
        listOf("a", "\u0085", "​", "᠎")
            .forEach { assertFalse(matches("^\\s$", it), "\\s should not match U+%04X".format(it[0].code)) }
    }

    @Test
    fun `backslash S matches non-whitespace`() {
        assertFalse(matches("^\\S$", " "))
        assertFalse(matches("^\\S$", "﻿"))
        assertTrue(matches("^\\S$", "\u0085"))
        assertTrue(matches("^\\S$", "😀"))
    }

    @Test
    fun `backslash s and S in character classes`() {
        assertTrue(matches("^[a\\s]+$", "a a"))
        assertFalse(matches("^[^\\s]$", "　"))
        assertTrue(matches("^[^\\s]$", "x"))
        assertTrue(matches("^[\\S]$", "x"))
        assertFalse(matches("^[\\S]$", " "))
        assertTrue(matches("^[^\\S]$", " "))
    }

    @Test
    fun `escaped backslash before s is a literal backslash`() {
        assertTrue(matches("^\\\\s$", "\\s"))
        assertFalse(matches("^\\\\s$", "\\ "))
    }

    @Test
    fun `backslash s and S split every code point by the ECMA-262 whitespace set`() {
        val whitespace = java.util.regex.Pattern.compile(ecmaToJavaPattern("\\s"))
        val nonWhitespace = java.util.regex.Pattern.compile(ecmaToJavaPattern("\\S"))
        for (codePoint in 0..Character.MAX_CODE_POINT) {
            val input = String(Character.toChars(codePoint))
            val isWhitespace = codePoint in ecmaWhitespace
            assertEquals(isWhitespace, whitespace.matcher(input).matches(), "\\s, U+%04X".format(codePoint))
            assertEquals(!isWhitespace, nonWhitespace.matcher(input).matches(), "\\S, U+%04X".format(codePoint))
        }
    }

    @Test
    fun `toString keeps the original pattern`() {
        assertEquals("^\\s+$", JavaUtilRegexpFactory().createHandler("^\\s+$").toString())
    }
}
