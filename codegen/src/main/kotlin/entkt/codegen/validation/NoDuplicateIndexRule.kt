package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.schema.EdgeKind
import entkt.schema.EntSchema

/**
 * No index may be the same index as another on its table under a different name. A unique field
 * or a unique `belongsTo` already has a unique index on its column, so an explicit index like
 * that one repeats it.
 */
internal object NoDuplicateIndexRule : SchemaValidationRule.PerSchema {
    /** What an index is apart from its name. The migration differ tells indexes apart by the same parts. */
    private data class IndexDefinition(
        val columnNames: List<String>,
        val isUnique: Boolean,
        val whereClause: String? = null,
        val accessMethod: String? = null,
        val operatorClasses: List<String>? = null,
        val storageParameters: Map<String, String>? = null,
    )

    override fun validate(schema: EntSchema): SchemaValidationResult {
        val reasons = mutableListOf<String>()
        val seenDefinitions = mutableSetOf<IndexDefinition>()

        for (field in schema.fields()) {
            if (field.unique) {
                seenDefinitions.add(IndexDefinition(columnNames = listOf(field.name), isUnique = true))
            }
        }
        for (edge in schema.edges()) {
            val kind = edge.kind
            if (kind is EdgeKind.BelongsTo && kind.unique) {
                seenDefinitions.add(IndexDefinition(columnNames = listOf(kind.column), isUnique = true))
            }
        }

        for (index in schema.indexes()) {
            val definition = IndexDefinition(
                columnNames = index.fields,
                isUnique = index.unique,
                whereClause = index.where,
                accessMethod = index.using,
                operatorClasses = index.opclasses,
                storageParameters = index.with,
            )
            if (!seenDefinitions.add(definition)) {
                reasons.add(
                    "Schema '${schema.entityName}': index '${index.name}' has the same columns, uniqueness, " +
                        "where clause, access method, and operator classes as another index — duplicate " +
                        "semantic indexes are not allowed",
                )
            }
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
