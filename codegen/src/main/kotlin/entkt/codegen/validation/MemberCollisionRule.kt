package entkt.codegen.validation

import entkt.codegen.manifest.findMemberCollisions
import entkt.codegen.manifest.formatMemberCollisionDiagnostic
import entkt.schema.EntSchema

/** A generated type cannot declare one member name twice. */
internal object MemberCollisionRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        try {
            val collisions = findMemberCollisions(schema)
            return SchemaValidationResult.fromReasons(collisions.map { collision -> formatMemberCollisionDiagnostic(collision) })
        } catch (e: Exception) {
            return SchemaValidationResult.Invalid(listOf(e.message ?: e.toString()))
        }
    }
}
