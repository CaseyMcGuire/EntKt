package entkt.codegen.validation

import entkt.codegen.EntitySchemaBuilder
import entkt.codegen.entityName
import entkt.codegen.normalizeIdentifier
import entkt.runtime.driver.findConstraintNameClashes
import entkt.schema.EntSchema

/** A table's primary key, foreign keys and required `hasOne` reverse keys cannot share a constraint name. */
internal object UniqueConstraintNameRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val entitySchema = EntitySchemaBuilder.buildEntitySchema(schema)
        val clashes = entitySchema.findConstraintNameClashes(::normalizeIdentifier)
        val reasons = clashes.map { clash -> "Schema '${schema.entityName}': $clash" }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
