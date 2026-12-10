package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.schema.EdgeKind
import entkt.schema.EntSchema

/**
 * A table's columns are its id, its fields, and the foreign key of each `belongsTo` that is not
 * backed by a field. No two of them may share a name.
 */
internal object UniqueColumnNameRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val reasons = mutableListOf<String>()
        val columnNames = mutableListOf(schema.id.fieldName)

        for (field in schema.fields()) {
            columnNames.add(field.name)
        }
        for (edge in schema.edges()) {
            val kind = edge.kind
            if (kind is EdgeKind.BelongsTo && kind.field == null) {
                columnNames.add(kind.column)
            }
        }

        val seenColumnNames = mutableSetOf<String>()
        for (columnName in columnNames) {
            val isRepeated = !seenColumnNames.add(columnName)
            if (isRepeated) {
                reasons.add(
                    "Schema '${schema.entityName}': column '$columnName' appears more than once — " +
                        "physical column names must be unique per entity",
                )
            }
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
