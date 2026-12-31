package com.github.erosb.jsonsKema

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class JsonPrintingVisitorTest {

    @Test
    fun `escapes control characters in keys and values`() {
        val source = """
            {
              "first\nsecond": "\b\f\n\r\t\u0000\u001f"
            }
        """.trimIndent()

        assertEquals(source, JsonParser(source)().toString())
    }

    @Test
    fun `prints json`() {
        val str = """
            {
              "num": 1.234,
              "str": "hel\"l\\o",
              "bool": true,
              "arr": [
                1,
                2,
                null,
                {},
                []
              ]
            }
        """.trimIndent()
        val json = JsonParser(str.trimIndent())()

        val actual = json.toString()

        assertEquals(str, actual)
    }
}
