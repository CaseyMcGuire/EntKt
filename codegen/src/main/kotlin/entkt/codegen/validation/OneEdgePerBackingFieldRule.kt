package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.schema.EntSchema

/** A field can store the foreign key of one edge only. */
internal object OneEdgePerBackingFieldRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val reasons = mutableListOf<String>()
        val fieldNameToFirstEdge = mutableMapOf<String, FieldBackedEdge>()

        for (fieldBackedEdge in FieldBackedEdge.findAll(schema)) {
            val fieldName = fieldBackedEdge.backingField.name
            val firstEdge = fieldNameToFirstEdge.putIfAbsent(fieldName, fieldBackedEdge) ?: continue

            reasons.add(
                "Schema '${schema.entityName}': field '$fieldName' is used as the backing field for both " +
                    "${firstEdge.description} and ${fieldBackedEdge.description} — each backing field can only " +
                    "be used by one edge",
            )
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
