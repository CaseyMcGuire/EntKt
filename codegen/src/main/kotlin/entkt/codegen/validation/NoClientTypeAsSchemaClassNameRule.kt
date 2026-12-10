package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.schema.EntSchema

internal object NoClientTypeAsSchemaClassNameRule : SchemaValidationRule.PerSchema {
    /** The generated client file declares these types, so a schema class cannot use their names. */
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
