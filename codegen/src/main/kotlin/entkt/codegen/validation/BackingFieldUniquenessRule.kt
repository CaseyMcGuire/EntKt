package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.schema.EntSchema

/** A unique field makes the relationship one-to-one, so the edge it backs must say so too. */
internal object BackingFieldUniquenessRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val reasons = mutableListOf<String>()

        for (fieldBackedEdge in FieldBackedEdge.findAll(schema)) {
            if (fieldBackedEdge.backingField.unique && !fieldBackedEdge.kind.unique) {
                reasons.add(
                    "Schema '${schema.entityName}': ${fieldBackedEdge.description} does not declare " +
                        ".uniqueIndex() but its ${fieldBackedEdge.backingFieldDescription} has a unique index — " +
                        "add .uniqueIndex() to the edge or remove .uniqueIndex() from the field",
                )
            }
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
