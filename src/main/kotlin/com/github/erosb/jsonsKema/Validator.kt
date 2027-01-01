package com.github.erosb.jsonsKema

import java.math.BigDecimal
import java.math.BigInteger
import java.net.URI
import java.util.IdentityHashMap

internal fun getAsBigDecimal(number: Any): BigDecimal {
    return if (number is BigDecimal) {
        number
    } else if (number is BigInteger) {
        BigDecimal(number)
    } else if (number is Int || number is Long) {
        BigDecimal((number as Number).toLong())
    } else {
        val d = (number as Number).toDouble()
        BigDecimal.valueOf(d)
    }
}

private fun isNonFinite(number: Number): Boolean =
    (number is Double && !number.isFinite()) || (number is Float && !number.isFinite())

/**
 * Compares two numbers exactly, so that integers beyond 2^53 (which a double can't tell apart) are ordered correctly.
 * Infinite or NaN values (only reachable through the schema builder API) are compared as doubles.
 */
private fun compareNumbers(a: Number, b: Number): Int {
    if (isNonFinite(a) || isNonFinite(b)) {
        return a.toDouble().compareTo(b.toDouble())
    }
    return getAsBigDecimal(a).compareTo(getAsBigDecimal(b))
}


private fun isDecimalNotation(value: String): Boolean {
    return value.indexOf('.') > -1 || value.indexOf('e') > -1 || value.indexOf('E') > -1 || "-0" == value
}

private fun stringToNumber(value: String): Number {
    val initial = value.get(0)
    if ((initial >= '0' && initial <= '9') || initial == '-' || initial == '+') {
        // decimal representation
        if (isDecimalNotation(value)) {
            // Use a BigDecimal all the time so we keep the original
            // representation. BigDecimal doesn't support -0.0, ensure we
            // keep that by forcing a decimal.
            try {
                val bd = BigDecimal(value)
                if (initial == '-' && BigDecimal.ZERO.compareTo(bd) == 0) {
                    return -0.0
                }
                return bd
            } catch (retryAsDouble: NumberFormatException) {
                // this is to support "Hex Floats" like this: 0x1.0P-1074
                try {
                    val d = value.toDouble()
                    if (d.isNaN() || d.isInfinite()) {
                        throw NumberFormatException("val [" + value + "] is not a valid number.")
                    }
                    return d
                } catch (ignore: NumberFormatException) {
                    throw NumberFormatException("val [" + value + "] is not a valid number.")
                }
            }
        }
        // block items like 00 01 etc. Java number parsers treat these as Octal.
        if (initial == '0' && value.length > 1) {
            val at1 = value.get(1)
            if (at1 >= '0' && at1 <= '9') {
                throw NumberFormatException("val [" + value + "] is not a valid number.")
            }
        } else if (initial == '-' && value.length > 2) {
            val at1 = value.get(1)
            val at2 = value.get(2)
            if (at1 == '0' && at2 >= '0' && at2 <= '9') {
                throw NumberFormatException("val [" + value + "] is not a valid number.")
            }
        }

        // integer representation.
        // This will narrow any values to the smallest reasonable Object representation
        // (Integer, Long, or BigInteger)

        // BigInteger down conversion: We use a similar bitLenth compare as
        // BigInteger#intValueExact uses. Increases GC, but objects hold
        // only what they need. i.e. Less runtime overhead if the value is
        // long lived.
        val bi = BigInteger(value)
        if (bi.bitLength() <= 31) {
            return bi.toInt()
        }
        if (bi.bitLength() <= 63) {
            return bi.toLong()
        }
        return bi
    }
    throw NumberFormatException("val [" + value + "] is not a valid number.")
}


enum class FormatValidationPolicy {
    /**
     * Validation against the "format" keyword is always enabled, irrespective of
     * the meta-schema contents.
     */
    ALWAYS,

    /**
     * Validation against the "format" keyword is never done, irrespective of
     * the meta-schema contents.
     */
    NEVER,

    /**
     * Validation against the "format" keyword is enabled only if the meta-schema
     * declares @{code https://json-schema.org/draft/2020-12/vocab/format-assertion}
     * in its @{code $vocabularies} object.
     *
     * Be aware that this is the default behavior, and the draft2020-12 meta-schema
     * does NOT declare the format-assertion vocabulary, hence format validation will be
     * disabled.
     */
    DEPENDS_ON_VOCABULARY
}

enum class ReadWriteContext {
    READ, WRITE, NONE
}

enum class PrimitiveValidationStrategy {
    STRICT, LENIENT
}

