package entkt.codegen.validation

import entkt.codegen.apiName
import entkt.schema.Edge
import entkt.schema.EdgeKind
import entkt.schema.EntSchema
import entkt.schema.Field

/** A `belongsTo` edge whose foreign key is stored in a field the schema declares, with that field. */
internal class FieldBackedEdge(
    val edge: Edge,
    val kind: EdgeKind.BelongsTo,
    val backingField: Field,
) {
    /** Names the edge in a reason. */
    val description: String
        get() = "edge '${edge.apiName}' (storage '${edge.name}')"

    /** Names the backing field in a reason. */
    val backingFieldDescription: String
        get() = "backing field '${backingField.apiName}' (column '${backingField.name}')"

    companion object {
        /** Lists every edge of [schema] that is backed by one of its fields. */
        fun findAll(schema: EntSchema): List<FieldBackedEdge> {
            val fieldNameToField = schema.fields().associateBy { field -> field.name }
            val fieldBackedEdges = mutableListOf<FieldBackedEdge>()

            for (edge in schema.edges()) {
                val kind = edge.kind
                if (kind !is EdgeKind.BelongsTo) {
                    continue
                }

                val backingFieldName = kind.field ?: continue
                // ColumnMetadataRule reports an edge that names a field the schema does not declare.
                val backingField = fieldNameToField[backingFieldName] ?: continue

                fieldBackedEdges.add(FieldBackedEdge(edge, kind, backingField))
            }

            return fieldBackedEdges
        }
    }
}
