package entkt.codegen.validation

import entkt.codegen.buildEntitySchema
import entkt.codegen.entityName
import entkt.codegen.normalizeIdentifier
import entkt.runtime.driver.findConstraintNameClashes
import entkt.schema.EntSchema

/** Constraint names are checked on the entity schema that the migration path builds. */
internal object UniqueConstraintNameRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val entitySchema = buildEntitySchema(schema)
        val clashes = entitySchema.findConstraintNameClashes(::normalizeIdentifier)
        val reasons = clashes.map { clash -> "Schema '${schema.entityName}': $clash" }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
