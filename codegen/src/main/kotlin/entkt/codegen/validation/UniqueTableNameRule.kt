package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.schema.EntSchema

/** Each schema needs a table of its own. */
internal object UniqueTableNameRule : SchemaValidationRule.AcrossSchemas {
    override fun validate(schemas: List<EntSchema>): SchemaValidationResult {
        val reasons = mutableListOf<String>()
        val byTable = schemas.groupBy { it.tableName }
        for ((table, group) in byTable) {
            if (group.size > 1) {
                val names = group.joinToString(", ") { it.entityName }
                reasons.add("Multiple schemas map to table '$table': $names")
            }
        }
        return SchemaValidationResult.fromReasons(reasons)
    }
}
