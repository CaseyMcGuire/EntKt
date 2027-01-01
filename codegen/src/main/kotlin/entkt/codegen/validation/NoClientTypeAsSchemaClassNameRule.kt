package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.schema.EntSchema

/**
 * Each schema set gets the same client types, and a schema class generates an entity with the class's
 * name, so a schema class cannot be named after one of them.
 */
internal object NoClientTypeAsSchemaClassNameRule : SchemaValidationRule.PerSchema {
  /** The client types generated for every schema set. A test compares this list with the generated files. */
  private val RESERVED_CLIENT_TYPE_NAMES = setOf(
    "EntClient",
    "EntClientConfig",
    "EntClientHooks",
    "EntClientInterceptors",
    "EntClientPolicies",
    "ReadOnlyEntClient",
    "ReadWriteEntClient",
  )

  override fun validate(schema: EntSchema): SchemaValidationResult {
    if (schema.entityName !in RESERVED_CLIENT_TYPE_NAMES) {
      return SchemaValidationResult.Valid
    }
    return SchemaValidationResult.Invalid(
      listOf(
        "Schema '${schema.entityName}': the schema class name is the name of a generated client type. " +
          "Rename the schema class.",
      ),
    )
  }
}
