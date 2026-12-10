package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.schema.EntSchema

/**
 * The primary key already indexes the id on its own. An index on only the id differs from it only
 * when it is partial, because it then covers fewer rows.
 */
internal object NoIdOnlyIndexRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val reasons = mutableListOf<String>()
        val idColumnName = schema.id.fieldName
        val idAloneColumnNames = listOf(idColumnName)

        // An index on a field that took the id's column name looks like one on the id. The
        // column check reports that field, so this rule says nothing about its schema.
        val isIdColumnNameTakenByField = schema.fields().any { field -> field.name == idColumnName }
        if (isIdColumnNameTakenByField) {
            return SchemaValidationResult.Valid
        }

        for (index in schema.indexes()) {
            if (index.fields == idAloneColumnNames && index.where == null) {
                reasons.add(
                    "Schema '${schema.entityName}': index '${index.name}' covers only the id, which the primary " +
                        "key already indexes. Add another column, or make the index partial with .where(...)",
                )
            }
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
