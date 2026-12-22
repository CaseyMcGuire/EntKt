package entkt.codegen.metadata

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.asTypeName
import entkt.runtime.driver.IdStrategy
import entkt.schema.EntId
import entkt.schema.Field
import entkt.schema.FieldType

fun FieldType.toTypeName(): TypeName = when (this) {
    FieldType.STRING -> String::class.asTypeName()
    FieldType.BOOL -> Boolean::class.asTypeName()
    FieldType.INT -> Int::class.asTypeName()
    FieldType.LONG -> Long::class.asTypeName()
    FieldType.FLOAT -> Float::class.asTypeName()
    FieldType.DOUBLE -> Double::class.asTypeName()
    FieldType.INSTANT -> ClassName("java.time", "Instant")
    FieldType.DATE -> ClassName("java.time", "LocalDate")
    FieldType.UUID -> ClassName("java.util", "UUID")
    FieldType.BYTES -> ClassName("entkt.types", "Bytes")
    FieldType.ENUM -> String::class.asTypeName()
    // The generated entity property + fromRow cast use the PgVector value type;
    // the driver owns decode (returns PgVector), so no per-field conversion.
    FieldType.PGVECTOR -> ClassName("entkt.postgres.vector", "PgVector")
    // JSON's property type is the supplied @Serializable type, resolved from
    // Field.jsonType in resolvedTypeName() (like ENUM) — never via this map.
    FieldType.JSON -> error("JSON field type is resolved from jsonType via resolvedTypeName(), not this map")
}

/**
 * Returns the Kotlin type for a field. For enum fields, this returns the
 * actual enum class name instead of `String`.
 */
fun Field.resolvedTypeName(): TypeName {
    if (type == FieldType.ENUM) {
        val klass = enumClass
            ?: error("Enum field '${name}' must have an enumClass — use enum<E>(\"$name\")")
        val qualifiedName = klass.qualifiedName
            ?: error("Enum class ${klass.simpleName} must have a qualified name")
        return ClassName.bestGuess(qualifiedName)
    }
    // JSON fields expose the supplied @Serializable type (like enum's actual
    // type), resolved from jsonType with type arguments intact — so
    // json<List<Rect>>("rects") emits List<Rect>, not a raw List.
    if (type == FieldType.JSON) {
        val jsonType = jsonType
            ?: error("JSON field '${name}' must have a jsonType — use json<X>(\"$name\")")
        return jsonType.asTypeName()
    }
    return type.toTypeName()
}

/**
 * The [IdStrategy] that matches this id declaration. UUIDs are minted by the generated `save()`;
 * numeric ids with `autoIncrement` are assigned by the driver; everything else forces the caller
 * to supply an id.
 */
internal fun EntId.toIdStrategy(): IdStrategy = when {
    type == FieldType.UUID -> IdStrategy.CLIENT_UUID
    type == FieldType.INT && autoIncrement -> IdStrategy.AUTO_INT
    type == FieldType.LONG && autoIncrement -> IdStrategy.AUTO_LONG
    else -> IdStrategy.EXPLICIT
}
