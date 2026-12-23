package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.codegen.metadata.IndexPrefixNode
import entkt.schema.EntSchema

/**
 * Every stage after the first has a `query { ... }` entrypoint. An ordered column named `query` at
 * such a stage would add a range overload that also takes one lambda, so `stage.query { }` would
 * not resolve.
 */
internal object NoRangeColumnNamedQueryRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val reasons = mutableListOf<String>()
        val root = IndexPrefixNode.rootOf(schema) ?: return SchemaValidationResult.Valid

        for (node in root.findAllNodes()) {
            if (node.prefix.isEmpty()) {
                continue
            }

            val hasRangeColumnNamedQuery = node.rangeColumns.any { column -> column.propertyName == "query" }
            if (hasRangeColumnNamedQuery) {
                val prefixDescription = node.prefix.joinToString(", ") { column -> column.propertyName }

                reasons.add(
                    "Schema '${schema.entityName}': index helper for ordered column 'query' after prefix " +
                        "[$prefixDescription] collides with the generated `query { ... }` builder entrypoint: " +
                        "its range-block overload is an ambiguous single-lambda signature. Rename the indexed " +
                        "column or its generated column-ref property.",
                )
            }
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
