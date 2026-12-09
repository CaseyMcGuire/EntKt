package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.schema.EntSchema

/** These checks span schemas, so they cannot live in the per-schema generated-member manifest. */
internal object ClientNameRule : SchemaValidationRule.AcrossSchemas {
    /**
     * Members the generated clients always declare. A schema's `clientName` becomes a property
     * on `EntClient`, so it cannot be one of these. Kept in step with `ClientGenerator` by hand.
     */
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

    override fun validate(schemas: List<EntSchema>): SchemaValidationResult {
        val reasons = mutableListOf<String>()
        for (schema in schemas.filter { it.clientName in FIXED_CLIENT_MEMBERS }) {
            reasons.add(
                "schema '${schema.entityName}' declares clientName = '${schema.clientName}', which collides " +
                    "with a fixed member of the generated client. Choose another clientName.",
            )
        }

        // Two schemas with one clientName would declare the same property twice on every generated client.
        for ((prop, group) in schemas.groupBy { it.clientName }.filterValues { it.size > 1 }) {
            reasons.add(
                "schemas ${group.joinToString(", ") { "'${it.entityName}'" }} all declare " +
                    "clientName = '$prop'",
            )
        }
        return SchemaValidationResult.fromReasons(reasons)
    }
}
