package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.schema.EntSchema

/** An index needs at least one column. */
internal object NoEmptyIndexRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val reasons = mutableListOf<String>()

        for (index in schema.indexes()) {
            if (index.fields.isEmpty()) {
                reasons.add("Schema '${schema.entityName}': index '${index.name}' must have at least one field")
            }
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
