package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.schema.EntSchema

/** The generated client file declares its capability types, so a schema class cannot be named after one. */
internal object NoClientTypeAsSchemaClassNameRule : SchemaValidationRule.PerSchema {
    private val RESERVED_CLIENT_TYPE_NAMES = setOf("EntTransactionClient", "EntClientScope")

    override fun validate(schema: EntSchema): SchemaValidationResult {
        if (schema.entityName !in RESERVED_CLIENT_TYPE_NAMES) {
            return SchemaValidationResult.Valid
        }
        return SchemaValidationResult.Invalid(
            listOf(
                "Schema '${schema.entityName}': the schema class name collides with a reserved generated client " +
                    "capability type",
            ),
        )
    }
}
