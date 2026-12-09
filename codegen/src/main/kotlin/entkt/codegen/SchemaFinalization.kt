package entkt.codegen

import entkt.schema.EntSchema
import kotlin.reflect.KClass

/**
 * Finalizes the schemas that are not finalized yet, which links each edge to its target.
 * Returns the errors that stopped it.
 */
internal fun finalizeSchemas(schemas: List<EntSchema>): List<String> {
    val duplicateClassErrors = mutableListOf<String>()
    for ((schemaClass, instances) in schemas.groupBy { it::class }) {
        if (instances.size > 1) {
            duplicateClassErrors.add(
                "Multiple schemas are instances of the same class '${schemaClass.simpleName}' — " +
                    "each schema class must appear exactly once",
            )
        }
    }
    if (duplicateClassErrors.isNotEmpty()) {
        return duplicateClassErrors
    }

    val registry: Map<KClass<out EntSchema>, EntSchema> = schemas.associate { it::class to it }
    for (schema in schemas) {
        if (schema.isFinalized) {
            continue
        }
        try {
            schema.finalize(registry)
        } catch (e: Exception) {
            // A failed finalization leaves the schemas half-linked, so the rest are not attempted.
            return listOf(e.message ?: e.toString())
        }
    }
    return emptyList()
}
