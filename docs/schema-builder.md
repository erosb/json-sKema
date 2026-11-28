
The library allows dynamic schema construction via its `SchemaBuilder` class. This is useful in cases when, instead of working with
static schemas or externally fed JSON Schemas, the application needs to create a schema instance at run-time, dynamically. This can
be done with a fluent API, demonstrated below:

[Complete source](https://github.com/erosb/json-sKema-examples/blob/master/src/main/java/com/github/erosb/jsonsKema/examples/SchemaBuilderDemo.java)

```java
import static com.github.erosb.jsonsKema.SchemaBuilder.*;
//...
typeObject()
    .property("myString", typeString()
        .minLength(2)
        .maxLength(50)
        .pattern("^[a-zA-Z ]*$")
    ).property("myInteger", typeInteger()
        .minimum(10)
        .maximum(20)
        .multipleOf(4)
    ).property("myObject", typeObject()
        .additionalProperties(falseSchema())
        .patternProperties(Map.of(
            "^[A-Z]{2}$", allOf(
                typeArray().items(typeNumber())
                    .prefixItems(List.of(typeBoolean(), typeBoolean())),
                typeArray().minContains(3, constSchema(new JsonNumber(1.5)))
            )
        ))
    )
```
