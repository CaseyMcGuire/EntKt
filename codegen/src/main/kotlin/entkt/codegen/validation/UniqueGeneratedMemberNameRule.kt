package entkt.codegen.validation

import entkt.codegen.manifest.findMemberCollisions
import entkt.codegen.manifest.formatMemberCollisionDiagnostic
import entkt.schema.EntSchema

/** A generated type cannot declare one member name twice. */
internal object UniqueGeneratedMemberNameRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val collisions = findMemberCollisions(schema)
        val reasons = collisions.map { collision -> formatMemberCollisionDiagnostic(collision) }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
