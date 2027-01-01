package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.schema.EntSchema

/**
 * A schema's `clientName` becomes a member of the generated client and of its hooks, policies and
 * interceptors classes, so it cannot be a name one of those classes already declares.
 */
internal object NoClientMemberAsClientNameRule : SchemaValidationRule.PerSchema {
  /**
   * Members that `EntClient`, `EntClientConfig`, `EntClientHooks`, `EntClientPolicies` and
   * `EntClientInterceptors` always declare, or that `EntClient` inherits from the runtime's
   * `AbstractEntClient`. A test compares this list with those classes.
   */
  private val FIXED_CLIENT_MEMBERS: Set<String> = setOf(
    "buildTransactionClient", "checkReadExecution", "config", "configuration", "deepCopy",
    "defaultRelationshipLocking", "defaultUpdateConsistency",
    "driver", "entityInterceptors", "evaluate", "global",
    "hooks", "hooksConfig", "interceptors", "interceptorsConfig", "mutationExecutor", "policies",
    "policiesConfig", "transactionBinding", "transactionRequirement",
    "withTransaction",
  )

  override fun validate(schema: EntSchema): SchemaValidationResult {
    if (schema.clientName !in FIXED_CLIENT_MEMBERS) {
      return SchemaValidationResult.Valid
    }
    return SchemaValidationResult.Invalid(
      listOf(
        "Schema '${schema.entityName}': clientName = '${schema.clientName}' collides with a fixed member " +
          "of the generated client. Choose another clientName.",
      ),
    )
  }
}
