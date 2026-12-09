package entkt.codegen.validation

import entkt.codegen.buildEntitySchema
import entkt.codegen.entityName
import entkt.codegen.normalizeIdentifier
import entkt.runtime.driver.findConstraintNameClashes
import entkt.schema.EntSchema

/** Constraint names are checked on the entity schema that the migration path builds. */
internal object ConstraintNameRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        try {
            val entitySchema = buildEntitySchema(schema.entityName, schema)
            val clashes = entitySchema.findConstraintNameClashes(::normalizeIdentifier)
            return SchemaValidationResult.fromReasons(clashes.map { clash -> "${schema.entityName}: $clash" })
        } catch (e: Exception) {
            return SchemaValidationResult.Invalid(listOf(e.message ?: e.toString()))
        }
    }
}
