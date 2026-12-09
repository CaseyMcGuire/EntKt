package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.schema.EntSchema

/** An entity takes its name from its schema class, so two schema classes cannot share a name. */
internal object UniqueEntityNameRule : SchemaValidationRule.AcrossSchemas {
    override fun validate(schemas: List<EntSchema>): SchemaValidationResult {
        val reasons = mutableListOf<String>()
        val byName = schemas.groupBy { it.entityName }
        for ((name, group) in byName) {
            if (group.size > 1) {
                val tables = group.joinToString(", ") { it.tableName }
                reasons.add("Multiple schemas share the name '$name' (tables: $tables) — schema class names must be unique")
            }
        }
        return SchemaValidationResult.fromReasons(reasons)
    }
}
