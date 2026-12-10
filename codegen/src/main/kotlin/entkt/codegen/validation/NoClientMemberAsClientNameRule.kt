package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.schema.EntSchema

/** A schema's `clientName` becomes a property on the generated client, so it cannot be one the client already has. */
internal object NoClientMemberAsClientNameRule : SchemaValidationRule.PerSchema {
    /** Members the generated clients always declare. Kept in step with `ClientGenerator` by hand. */
    private val FIXED_CLIENT_MEMBERS: Set<String> = setOf(
        "SCHEMAS", "checkReadExecution", "checkTransactionRequirement", "config",
        "defaultRelationshipLocking", "defaultUpdateConsistency",
        "delegate", "driver", "entityInterceptors", "global", "hookClientScopeForInternalUse",
        "hooks", "hooksConfig", "interceptors", "interceptorsConfig", "mutations", "policies",
        "policiesConfig", "readOnlyClient", "recordTransactionMutationFailure",
        "transactionCoordinator",
        "transactionExecutionGuard", "transactionExecutionToken", "transactionRequirement",
        "withTransaction",
    )

    override fun validate(schema: EntSchema): SchemaValidationResult {
        if (schema.clientName !in FIXED_CLIENT_MEMBERS) {
            return SchemaValidationResult.Valid
        }
        return SchemaValidationResult.Invalid(
            listOf(
                "schema '${schema.entityName}' declares clientName = '${schema.clientName}', which collides " +
                    "with a fixed member of the generated client. Choose another clientName.",
            ),
        )
    }
}
