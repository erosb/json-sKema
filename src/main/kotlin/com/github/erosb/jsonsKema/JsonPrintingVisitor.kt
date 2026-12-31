package com.github.erosb.jsonsKema

internal class JsonPrintingVisitor(private val indentation: String = "  ") : JsonVisitor<String> {

    private var indentLevel: Int = 0

    override fun visitString(str: IJsonString) = '"' + escape(str.value) + '"'

    private fun escape(str: String) = buildString(str.length) {
        for (ch in str) {
            when (ch) {
                '\\', '"' -> append('\\').append(ch)
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                in '\u0000'..'\u001f' -> append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                else -> append(ch)
            }
        }
    }

    override fun visitBoolean(bool: IJsonBoolean) = bool.value.toString()

    override fun visitNumber(num: IJsonNumber) = num.value.toString()

    override fun visitNull(nil: IJsonNull) = "null"

    override fun visitArray(arr: IJsonArray): String {
        if (arr.elements.isEmpty()) return "[]"
        val baseIndent = indentation.repeat(indentLevel)
        val nestedIndent = baseIndent + indentation
        indentLevel++
        val rval = arr.elements
            .map { el -> el.accept(this) }
            .joinToString(
                prefix = "[\n$nestedIndent",
                separator = ",\n$nestedIndent",
                postfix = "\n$baseIndent]"
            )
        indentLevel--
        return rval
    }

    override fun visitObject(obj: IJsonObject): String? {
        if (obj.properties.isEmpty()) return "{}"
        val baseIndent = indentation.repeat(indentLevel)
        val nestedIndent = baseIndent + indentation
        indentLevel++
        val rval = obj.properties
            .map { entry -> "${entry.key.accept(this)}: ${entry.value.accept(this)}" }
            .joinToString(
                prefix = "{\n$nestedIndent",
                separator = ",\n$nestedIndent",
                postfix = "\n$baseIndent}"
            )
        indentLevel--
        return rval
    }
}
