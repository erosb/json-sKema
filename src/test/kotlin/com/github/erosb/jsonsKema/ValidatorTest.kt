package com.github.erosb.jsonsKema

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy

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
        assertEquals("green", failure.closestString)
        assertSame(Keyword.ENUM, failure.keyword)
        assertEquals("#/enum", failure.schema.location.pointer.toString())
        assertEquals("#/enum", failure.dynamicPath.pointer.toString())
        assertEquals(JsonString(failure.message), failure.toJSON()["message"])
        assertNull(failure.toJSON()["closestString"])
        assertNull(validator.validate(JsonString("green")))
        assertNull(validator.validate(JsonNumber(1.0)))
    }

    @Test
    fun `enum suggestions require a string on both sides`() {
        val mixed = Validator.forSchema(SchemaLoader("""{"enum": [true, "null", "42", "tree"]}""")())
        assertNoSuggestion(mixed.validate(JsonNumber(42)))
        assertNoSuggestion(mixed.validate(JsonNull()))
        assertEquals("""$enumError. Did you mean "tree"?""", mixed.validate(JsonString("true"))!!.message)

        val nonStrings = Validator.forSchema(SchemaLoader("""{"enum": [null, 42, true, [], {}]}""")())
        assertNoSuggestion(nonStrings.validate(JsonString("42")))
    }

    private fun assertNoSuggestion(result: ValidationFailure?) {
        val failure = result as EnumValidationFailure
        assertEquals(enumError, failure.message)
        assertNull(failure.closestString)
    }

    private fun enumFailure(input: String, vararg choices: String): EnumValidationFailure {
        val schema = EnumSchema(choices.map { JsonString(it) }, UnknownSource)
        return Validator.forSchema(schema).validate(JsonString(input)) as EnumValidationFailure
    }

    @Test
    fun `enum suggestions count Unicode code points and break ties in schema order`() {
        assertEquals("""$enumError. Did you mean "abc"?""", enumFailure("cab", "xyz", "abc").message)
        val tie = enumFailure("cot", "cut", "cat", "cut")
        assertEquals("""$enumError. Did you mean "cut"?""", tie.message)
        assertEquals("cut", tie.closestString)
        val empty = enumFailure("x", "", "xy")
        assertEquals("""$enumError. Did you mean ""?""", empty.message)
        assertEquals("", empty.closestString)
        val emoji = enumFailure("", "xy", "😀")
        assertEquals("""$enumError. Did you mean "😀"?""", emoji.message)
        assertEquals("😀", emoji.closestString)
    }

    @Test
    fun `enum suggestions quote the original string on one line`() {
        val failure = enumFailure("a", "a\"\\\n")
        assertEquals("""$enumError. Did you mean "a\"\\\n"?""", failure.message)
        assertEquals("a\"\\\n", failure.closestString)

        val separated = enumFailure("line", "li\u2028ne")
        assertEquals("li\u2028ne", separated.closestString)
        assertEquals("""$enumError. Did you mean "li\u2028ne"?""", separated.message)
        assertEquals("""$enumError. Did you mean "a\u2028b\u2029c"?""", enumFailure("abc", "a\u2028b\u2029c").message)
    }

    @Test
    fun `enum suggestions avoid quadratic work on long unrelated strings`() {
        val input = "a".repeat(10_000)
        val near = input + "b" + input
        assertEquals("""$enumError. Did you mean "$near"?""", enumFailure(input + "c" + input, near).message)
        assertNoSuggestion(enumFailure(input, "b".repeat(10_000), "c".repeat(10_000)))

        val partial = enumFailure(input, input + "bb", "b".repeat(10_000))
        assertNull(partial.closestString)
        assertEquals(enumError, partial.message)
    }

    @Test
    fun `the message and closest string share one lazy search`() {
        var reads = 0
        val candidate = object : IJsonString by JsonString("green") {
            override val value: String
                get() = "green".also { reads++ }
        }
        val schema = EnumSchema(listOf(candidate), UnknownSource)
        val failure = EnumValidationFailure(schema, JsonString("gren"), DynamicPath())

        assertEquals(0, reads)
        assertEquals("green", failure.closestString)
        assertEquals("""$enumError. Did you mean "green"?""", failure.message)
        assertEquals("green", failure.closestString)
        assertEquals(1, reads)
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

    @Test
    fun `a stack overflow while leaving a subschema is not replaced by another exception`() {
        val schema = SchemaLoader("""{"properties": {"a": {"properties": {"b": {"type": "string"}}}}}""")()
        val validator = Validator.forSchema(schema)
        val overflow = StackOverflowError()
        // a real stack overflow only rarely strikes inside the finally block that leaves a subschema,
        // so the innermost subschema fails to leave the dynamic scope deterministically instead
        replaceDynamicScope(validator, failingOnFirstRemoval(overflow))

        val thrown = assertThrows(StackOverflowError::class.java) {
            validator.validate(JsonParser("""{"a": {"b": "x"}}""")())
        }

        assertSame(overflow, thrown)
    }

    private fun replaceDynamicScope(validator: Validator, dynamicScope: MutableList<CompositeSchema>) {
        val field = SchemaVisitor::class.java.getDeclaredField("dynamicScope")
        field.isAccessible = true
        field.set(validator, dynamicScope)
    }

    @Suppress("UNCHECKED_CAST")
    private fun failingOnFirstRemoval(error: Throwable): MutableList<CompositeSchema> {
        val elements = mutableListOf<CompositeSchema>()
        var failed = false
        return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(MutableList::class.java)) { _, method, args ->
            if (!failed && method.name.startsWith("remove")) {
                failed = true
                throw error
            }
            method.invoke(elements, *args.orEmpty())
        } as MutableList<CompositeSchema>
    }
}
