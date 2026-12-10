package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.schema.EntSchema

/** Generated code writes some Kotlin declarations without an import, so a schema class cannot be named after one. */
internal object NoKotlinTypeAsSchemaClassNameRule : SchemaValidationRule.PerSchema {
    /**
     * Kotlin names that generated code may write without an import. Generated files share a
     * package with the entity classes, and a same-package class outranks Kotlin's default
     * imports, so an entity named `Int` would shadow `kotlin.Int` there and the output would not
     * compile. The set is deliberately wider than what generated code writes today: rejecting a
     * name costs a rename, missing one costs compiler errors in generated code.
     * [entkt.codegen.EntGenerator] rejects the same names for the viewer type.
     */
    internal val SHADOWABLE_KOTLIN_NAMES = setOf(
        "Any", "Boolean", "Byte", "ByteArray", "Char", "Comparable", "Double",
        "Exception", "Float", "IllegalArgumentException", "IllegalStateException",
        "Int", "JvmOverloads", "List", "Long", "Map", "MutableList", "MutableMap",
        "MutableSet", "Nothing", "OptIn", "Pair", "Regex", "RegexOption", "Set",
        "Short", "String", "Suppress", "Throwable", "Unit",
    )

    override fun validate(schema: EntSchema): SchemaValidationResult {
        if (schema.entityName !in SHADOWABLE_KOTLIN_NAMES) {
            return SchemaValidationResult.Valid
        }
        return SchemaValidationResult.Invalid(
            listOf(
                "Schema '${schema.entityName}': the schema class is named after the Kotlin declaration " +
                    "'${schema.entityName}', which generated sources in the same package reference through " +
                    "default imports; the entity class would shadow it and make the generated code " +
                    "uncompilable. Rename the schema class.",
            ),
        )
    }
}
