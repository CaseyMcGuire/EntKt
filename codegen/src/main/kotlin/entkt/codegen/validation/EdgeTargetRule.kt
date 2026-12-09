package entkt.codegen.validation

import entkt.codegen.apiName
import entkt.codegen.entityName
import entkt.schema.EdgeKind
import entkt.schema.EntSchema

/**
 * An edge's target must be one of the schemas being validated. It is not when a schema that was
 * finalized earlier, alongside other instances, is passed in with fresh ones.
 */
internal object EdgeTargetRule : SchemaValidationRule.AcrossSchemas {
    override fun validate(schemas: List<EntSchema>): SchemaValidationResult {
        val reasons = mutableListOf<String>()
        val instanceSet = schemas.toSet()
        for (schema in schemas) {
            for (edge in schema.edges()) {
                if (edge.target !in instanceSet) {
                    reasons.add(
                        "Edge '${edge.apiName}' (storage '${edge.name}') on schema '${schema.entityName}' " +
                            "resolved to a target " +
                            "instance not in the current schema set — this typically means a " +
                            "pre-finalized schema was mixed with freshly-constructed peers. " +
                            "Pass all schemas unfinalized so they are finalized together.",
                    )
                }
                val m2m = edge.kind as? EdgeKind.ManyToMany
                if (m2m != null && m2m.through.junction !in instanceSet) {
                    reasons.add(
                        "Edge '${edge.apiName}' (storage '${edge.name}') on schema '${schema.entityName}' " +
                            "has a ManyToMany junction " +
                            "schema instance (table '${m2m.through.junction.tableName}') not in the " +
                            "current schema set — this typically means a pre-finalized schema was " +
                            "mixed with a freshly-constructed junction. Pass all schemas unfinalized " +
                            "so they are finalized together.",
                    )
                }
            }
        }
        return SchemaValidationResult.fromReasons(reasons)
    }
}
