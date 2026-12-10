package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.schema.EntSchema

/** A field that stores an edge's foreign key must have the type of the target's id. */
internal object BackingFieldTypeRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val reasons = mutableListOf<String>()

        for (fieldBackedEdge in FieldBackedEdge.findAll(schema)) {
            val backingField = fieldBackedEdge.backingField
            val targetIdType = fieldBackedEdge.edge.target.id.type

            if (backingField.type != targetIdType) {
                reasons.add(
                    "Schema '${schema.entityName}': ${fieldBackedEdge.description} references " +
                        ".field(\"${backingField.name}\") of type ${backingField.type} but target entity's id type " +
                        "is $targetIdType",
                )
            }
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
