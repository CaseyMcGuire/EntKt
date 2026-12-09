package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.schema.EntSchema

/** Each schema needs its own entity name and its own table name. */
internal object UniqueSchemaNameRule : SchemaValidationRule.AcrossSchemas {
    override fun validate(schemas: List<EntSchema>): SchemaValidationResult {
        val reasons = mutableListOf<String>()
        val byName = schemas.groupBy { it.entityName }
        for ((name, group) in byName) {
            if (group.size > 1) {
                val tables = group.joinToString(", ") { it.tableName }
                reasons.add("Multiple schemas share the name '$name' (tables: $tables) — schema class names must be unique")
            }
        }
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