data class ValidatorConfig @JvmOverloads constructor(
    val validateFormat: FormatValidationPolicy = FormatValidationPolicy.DEPENDS_ON_VOCABULARY,
    val readWriteContext: ReadWriteContext = ReadWriteContext.NONE,
    val additionalFormatValidators: Map<String, FormatValidator> = emptyMap(),
    val primitiveValidationStrategy: PrimitiveValidationStrategy = PrimitiveValidationStrategy.STRICT
) {
    companion object {

        class ValidatorConfigBuilder {

            var readWriteContext: ReadWriteContext = ReadWriteContext.NONE
            var validateFormat: FormatValidationPolicy = FormatValidationPolicy.DEPENDS_ON_VOCABULARY
            val additionalFormatValidators: MutableMap<String, FormatValidator> = mutableMapOf()
            var primitiveValidationStrategy: PrimitiveValidationStrategy = PrimitiveValidationStrategy.STRICT

            fun readWriteContext(readWriteContext: ReadWriteContext): ValidatorConfigBuilder {
                this.readWriteContext = readWriteContext
                return this
            }

            fun validateFormat(validateFormat: FormatValidationPolicy): ValidatorConfigBuilder {
                this.validateFormat = validateFormat;
                return this
            }

            fun primitiveValidationStrategy(primitiveValidationStrategy: PrimitiveValidationStrategy): ValidatorConfigBuilder {
                this.primitiveValidationStrategy = primitiveValidationStrategy
                return this
            }

            fun additionalFormatValidator(formatName: String, formatValidator: FormatValidator): ValidatorConfigBuilder {
                additionalFormatValidators[formatName] = formatValidator
                return this;
            }

            fun build() = ValidatorConfig(validateFormat, readWriteContext, additionalFormatValidators, primitiveValidationStrategy)
        }

        @JvmStatic
        fun builder(): ValidatorConfigBuilder = ValidatorConfigBuilder()
    }
}

interface Validator {

    companion object {

        @JvmStatic
        fun create(schema: Schema, config: ValidatorConfig): Validator {
            return DefaultValidator(schema, config)
        }

        @JvmStatic
        fun forSchema(schema: Schema): Validator {
            return create(schema, ValidatorConfig(FormatValidationPolicy.DEPENDS_ON_VOCABULARY))
        }
    }

    fun validate(instance: IJsonValue): ValidationFailure?

    fun validate(instanceJson: String, documentSource: URI = DEFAULT_BASE_URI): ValidationFailure? =
        validate(JsonParser(instanceJson, documentSource)())

    /**
     * Validates the instance, and returns it with default values applied: for each property that is missing
     * from an instance object, but its subschema in {@code properties} has a {@code default} keyword, the
     * default value is added to the object. Similarly, if an instance array is shorter than its
     * {@code prefixItems}, the defaults of the missing prefix items are appended to the array, stopping at the first
     * prefix item without a {@code default}. The passed instance itself is never modified.
     *
     * The defaults are not seen by the validation, so the returned failure is the same as the one returned by
     * {@link #validate(IJsonValue)}. Defaults of a subschema that the instance fails to validate against (including
     * the ones of nested objects and arrays) are not applied, so e.g. only the matching {@code oneOf} branch
     * contributes defaults. If the validation fails, the returned instance is the passed instance.
     */
    fun validateWithDefaults(instance: IJsonValue): ValidationResult

    fun validateWithDefaults(instanceJson: String, documentSource: URI = DEFAULT_BASE_URI): ValidationResult =
        validateWithDefaults(JsonParser(instanceJson, documentSource)())
}

data class ValidationResult(
    val failure: ValidationFailure?,
    val instance: IJsonValue
)

private class MarkableJsonArray(val original: IJsonArray) :
    IJsonArray by original {

    val evaluatedIndexes: MutableList<Int> = mutableListOf()

    var allEvaluated: Boolean = false

    override fun markEvaluated(index: Int): IJsonValue {
        evaluatedIndexes.add(index)
        return super.get(index)
    }

    override fun markAllEvaluated() {
        this.allEvaluated = true
    }

    fun unevaluatedItems(): Map<Int, IJsonValue> {
        if (allEvaluated) {
            return emptyMap()
        }
        val rval: MutableMap<Int, IJsonValue> = mutableMapOf()
        for (idx in 0 until original.length()) {
            if (!evaluatedIndexes.contains(idx)) {
                rval.put(idx, original[idx])
            }
        }
        return rval.toMap()
    }

    override fun requireArray(): IJsonArray = this

    override fun <P> maybeArray(fn: (IJsonArray) -> P?): P? = fn(this)

    override fun markUnevaluated(idx: Int) {
        evaluatedIndexes.remove(idx)
    }

    override fun toString(): String = JsonPrintingVisitor().visitArray(this)
}

private class MarkableJsonObject(
    val original: IJsonObject
) : IJsonObject by original {

    val evaluatedProperties: MutableList<String> = mutableListOf()

    override fun markEvaluated(propName: String) {
        evaluatedProperties.add(propName)
    }

    override fun markUnevaluated(propName: String) {
        evaluatedProperties.remove(propName)
    }

    fun getUnevaluated(): Map<String, IJsonValue> = original.properties
        .mapKeys { it.key.value }
        .filter { it.key !in evaluatedProperties }
        .toMap()

    override fun requireObject(): IJsonObject = this
    override fun <P> maybeObject(fn: (IJsonObject) -> P?): P? = fn(this)

    override fun toString(): String = JsonPrintingVisitor().visitObject(this)!!
}

