package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.codegen.metadata.IndexColumnGenerationSpec
import entkt.codegen.metadata.findIndexHelperIneligibilityReason
import entkt.schema.EntSchema

/** An index declared with `by` asks for a named accessor, which only an index with equality helpers has. */
internal object NamedIndexEligibilityRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val reasons = mutableListOf<String>()
        val columnNameToColumn = IndexColumnGenerationSpec.allOf(schema).associateBy { column -> column.columnName }

        for (index in schema.indexes()) {
            val declarationName = index.declarationName ?: continue
            val ineligibilityReason = findIndexHelperIneligibilityReason(index, columnNameToColumn) ?: continue

            reasons.add(
                "Schema '${schema.entityName}': index '${index.name}' declared as '$declarationName' cannot " +
                    "generate a named accessor: $ineligibilityReason. Use `=` instead of `by` to declare the " +
                    "storage index without a named accessor.",
            )
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
