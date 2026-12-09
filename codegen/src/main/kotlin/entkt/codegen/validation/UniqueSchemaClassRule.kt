package entkt.codegen.validation

import entkt.schema.EntSchema

/** Edges are resolved by looking each schema up by its class, so a class can appear only once. */
internal object UniqueSchemaClassRule : SchemaValidationRule.AcrossSchemas {
    override fun validate(schemas: List<EntSchema>): SchemaValidationResult {
        val reasons = mutableListOf<String>()
        for ((schemaClass, instances) in schemas.groupBy { it::class }) {
            if (instances.size > 1) {
                reasons.add(
                    "Multiple schemas are instances of the same class '${schemaClass.simpleName}' — " +
                        "each schema class must appear exactly once",
                )
            }
        }
        return SchemaValidationResult.fromReasons(reasons)
    }
}
