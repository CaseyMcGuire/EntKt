package entkt.codegen.validation

import entkt.codegen.ANONYMOUS_SCHEMA_ERROR
import entkt.schema.EntSchema

/** An entity takes its name from its schema class, so that class cannot be anonymous. */
internal object NamedSchemaClassRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        if (schema::class.simpleName == null) {
            return SchemaValidationResult.Invalid(listOf(ANONYMOUS_SCHEMA_ERROR))
        }
        return SchemaValidationResult.Valid
    }
}
