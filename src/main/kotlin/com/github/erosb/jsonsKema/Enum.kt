package com.github.erosb.jsonsKema

class EnumSchema(val potentialValues: Collection<IJsonValue>, override val location: SourceLocation) : Schema(location) {
    override fun <P> accept(visitor: SchemaVisitor<P>): P? = visitor.visitEnumSchema(this)
}

internal val enumLoader: KeywordLoader = { ctx ->
    EnumSchema(ctx.keywordValue.requireArray().elements, ctx.location)
}

class EnumValidationFailure(
    override val schema: EnumSchema,
    override val instance: IJsonValue,
    override val dynamicPath: DynamicPath
) : ValidationFailure("the instance is not equal to any enum values", schema, instance, Keyword.ENUM) {
    /** The suggested enum string before quoting, or null if no suggestion is available. */
    val closestString: String? by lazy {
        (instance as? IJsonString)?.value?.let(::findClosestString)
    }

    override val message: String by lazy {
        val closest = closestString ?: return@lazy super.message
        // Escape remaining controls, unpaired surrogates and line separators in the hint.
        val quoted = JsonPrintingVisitor().visitString(JsonString(closest)).replace(controlCharacters) {
            "\\u%04x".format(it.value[0].code)
        }
        "${super.message}. Did you mean $quoted?"
    }

    private fun findClosestString(input: String): String? {
        var closest: String? = null
        var bestDistance = Int.MAX_VALUE
        // Bound the work for the entire diagnostic. A partial search could give a misleading hint.
        var remainingWork = 1_000_000L
        for (candidate in schema.potentialValues) {
            if (candidate !is IJsonString) continue
            val value = candidate.value
            remainingWork -= input.length + value.length.toLong()
            if (remainingWork < 0) return null

            // Common ends don't affect edit distance. Don't count overlapping ends twice.
            val prefix = input.commonPrefixWith(value).length
            val suffix = minOf(input.commonSuffixWith(value).length, minOf(input.length, value.length) - prefix)
            val left = input.substring(prefix, input.length - suffix)
            val right = value.substring(prefix, value.length - suffix)
            remainingWork -= left.length * right.length.toLong()
            if (remainingWork < 0) return null

            val distance = levenshtein(left.codePoints().toArray(), right.codePoints().toArray())
            if (distance == 0) return null // Avoid suggesting the input itself for custom IJsonString implementations.
            if (distance == 1) return value
            if (distance < bestDistance) {
                closest = value
                bestDistance = distance
            }
        }
        return closest
    }
}

private val controlCharacters = Regex("""[\p{Cc}\p{Cs}\p{Zl}\p{Zp}]""")

private fun levenshtein(left: IntArray, right: IntArray): Int {
    if (left.size < right.size) return levenshtein(right, left)
    if (right.isEmpty()) return left.size
    val row = IntArray(right.size + 1) { it }
    for ((i, a) in left.withIndex()) {
        var diagonal = row[0]
        row[0] = i + 1
        for ((j, b) in right.withIndex()) {
            val above = row[j + 1]
            row[j + 1] = if (a == b) diagonal else 1 + minOf(diagonal, above, row[j])
            diagonal = above
        }
    }
    return row.last()
}