private class DefaultValidator(
    private val rootSchema: Schema,
    private val config: ValidatorConfig
) : Validator, SchemaVisitor<ValidationFailure>() {

    val validateFormat: Boolean = if (config.validateFormat == FormatValidationPolicy.ALWAYS)
        true
    else if (config.validateFormat == FormatValidationPolicy.NEVER)
        false
    else
        when (rootSchema) {
            is CompositeSchema -> rootSchema.vocabulary.isEmpty() || rootSchema.vocabulary.contains(
                "https://json-schema.org/draft/2020-12/vocab/format-assertion"
            )

            else -> false
        }

    abstract inner class AbstractTypeValidatingVisitor : JsonVisitor<ValidationFailure> {
        override fun visitString(str: IJsonString): ValidationFailure? = checkType("string")
        override fun visitBoolean(bool: IJsonBoolean): ValidationFailure? = checkType("boolean")
        override fun visitNumber(num: IJsonNumber): ValidationFailure? = checkType(findActualNumberType(num))
        override fun visitNull(nil: IJsonNull): ValidationFailure? = checkType("null")
        override fun visitArray(arr: IJsonArray): ValidationFailure? = checkType("array")
        override fun visitObject(obj: IJsonObject): ValidationFailure? = checkType("object")

        private fun findActualNumberType(num: IJsonNumber): String {
            val numAsString = num.value.toString()
            val dotIndex = numAsString.indexOf('.')
            fun isZeroFractional(): Boolean = numAsString.substring(dotIndex + 1)
                .chars().allMatch { it == '0'.code }
            return if (dotIndex == -1 || isZeroFractional()) {
                "integer"
            } else {
                "number"
            }
        }

        abstract fun checkType(actualType: String): ValidationFailure?
    }

    inner class TypeValidatingVisitor(private val schema: TypeSchema) : AbstractTypeValidatingVisitor() {

        private val YAML_BOOLEAN_TRUE_LITERALS: MutableSet<String?> = HashSet<String?>(
            mutableListOf<String?>(
                "y",
                "Y",
                "yes",
                "Yes",
                "YES",
                "true",
                "True",
                "TRUE",
                "on",
                "On",
                "ON"
            )
        )

        private val YAML_BOOLEAN_FALSE_LITERALS: MutableSet<String?> = HashSet<String?>(
            mutableListOf<String?>(
                "n",
                "N",
                "no",
                "No",
                "NO",
                "false",
                "False",
                "FALSE",
                "off",
                "Off",
                "OFF"
            )
        )

        override fun checkType(actualType: String): ValidationFailure? {
            if (actualType == "integer" && schema.type.value == "number") {
                return null
            }
            if (config.primitiveValidationStrategy == PrimitiveValidationStrategy.LENIENT) {
                if (actualType == "string") {
                    val stringInstance = instance.requireString().value
                    if (schema.type.value == "boolean") {
                        if (YAML_BOOLEAN_TRUE_LITERALS.contains(stringInstance)) {
                            return null
                        }
                        if (YAML_BOOLEAN_FALSE_LITERALS.contains(stringInstance)) {
                            return null
                        }
                    }
                    if (schema.type.value == "number" || schema.type.value == "integer") {
                        if (stringInstance.isNotEmpty()) {
                            /*
                             * If it might be a number, try converting it. If a number cannot be
                             * produced, then the value will just be a string.
                             */
                            val initial: Char = stringInstance.get(0)

                            if ((initial >= '0' && initial <= '9') || initial == '-' || initial == '+') {
                                try {
                                    val num = JsonNumber(stringToNumber(stringInstance), instance.location)
                                    instance = num
                                    return if (schema.type.value == "integer" && !num.isInteger())
                                        TypeValidationFailure(
                                            "number",
                                            this.schema,
                                            instance,
                                            dynamicPath() + Keyword.TYPE
                                        )
                                    else null
                                } catch (ignore: NumberFormatException) {
                                    println(ignore)
                                }
                            }
                        }
                    }
                } else if ((actualType == "boolean" || actualType == "number" || actualType == "integer") && schema.type.value == "string") {
                    instance = JsonString(instance.toString(), instance.location)
                    return null
                }
            }
            return if (schema.type.value == actualType) {
                null
            } else TypeValidationFailure(
                actualType,
                this.schema,
                instance,
                dynamicPath() + Keyword.TYPE
            )
        }
    }

    inner class MultiTypeValidatingVisitor(private val schema: MultiTypeSchema) : AbstractTypeValidatingVisitor() {

        override fun checkType(actualType: String): ValidationFailure? {
            val permittedTypes = schema.types.elements.map { it.requireString().value }
            if (actualType == "integer" && permittedTypes.contains("number")) {
                return null
            }
            return if (permittedTypes.contains(actualType)) {
                null
            } else MultiTypeValidationFailure(
                actualType,
                this.schema,
                instance,
                dynamicPath() + Keyword.TYPE
            )
        }
    }

    private fun markableArray(original: IJsonArray): MarkableJsonArray {
        return if (original is MarkableJsonArray) {
            original
        } else {
            MarkableJsonArray(original)
        }
    }

    private fun markableObject(original: IJsonObject): MarkableJsonObject {
        return if (original is MarkableJsonObject) {
            original
        } else {
            MarkableJsonObject(original)
        }
    }

    private var applyDefaults = false

    /**
     * The defaults of the properties missing from the instance objects. The checks never see them, they are only
     * added to the returned instance.
     */
    private val propertyDefaults: MutableMap<IJsonObject, MutableMap<IJsonString, IJsonValue>> = IdentityHashMap()

    /**
     * The defaults of the prefix items missing from the end of the instance arrays. The checks never see them, they
     * are only appended to the returned instance.
     */
    private val prefixItemDefaults: MutableMap<IJsonArray, MutableList<IJsonValue>> = IdentityHashMap()

    /**
     * The actions removing every default recorded so far, in recording order, so that the ones recorded while
     * validating against a failing subschema can be removed again.
     */
    private val recordedDefaults: MutableList<() -> Unit> = mutableListOf()

    private fun rollbackDefaultsTo(count: Int) {
        while (recordedDefaults.size > count) {
            recordedDefaults.removeAt(recordedDefaults.lastIndex)()
        }
    }

    private fun recordPropertyDefault(obj: IJsonObject, property: String, default: IJsonValue) {
        val original = if (obj is MarkableJsonObject) obj.original else obj
        val defaults = propertyDefaults.getOrPut(original) { mutableMapOf() }
        val propName = JsonString(property)
        if (propName !in defaults) {
            defaults[propName] = copyOf(default)
            recordedDefaults.add { defaults.remove(propName) }
        }
    }

    /**
     * Records the defaults of the prefix items missing from the end of the array, stopping at the first
     * prefix item without a default, since positions can't be skipped.
     */
    private fun recordPrefixItemDefaults(schema: PrefixItemsSchema, array: IJsonArray) {
        val original = if (array is MarkableJsonArray) array.original else array
        val defaults = prefixItemDefaults.getOrPut(original) { mutableListOf() }
        for (index in original.length() + defaults.size until schema.prefixSchemas.size) {
            val default = (schema.prefixSchemas[index] as? CompositeSchema)?.default ?: break
            defaults.add(copyOf(default))
            recordedDefaults.add { defaults.removeAt(defaults.lastIndex) }
        }
    }

    /**
     * Returns the value with the recorded defaults added, built from plain [JsonObject] and [JsonArray]
     * instances. Unchanged subtrees are returned as-is.
     */
    private fun applyDefaultsTo(value: IJsonValue): IJsonValue = when (value) {
        is IJsonObject -> {
            val defaults = propertyDefaults[value].orEmpty()
            var changed = defaults.isNotEmpty()
            val newProperties = LinkedHashMap<IJsonString, IJsonValue>()
            value.properties.forEach { (key, propValue) ->
                val newValue = applyDefaultsTo(propValue)
                changed = changed || newValue !== propValue
                newProperties[key] = newValue
            }
            newProperties.putAll(defaults)
            if (changed) JsonObject(newProperties, value.location) else value
        }
        is IJsonArray -> {
            val defaults = prefixItemDefaults[value].orEmpty()
            var changed = defaults.isNotEmpty()
            val newElements = value.elements.map { elem ->
                applyDefaultsTo(elem).also { changed = changed || it !== elem }
            }
            if (changed) JsonArray(newElements + defaults, value.location) else value
        }
        else -> value
    }

    private fun copyOf(value: IJsonValue): IJsonValue = when (value) {
        is IJsonObject -> JsonObject(value.properties.mapValues { copyOf(it.value) }, value.location)
        is IJsonArray -> JsonArray(value.elements.map { copyOf(it) }, value.location)
        else -> value
    }

    lateinit var instance: IJsonValue

    override fun validate(instance: IJsonValue): ValidationFailure? = validate(instance, false).failure

    override fun validateWithDefaults(instance: IJsonValue): ValidationResult = validate(instance, true)

    private fun validate(instance: IJsonValue, applyDefaults: Boolean): ValidationResult {
        this.instance = instance
        this.applyDefaults = applyDefaults
        dynamicPath.rootDocumentSource = rootSchema.location.documentSource
        val failure = rootSchema.accept(this)
        val result = if (failure == null && recordedDefaults.isNotEmpty()) applyDefaultsTo(instance) else instance
        return ValidationResult(failure, result)
    }

    override fun shouldVisitUnevaluatedSchemas(result: ValidationFailure?): Boolean = result == null

    override fun visitCompositeSchema(schema: CompositeSchema): ValidationFailure? {
        val recordedDefaultCount = recordedDefaults.size
        val failure = visitCompositeSchemaWithMarkables(schema)
        if (failure != null) {
            rollbackDefaultsTo(recordedDefaultCount)
        }
        return failure
    }

    private fun visitCompositeSchemaWithMarkables(schema: CompositeSchema): ValidationFailure? {
        if (instance is IJsonArray && schema.unevaluatedItemsSchema != null) {
            return withOtherInstance(markableArray(instance as IJsonArray)) {
                return@withOtherInstance super.visitCompositeSchema(schema)
            }
        } else if (schema.unevaluatedPropertiesSchema != null && instance is IJsonObject) {
            return withOtherInstance(markableObject(instance as IJsonObject)) {
                return@withOtherInstance super.visitCompositeSchema(schema)
            }
        } else {
            return super.visitCompositeSchema(schema)
        }
    }

    override fun visitConstSchema(schema: ConstSchema): ValidationFailure? = inPathSegment(Keyword.CONST) {
        val isValid = schema.constant == instance
        if (isValid) {
            null
        } else {
            ConstValidationFailure(schema, instance, dynamicPath())
        }
    }

    override fun visitTypeSchema(schema: TypeSchema): ValidationFailure? {
        return instance.accept(TypeValidatingVisitor(schema))
    }

    override fun visitMultiTypeSchema(schema: MultiTypeSchema): ValidationFailure? {
        return instance.accept(MultiTypeValidatingVisitor(schema))
    }

    override fun visitMinLengthSchema(schema: MinLengthSchema): ValidationFailure? {
        return instance.maybeString {
            val length = it.value.codePointCount(0, it.value.length)
            if (length < schema.minLength) {
                MinLengthValidationFailure(schema, it, dynamicPath() + Keyword.MIN_LENGTH)
            } else {
                null
            }
        }
    }

    override fun visitPropertySchema(property: String, schema: Schema, context: CompositeSchema): ValidationFailure? =
        inPathSegment(listOf("properties", property)) {
            if (instance !is IJsonObject) {
                return@inPathSegment null
            }
            if (instance.requireObject()[property] === null) {
                val default = (schema as? CompositeSchema)?.default
                if (applyDefaults && default != null) {
                    recordPropertyDefault(instance.requireObject(), property, default)
                }
                return@inPathSegment null
            }
            var propFailure = withOtherInstance(instance.requireObject().get(property)!!) {
                schema.accept(this)
            }
            if (config.primitiveValidationStrategy == PrimitiveValidationStrategy.LENIENT) {
                if (propFailure != null && propFailure is TypeValidationFailure) {
                    if (instance.requireObject().get(property)!! is IJsonNull) {
                        val requiredProps = context.subschemas().filterIsInstance(RequiredSchema::class.java)
                            .map { it.requiredProperties }
                            .firstOrNull() ?: emptyList()
                        if (property !in requiredProps) {
                            propFailure = null
                        }
                    }
                }
            }
            if (propFailure === null) {
                (instance as IJsonObject).markEvaluated(property)
            }
            return@inPathSegment propFailure
        }

    override fun visitPatternPropertySchema(pattern: Regexp, schema: Schema): ValidationFailure? =
        inPathSegment(listOf(Keyword.PATTERN_PROPERTIES.value, pattern.toString())) {
            instance.maybeObject { obj ->
                val failures = obj.properties
                    .filter { pattern.patternMatchingFailure(it.key.value) === null }
                    .map {
                        val failure = withOtherInstance(it.value) {
                            schema.accept(this)
                        }
                        if (failure === null) {
                            obj.markEvaluated(it.key.value)
                        }
                        return@map failure
                    }
                failures.firstOrNull()
            }
        }

    override fun visitPatternSchema(schema: PatternSchema): ValidationFailure? = instance.maybeString { str ->
        schema.pattern.patternMatchingFailure(str.value)?.let {
            PatternValidationFailure(schema, str, dynamicPath() + Keyword.PATTERN)
        }
    }

    override fun visitPropertyNamesSchema(propertyNamesSchema: PropertyNamesSchema): ValidationFailure? = inPathSegment(Keyword.PROPERTY_NAMES) {
        instance.maybeObject { obj ->
            val failures: Map<IJsonString, ValidationFailure> = obj.properties.keys.map {
                it to withOtherInstance(it) {
                    propertyNamesSchema.propertyNamesSchema.accept(this)
                }
            }
                .filter { pair -> pair.second != null }
                .map { it as Pair<IJsonString, ValidationFailure> }
                .toMap()
            return@maybeObject if (failures.isNotEmpty()) {
                PropertyNamesValidationFailure(schema = propertyNamesSchema, instance = obj, causesByProperties = failures, dynamicPath())
            } else {
                null
            }
        }
    }

    private fun <T> withOtherInstance(otherInstance: IJsonValue, cb: () -> T): T {
        val origInstance = instance
        instance = otherInstance
        val rval = cb()
        instance = origInstance
        return rval
    }

    override fun visitAdditionalPropertiesSchema(schema: AdditionalPropertiesSchema): ValidationFailure? = inPathSegment(Keyword.ADDITIONAL_PROPERTIES) {
        instance.maybeObject { obj ->
            var endResult: ValidationFailure? = null
            obj.properties
                .forEach { (key, value) ->
                    val keyStr = key.value
                    if (schema.keysInProperties.contains(keyStr)) {
                        return@forEach
                    }
                    if (schema.patternPropertyKeys.any { it.patternMatchingFailure(keyStr) == null }) {
                        return@forEach
                    }
                    val failure = withOtherInstance(value) {
                        super.visitAdditionalPropertiesSchema(schema)
                    }
                    if (failure === null) {
                        obj.markEvaluated(keyStr)
                    }
                    endResult = accumulate(
                        schema,
                        endResult,
                        failure
                    )
                }
            endResult?.let { AdditionalPropertiesValidationFailure(
                cause = it,
                schema = schema,
                instance = instance,
                dynamicPath = dynamicPath()
            ) }
        }
    }

    override fun visitMaxLengthSchema(schema: MaxLengthSchema): ValidationFailure? = inPathSegment(Keyword.MAX_LENGTH) {
        instance.maybeString {
            val length = it.value.codePointCount(0, it.value.length)
            if (length > schema.maxLength) {
                MaxLengthValidationFailure(schema, it, dynamicPath())
            } else {
                null
            }
        }
    }

    override fun visitMinItemsSchema(schema: MinItemsSchema): ValidationFailure? = inPathSegment(Keyword.MIN_ITEMS) {
        instance.maybeArray { array ->
            if (array.length() < schema.minItems.toInt()) {
                MinItemsValidationFailure(schema, array, dynamicPath())
            } else {
                null
            }
        }
    }

    override fun visitMaxItemsSchema(schema: MaxItemsSchema): ValidationFailure? = inPathSegment(Keyword.MAX_ITEMS) {
        instance.maybeArray { array ->
            if (array.length() > schema.maxItems.toInt()) {
                MaxItemsValidationFailure(schema, array, dynamicPath())
            } else {
                null
            }
        }
    }

    override fun visitMinPropertiesSchema(schema: MinPropertiesSchema): ValidationFailure? = instance.maybeObject { obj ->
        if (obj.properties.size < schema.minProperties.toInt()) {
            MinPropertiesValidationFailure(schema, obj, dynamicPath() + Keyword.MIN_PROPERTIES)
        } else {
            null
        }
    }

    override fun visitMaxPropertiesSchema(schema: MaxPropertiesSchema): ValidationFailure? = instance.maybeObject { obj ->
        if (obj.properties.size > schema.maxProperties.toInt()) {
            MaxPropertiesValidationFailure(schema, obj, dynamicPath() + Keyword.MAX_PROPERTIES)
        } else {
            null
        }
    }

    override fun visitNotSchema(schema: NotSchema): ValidationFailure? = if (schema.negatedSchema.accept(this) != null) {
        null
    } else {
        NotValidationFailure(schema, instance, dynamicPath() + Keyword.NOT)
    }

    override fun visitEnumSchema(schema: EnumSchema): ValidationFailure? =
        if (schema.potentialValues.any { it == instance }) {
            null
        } else {
            EnumValidationFailure(schema, instance, dynamicPath() + Keyword.ENUM)
        }

    override fun visitRequiredSchema(schema: RequiredSchema): ValidationFailure? =
        instance.maybeObject {
            val instanceKeys = it.properties.keys.map { it.value }
            val missingProps = schema.requiredProperties.filter { !instanceKeys.contains(it) }
            if (missingProps.isEmpty()) {
                null
            } else {
                RequiredValidationFailure(missingProps, schema, it, dynamicPath() + Keyword.REQUIRED)
            }
        }

    override fun visitMaximumSchema(schema: MaximumSchema): ValidationFailure? = inPathSegment(Keyword.MAXIMUM) {
        instance.maybeNumber {
            if (compareNumbers(it.value, schema.maximum) > 0) {
                MaximumValidationFailure(schema, it, dynamicPath())
            } else {
                null
            }
        }
    }


    override fun visitMinimumSchema(schema: MinimumSchema): ValidationFailure? = inPathSegment(Keyword.MINIMUM) {
        instance.maybeNumber {
            if (compareNumbers(it.value, schema.minimum) < 0) {
                MinimumValidationFailure(schema, it, dynamicPath())
            } else {
                null
            }
        }
    }

    override fun visitExclusiveMaximumSchema(schema: ExclusiveMaximumSchema): ValidationFailure? = instance.maybeNumber {
        if (compareNumbers(it.value, schema.maximum) >= 0) {
            ExclusiveMaximumValidationFailure(schema, it, dynamicPath() + Keyword.EXCLUSIVE_MAXIMUM)
        } else {
            null
        }
    }

    override fun visitExclusiveMinimumSchema(schema: ExclusiveMinimumSchema): ValidationFailure? = instance.maybeNumber {
        if (compareNumbers(it.value, schema.minimum) <= 0) {
            ExclusiveMinimumValidationFailure(schema, it, dynamicPath() + Keyword.EXCLUSIVE_MINIMUM)
        } else {
            null
        }
    }

    override fun visitMultipleOfSchema(schema: MultipleOfSchema): ValidationFailure? = instance.maybeNumber {
        if (getAsBigDecimal(it.value).remainder(getAsBigDecimal(schema.denominator)).compareTo(BigDecimal.ZERO) == 0) {
            null
        } else {
            MultipleOfValidationFailure(schema, it, dynamicPath() + Keyword.MULTIPLE_OF)
        }
    }

    override fun visitFalseSchema(schema: FalseSchema): ValidationFailure? = inPathSegment(Keyword.FALSE) {
        FalseValidationFailure(schema, instance, dynamicPath())
    }

    override fun visitUniqueItemsSchema(schema: UniqueItemsSchema): ValidationFailure? = inPathSegment(Keyword.UNIQUE_ITEMS) {
        if (schema.unique) {
            instance.maybeArray { array ->
                val occurrences = mutableMapOf<IJsonValue, Int>()
                for ((index, elem) in array.elements.withIndex()) {
                    if (occurrences.containsKey(elem)) {
                        return@maybeArray UniqueItemsValidationFailure(
                            listOf(occurrences[elem]!!, index), schema,
                            array, dynamicPath()
                        )
                    }
                    occurrences[elem] = index
                }
                null
            }
        } else null
    }


    override fun visitItemsSchema(schema: ItemsSchema): ValidationFailure? = inPathSegment(Keyword.ITEMS) {
        instance.maybeArray { array ->
            val failures = mutableMapOf<Int, ValidationFailure>()
            for (index in schema.prefixItemCount until array.length()) {
                withOtherInstance(array[index]) {
                    schema.itemsSchema.accept(this) ?.let { failures[index] = it }
                }
            }
            if (failures.isEmpty()) {
                if (array.length() > schema.prefixItemCount) {
                    array.markAllEvaluated()
                }
                null
            } else {
                ItemsValidationFailure(failures.toMap(), schema, array, dynamicPath())
            }
        }
    }

    override fun visitPrefixItemsSchema(schema: PrefixItemsSchema): ValidationFailure? = inPathSegment(Keyword.PREFIX_ITEMS) {
        instance.maybeArray { array ->
            val failures = mutableMapOf<Int, ValidationFailure>()
            for (index in 0 until Math.min(array.length(), schema.prefixSchemas.size)) {
                val subschema = schema.prefixSchemas[index]
                withOtherInstance(array.markEvaluated(index)) {
                    val failure = subschema.accept(this)
                    if (failure != null) {
                        failures[index] = failure
                        array.markUnevaluated(index)
                    }
                }
            }
            if (failures.isEmpty()) {
                if (applyDefaults) {
                    recordPrefixItemDefaults(schema, array)
                }
                null
            } else {
                PrefixItemsValidationFailure(failures, schema, array, dynamicPath())
            }
        }
    }

    override fun visitContainsSchema(schema: ContainsSchema): ValidationFailure? = inPathSegment(Keyword.CONTAINS) {
        instance.maybeArray { array ->
            if (array.length() == 0) {
                val minContainsIsZero = schema.minContains == 0
                return@maybeArray if (minContainsIsZero) null else ContainsValidationFailure("no array items are valid against \"contains\" subschema, expected minimum is ${schema.minContains}", schema, array, dynamicPath())
            }
            var successCount = 0
            for (idx in 0 until array.length()) {
                val maybeChildFailure = withOtherInstance(array.markEvaluated(idx)) {
                    schema.containedSchema.accept(this)
                }
                if (maybeChildFailure === null) {
                    ++successCount
                } else {
                    array.markUnevaluated(idx)
                }
            }
            if (schema.maxContains != null && schema.maxContains.toInt() < successCount) {
                return@maybeArray ContainsValidationFailure("$successCount array items are valid against \"contains\" subschema, expected maximum is 1", schema, array, dynamicPath())
            }
            if (successCount < schema.minContains.toInt()) {
                val prefix = if (successCount == 0) "no array items are" else if (successCount == 1) "only 1 array item is" else "only $successCount array items are"
                return@maybeArray ContainsValidationFailure("$prefix valid against \"contains\" subschema, expected minimum is ${schema.minContains.toInt()}", schema, array, dynamicPath())
            }
            return@maybeArray if (schema.maxContains == null && schema.minContains == 1 && successCount == 0) {
                ContainsValidationFailure("expected at least 1 array item to be valid against \"contains\" subschema, found 0", schema, array, dynamicPath())
            } else {
                null
            }
        }
    }

    override fun visitAllOfSchema(schema: AllOfSchema): ValidationFailure? = inPathSegment(Keyword.ALL_OF) {
        val subFailures = collectSubschemaFailures(schema)
        if (subFailures.isNotEmpty()) {
            AllOfValidationFailure(schema = schema, instance = instance, causes = subFailures.toSet(), dynamicPath())
        } else {
            null
        }
    }

    private fun collectSubschemaFailures(schema: Schema) =
        schema.subschemas().mapIndexed { index, subschema ->
            inPathSegment(index.toString()) { subschema.accept(this) }
        }.filterNotNull()

    override fun visitAnyOfSchema(schema: AnyOfSchema): ValidationFailure? = inPathSegment(Keyword.ANY_OF) {
        val subFailures = collectSubschemaFailures(schema)
        if (subFailures.size == schema.subschemas.size) {
            AnyOfValidationFailure(schema = schema, instance = instance, causes = subFailures.toSet(), dynamicPath())
        } else {
            null
        }
    }

    override fun visitOneOfSchema(schema: OneOfSchema): ValidationFailure? = inPathSegment(Keyword.ONE_OF) {
        val subFailures = collectSubschemaFailures(schema)
        if ((schema.subschemas.size - subFailures.size) == 1) {
            null
        } else {
            OneOfValidationFailure(schema = schema, instance = instance, causes = subFailures.toSet(), dynamicPath())
        }
    }

    override fun visitIfThenElseSchema(schema: IfThenElseSchema): ValidationFailure? {
        val ifFailure = inPathSegment(Keyword.IF) { schema.ifSchema.accept(this) }
        return if (ifFailure == null) {
            inPathSegment(Keyword.THEN) {
                schema.thenSchema?.accept(this)
            }
        } else {
            inPathSegment(Keyword.ELSE) {
                schema.elseSchema?.accept(this)
            }
        }
    }

    override fun visitDependentSchemas(schema: DependentSchemasSchema): ValidationFailure? = inPathSegment(Keyword.DEPENDENT_SCHEMAS) {
            instance.maybeObject { obj ->
                val failures: MutableMap<String, ValidationFailure> = mutableMapOf()
                schema.dependentSchemas.forEach { propName, schema ->
                    if (obj[propName] != null) {
                        schema.accept(this)?.let { failures[propName] = it }
                    }
                }
                if (failures.isEmpty()) null else {
                    DependentSchemasValidationFailure(schema, instance, failures, dynamicPath())
                }
            }
        }

    override fun visitDependentRequiredSchema(schema: DependentRequiredSchema): ValidationFailure? = inPathSegment(Keyword.DEPENDENT_REQUIRED) {
        instance.maybeObject { obj ->
            val instanceKeys = obj.properties.keys.map { it.value }
            for (entry in schema.dependentRequired.entries) {
                if (instanceKeys.contains(entry.key)) {
                    val missingKeys = entry.value.filter { !instanceKeys.contains(it) }
                    if (missingKeys.isNotEmpty()) {
                        return@maybeObject DependentRequiredValidationFailure(entry.key, missingKeys.toSet(), schema, obj, dynamicPath())
                    }
                }
            }
            null
        }
    }

    override fun visitUnevaluatedItemsSchema(schema: UnevaluatedItemsSchema): ValidationFailure? = inPathSegment(Keyword.UNEVALUATED_ITEMS) {
        val instance = this.instance
        if (instance is MarkableJsonArray) {
            val failures = mutableMapOf<Int, ValidationFailure>()
            instance.unevaluatedItems().forEach { (index, item) ->
                withOtherInstance(item) {
                    schema.unevaluatedItemsSchema.accept(this)?.let { current ->
                        failures.put(index, current)
                    }
                }
                instance.markEvaluated(index)
            }
            if (failures.isNotEmpty()) {
                UnevaluatedItemsValidationFailure(failures, schema, instance, dynamicPath())
            } else null
        } else null
    }

    private val formatValidators: Map<String, FormatValidator> = mapOf(
        "date" to dateFormatValidator,
        "date-time" to dateTimeFormatValidator,
        "time" to timeFormatValidator,
        "duration" to durationFormatValidator,
        "uri" to uriFormatValidator,
        "email" to emailFormatValidator,
        "ipv4" to ipv4FormatValidator,
        "ipv6" to ipv6FormatValidator,
        "uuid" to uuidFormatValidator
    ) + config.additionalFormatValidators

    override fun visitFormatSchema(schema: FormatSchema): ValidationFailure? =
        if (validateFormat) {
            formatValidators[schema.format]
                ?.let { it(instance, schema) }
                ?.also { it.dynamicPath = dynamicPath() + Keyword.FORMAT }
        } else {
            null
        }

    override fun visitUnevaluatedPropertiesSchema(schema: UnevaluatedPropertiesSchema): ValidationFailure? = inPathSegment(Keyword.UNEVALUATED_PROPERTIES) {
        val instance = this.instance
        if (instance is MarkableJsonObject) {
            val failures = mutableMapOf<String, ValidationFailure>()
            instance.getUnevaluated().forEach { propName, value ->
                withOtherInstance(value) {
                    schema.unevaluatedPropertiesSchema.accept(this) ?.let { failures[propName] = it }
                }
                instance.markEvaluated(propName)
            }
            if (failures.isNotEmpty()) {
                UnevaluatedPropertiesValidationFailure(failures, schema, instance, dynamicPath())
            } else null
        } else null
    }

    override fun visitReadOnlySchema(readOnlySchema: ReadOnlySchema): ValidationFailure? {
        return if (config.readWriteContext != ReadWriteContext.WRITE)
            null
        else
            ReadOnlyValidationFailure(readOnlySchema, instance, dynamicPath() + Keyword.READ_ONLY)
    }

    override fun visitWriteOnlySchema(writeOnlySchema: WriteOnlySchema): ValidationFailure? {
        return if (config.readWriteContext != ReadWriteContext.READ)
            null
        else
            WriteOnlyValidationFailure(writeOnlySchema, instance, dynamicPath() + Keyword.WRITE_ONLY)
    }

    override fun accumulate(parent: Schema, previous: ValidationFailure?, current: ValidationFailure?): ValidationFailure? {
        if (previous === null) {
            return current
        }
        if (current === null) {
            return previous
        }
        return previous.join(parent, instance, current, dynamicPath())
    }
}
