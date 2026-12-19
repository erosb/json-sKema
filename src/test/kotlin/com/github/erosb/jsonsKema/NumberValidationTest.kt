package com.github.erosb.jsonsKema

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class NumberValidationTest {

    @Test
    fun minimum() {
        val subject = MinimumSchema(10.0, UnknownSource)
        val instance = JsonNumber(1)
        val actual = Validator.forSchema(subject).validate(instance) as MinimumValidationFailure
        assertEquals(MinimumValidationFailure(subject, instance, dynamicPath(UnknownSource) + "minimum"), actual)
        assertEquals("1 is lower than minimum 10.0", actual.message)
        assertEquals("#/minimum", actual.dynamicPath.pointer.toString())
    }

    @Test
    fun maximumFailure() {
        val subject = MaximumSchema(20.0, UnknownSource)
        val instance = JsonNumber(21)
        val actual = Validator.forSchema(subject).validate(instance) as MaximumValidationFailure
        assertEquals(MaximumValidationFailure(subject, instance, dynamicPath(UnknownSource) + "maximum"), actual)
        assertEquals("21 is greater than maximum 20.0", actual.message)
        assertEquals("#/maximum", actual.dynamicPath.pointer.toString())
    }

    @Test
    fun exclusiveMaximumFailure() {
        val subject = ExclusiveMaximumSchema(20.0, UnknownSource)
        val instance = JsonNumber(20)
        val actual = Validator.forSchema(subject).validate(instance) as ExclusiveMaximumValidationFailure
        assertEquals(ExclusiveMaximumValidationFailure(subject, instance, dynamicPath(UnknownSource) + "exclusiveMaximum"), actual)
        assertEquals("20 is greater than or equal to maximum 20.0", actual.message)
        assertEquals("#/exclusiveMaximum", actual.dynamicPath.pointer.toString())
    }

    @Test
    fun exclusiveMinimumFailure() {
        val subject = ExclusiveMinimumSchema(20.0, UnknownSource)
        val instance = JsonNumber(20)
        val actual = Validator.forSchema(subject).validate(instance) as ExclusiveMinimumValidationFailure
        assertEquals(ExclusiveMinimumValidationFailure(subject, instance, dynamicPath(UnknownSource) + "exclusiveMinimum"), actual)
        assertEquals("20 is lower than or equal to minimum 20.0", actual.message)
        assertEquals("#/exclusiveMinimum", actual.dynamicPath.pointer.toString())
    }

    @Test
    fun multipleOf() {
        val subject = MultipleOfSchema(60, UnknownSource)
        val instance = JsonNumber(20)
        val actual = Validator.forSchema(subject).validate(instance) as MultipleOfValidationFailure
        assertEquals(MultipleOfValidationFailure(subject, instance, dynamicPath(UnknownSource) + "multipleOf"), actual)
        assertEquals("20 is not a multiple of 60", actual.message)
        assertEquals("#/multipleOf", actual.dynamicPath.pointer.toString())
    }

    @Test
    fun maximumComparesLargeIntegersExactly() {
        val schema = MaximumSchema(Long.MAX_VALUE, UnknownSource)
        val instance = JsonParser("9223372036854775808").parse()
        val actual = Validator.forSchema(schema).validate(instance)
        assertEquals(MaximumValidationFailure(schema, instance as JsonNumber, dynamicPath(UnknownSource) + "maximum"), actual)

        val pastDoublePrecision = MaximumSchema(9007199254740992L, UnknownSource)
        assertNotNull(Validator.forSchema(pastDoublePrecision).validate(JsonParser("9007199254740993").parse()))
        assertNull(Validator.forSchema(pastDoublePrecision).validate(JsonParser("9007199254740992").parse()))

        val loaded = SchemaLoader(JsonParser("""{"type":"integer","maximum":9223372036854775807}""").parse()).load()
        assertNotNull(Validator.forSchema(loaded).validate(JsonParser("9223372036854775808").parse()))
        assertNull(Validator.forSchema(loaded).validate(JsonParser("9223372036854775807").parse()))
    }

    @Test
    fun minimumComparesLargeIntegersExactly() {
        val schema = MinimumSchema(Long.MIN_VALUE, UnknownSource)
        assertNotNull(Validator.forSchema(schema).validate(JsonParser("-9223372036854775809").parse()))
        assertNull(Validator.forSchema(schema).validate(JsonParser("-9223372036854775808").parse()))
    }

    @Test
    fun exclusiveBoundsCompareLargeIntegersExactly() {
        val exclusiveMaximum = ExclusiveMaximumSchema(9007199254740993L, UnknownSource)
        assertNotNull(Validator.forSchema(exclusiveMaximum).validate(JsonParser("9007199254740993").parse()))
        assertNull(Validator.forSchema(exclusiveMaximum).validate(JsonParser("9007199254740992").parse()))

        val exclusiveMinimum = ExclusiveMinimumSchema(9007199254740993L, UnknownSource)
        assertNotNull(Validator.forSchema(exclusiveMinimum).validate(JsonParser("9007199254740993").parse()))
        assertNull(Validator.forSchema(exclusiveMinimum).validate(JsonParser("9007199254740994").parse()))
    }

    @Test
    fun boundsCompareDecimalsAsBefore() {
        assertNull(Validator.forSchema(MaximumSchema(1.5, UnknownSource)).validate(JsonParser("1.5").parse()))
        assertNotNull(Validator.forSchema(MaximumSchema(1.5, UnknownSource)).validate(JsonParser("1.50001").parse()))
        assertNotNull(Validator.forSchema(MinimumSchema(0.1, UnknownSource)).validate(JsonParser("0.09").parse()))
        assertNull(Validator.forSchema(MaximumSchema(Double.POSITIVE_INFINITY, UnknownSource)).validate(JsonNumber(1)))
    }
}
