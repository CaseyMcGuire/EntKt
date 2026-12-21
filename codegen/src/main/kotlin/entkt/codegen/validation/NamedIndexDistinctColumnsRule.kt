package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.codegen.metadata.eligibleResolvedIndexes
import entkt.schema.EntSchema

/** A named index accessor takes one parameter per indexed column, so the index cannot list a column twice. */
internal object NamedIndexDistinctColumnsRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val reasons = mutableListOf<String>()

        for (index in eligibleResolvedIndexes(schema)) {
            val accessorName = index.declarationName ?: continue
            val parameterNames = index.columns.map { column -> column.propertyName }

            if (parameterNames.distinct().size != parameterNames.size) {
                reasons.add(
                    "Schema '${schema.entityName}': named index accessor '$accessorName' for index " +
                        "'${index.name}' would have duplicate parameters. A named accessor requires distinct " +
                        "indexed columns.",
                )
            }
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
