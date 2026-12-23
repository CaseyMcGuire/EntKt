package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.codegen.metadata.IndexPrefixNode
import entkt.schema.EntSchema

/** Each column that can follow an index stage becomes a method on it, so two columns cannot share a property name. */
internal object UniqueIndexStageMethodNameRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val reasons = mutableListOf<String>()
        val root = IndexPrefixNode.rootOf(schema) ?: return SchemaValidationResult.Valid

        for (node in root.findAllNodes()) {
            val nextColumns = node.children.map { child -> child.column }
            val methodNameToColumns = nextColumns.groupBy { column -> column.propertyName }

            for ((methodName, columns) in methodNameToColumns) {
                val columnNames = columns.map { column -> column.columnName }.distinct()

                if (columnNames.size > 1) {
                    reasons.add(
                        "Schema '${schema.entityName}': index helper name collision on '$methodName': indexed " +
                            "columns $columnNames would both generate the same stage method at the same index " +
                            "prefix. Rename one of the columns or its generated column-ref property.",
                    )
                }
            }
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
