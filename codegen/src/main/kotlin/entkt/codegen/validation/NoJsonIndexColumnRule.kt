package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.schema.EntSchema
import entkt.schema.FieldType

/** Whole-document equality and JSON indexes are deferred, so no index may include a JSON column. */
internal object NoJsonIndexColumnRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val reasons = mutableListOf<String>()
        val jsonColumnNames = mutableSetOf<String>()

        for (field in schema.fields()) {
            if (field.type == FieldType.JSON) {
                jsonColumnNames.add(field.name)
            }
        }

        for (index in schema.indexes()) {
            val jsonColumnName = index.fields.firstOrNull { columnName -> columnName in jsonColumnNames } ?: continue

            reasons.add(
                "Schema '${schema.entityName}': index '${index.name}' includes JSON column '$jsonColumnName'; " +
                    "JSON columns cannot be indexed",
            )
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
