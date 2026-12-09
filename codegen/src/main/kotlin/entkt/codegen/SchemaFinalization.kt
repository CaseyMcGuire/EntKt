package entkt.codegen

import entkt.schema.EntSchema
import kotlin.reflect.KClass

/**
 * Finalize all schemas in the list if they haven't been finalized yet,
 * then run every cross-schema validation check. This is a no-op for
 * finalization when schemas were already finalized (e.g. by
 * [SchemaInspector.validate]), but the validation checks always run.
 */
internal fun ensureFinalized(schemas: List<EntSchema>) {
    finalizeSchemas(schemas)
    SchemaValidator.validateSchemaGraphOrThrow(schemas)
}

/**
 * Reject duplicate schema classes, build the registry, and finalize
 * any schemas that haven't been finalized yet.
 */
private fun finalizeSchemas(schemas: List<EntSchema>) {
    val byClass = schemas.groupBy { it::class }
    for ((klass, group) in byClass) {
        if (group.size > 1) {
            error(
                "Multiple schemas are instances of the same class '${klass.simpleName}' — " +
                    "each schema class must appear exactly once",
            )
        }
    }
    if (schemas.any { !it.isFinalized }) {
        val registry: Map<KClass<out EntSchema>, EntSchema> =
            schemas.associate { it::class to it }
        for (schema in schemas) {
            if (!schema.isFinalized) {
                schema.finalize(registry)
            }
        }
    }
}
