package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.schema.EntSchema

/** A field that stores an edge's foreign key must be nullable exactly when the edge is. */
internal object BackingFieldNullabilityRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val reasons = mutableListOf<String>()

        for (fieldBackedEdge in FieldBackedEdge.findAll(schema)) {
            val isEdgeRequired = fieldBackedEdge.kind.required
            val isFieldNullable = fieldBackedEdge.backingField.nullable

            if (isEdgeRequired && isFieldNullable) {
                reasons.add(
                    "Schema '${schema.entityName}': ${fieldBackedEdge.description} is required but its " +
                        "${fieldBackedEdge.backingFieldDescription} is nullable — a required edge needs a " +
                        "non-nullable backing field",
                )
            }
            if (!isEdgeRequired && !isFieldNullable) {
                reasons.add(
                    "Schema '${schema.entityName}': ${fieldBackedEdge.description} is nullable but its " +
                        "${fieldBackedEdge.backingFieldDescription} is non-null — a nullable edge needs a " +
                        "nullable backing field (add .nullable() to the field declaration)",
                )
            }
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
