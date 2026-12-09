package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.schema.EntSchema

/** Two schemas with one `clientName` would declare the same property twice on every generated client. */
internal object UniqueClientNameRule : SchemaValidationRule.AcrossSchemas {
    override fun validate(schemas: List<EntSchema>): SchemaValidationResult {
        val reasons = mutableListOf<String>()
        for ((prop, group) in schemas.groupBy { it.clientName }.filterValues { it.size > 1 }) {
            reasons.add(
                "schemas ${group.joinToString(", ") { "'${it.entityName}'" }} all declare " +
                    "clientName = '$prop'",
            )
        }
        return SchemaValidationResult.fromReasons(reasons)
    }
}
