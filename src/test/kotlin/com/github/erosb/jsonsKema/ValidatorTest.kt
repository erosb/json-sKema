package com.github.erosb.jsonsKema

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class ValidatorTest {
    private val enumError = "the instance is not equal to any enum values"

    @Test
    fun `enum failure suggests the nearest string and preserves the validation context`() {
        val schema = SchemaLoader("""{"enum": [null, 1, "red", "green", "blue"]}""")()
        val validator = Validator.forSchema(schema)
        val instance = JsonString("gren")
        val failure = validator.validate(instance) as EnumValidationFailure

        assertEquals("""$enumError. Did you mean "green"?""", failure.message)
        assertSame(instance, failure.instance)
        assertSame(Keyword.ENUM, failure.keyword)
        assertEquals("#/enum", failure.schema.location.pointer.toString())
        assertEquals("#/enum", failure.dynamicPath.pointer.toString())
        assertEquals(JsonString(failure.message), failure.toJSON()["message"])
        assertNull(validator.validate(JsonString("green")))
        assertNull(validator.validate(JsonNumber(1.0)))
    }

    @Test
    fun `enum suggestions require a string on both sides`() {
        val mixed = Validator.forSchema(SchemaLoader("""{"enum": [true, "null", "42", "tree"]}""")())
        assertEquals(enumError, mixed.validate(JsonNumber(42))!!.message)
        assertEquals(enumError, mixed.validate(JsonNull())!!.message)
        assertEquals("""$enumError. Did you mean "tree"?""", mixed.validate(JsonString("true"))!!.message)

        val nonStrings = Validator.forSchema(SchemaLoader("""{"enum": [null, 42, true, [], {}]}""")())
        assertEquals(enumError, nonStrings.validate(JsonString("42"))!!.message)
    }

    private fun enumMessage(input: String, vararg choices: String): String {
        val schema = EnumSchema(choices.map { JsonString(it) }, UnknownSource)
        return Validator.forSchema(schema).validate(JsonString(input))!!.message
    }

    @Test
    fun `enum suggestions count Unicode code points and break ties in schema order`() {
        assertEquals("""$enumError. Did you mean "abc"?""", enumMessage("cab", "xyz", "abc"))
        assertEquals("""$enumError. Did you mean "cut"?""", enumMessage("cot", "cut", "cat", "cut"))
        assertEquals("""$enumError. Did you mean ""?""", enumMessage("x", "", "xy"))
        assertEquals("""$enumError. Did you mean "😀"?""", enumMessage("", "xy", "😀"))
    }

    @Test
    fun `enum suggestions quote the original string on one line`() {
        assertEquals("""$enumError. Did you mean "a\"\\\n"?""", enumMessage("a", "a\"\\\n"))
        assertEquals("""$enumError. Did you mean "a\u2028b\u2029c"?""", enumMessage("abc", "a\u2028b\u2029c"))
    }

    @Test
    fun `enum suggestions avoid quadratic work on long unrelated strings`() {
        val input = "a".repeat(10_000)
        val near = input + "b" + input
        assertEquals("""$enumError. Did you mean "$near"?""", enumMessage(input + "c" + input, near))
        assertEquals(enumError, enumMessage(input, "b".repeat(10_000), "c".repeat(10_000)))
    }

    @Test
    fun `ValidationFailure props`() {
        val schema =
            CompositeSchema(
                subschemas =
                    setOf(
                        MinLengthSchema(5, SourceLocation(5, 5, JsonPointer(listOf("parent", "minLength")))),
                    ),
                UnknownSource,
            )
        val instance = JsonParser("  \"hey\"")()
        val actual = Validator.forSchema(schema).validate(instance)!!

        assertEquals("actual string length 3 is lower than minLength 5", actual.message)
        assertSame(
            schema.subschemas
                .stream()
                .findFirst()
                .get(),
            actual.schema,
        )
        assertSame(instance, actual.instance)
        assertSame(Keyword.MIN_LENGTH, actual.keyword)
    }

    @Test
    fun `multiple ValidationFailures`() {
        val minLengthSchema = MinLengthSchema(5, SourceLocation(5, 5, JsonPointer(listOf())))
        val maxLengthSchema = MaxLengthSchema(3, UnknownSource)
        val falseSchema = FalseSchema(UnknownSource)
        val schema =
            CompositeSchema(
                subschemas =
                    setOf(
                        minLengthSchema,
                        maxLengthSchema,
                        falseSchema,
                    ),
                location = UnknownSource,
            )
        val instance = JsonParser("  \"heyy\"")()
        val actual = Validator.forSchema(schema).validate(instance)!!
        assertEquals("multiple validation failures", actual.message)

        assertEquals(
            JsonParser(
                """
            {
              "instanceRef": "#",
              "schemaRef": "#",
              "dynamicPath": "#",
              "message": "multiple validation failures",
              "causes": [
                {
                  "instanceRef": "#",
                  "schemaRef": "#",
                  "dynamicPath": "#/minLength",
                  "message": "actual string length 4 is lower than minLength 5",
                  "keyword": "minLength"
                },
                {
                  "instanceRef": "#",
                  "schemaRef": "#",
                  "dynamicPath": "#/maxLength",
                  "message": "actual string length 4 exceeds maxLength 3",
                  "keyword": "maxLength"
                },
                {
                  "instanceRef": "#",
                  "schemaRef": "#",
                  "dynamicPath": "#/false",
                  "message": "false schema always fails",
                  "keyword": "false"
                }
              ]
            }
        """,
            )(),
            actual.toJSON(),
        )
    }
}
