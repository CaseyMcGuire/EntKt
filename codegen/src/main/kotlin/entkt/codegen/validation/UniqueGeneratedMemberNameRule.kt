package entkt.codegen.validation

import entkt.codegen.manifest.GeneratedClassMemberManifestBuilder
import entkt.codegen.manifest.MemberCollision
import entkt.codegen.manifest.formatMemberCollisionDiagnostic
import entkt.codegen.metadata.helperEligibleM2MEdges
import entkt.schema.EntSchema

/** A generated type cannot declare one member name twice. */
internal object UniqueGeneratedMemberNameRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val collisions = findMemberCollisions(schema)
        val reasons = collisions.map { collision -> formatMemberCollisionDiagnostic(collision) }

        return SchemaValidationResult.fromReasons(reasons)
    }

    /** Every generated member name that [schema] would declare twice on one generated type. */
    private fun findMemberCollisions(schema: EntSchema): List<MemberCollision> {
        val helperEligibleEdges = helperEligibleM2MEdges(schema)
        val manifest = GeneratedClassMemberManifestBuilder.buildManifest(schema, helperEligibleEdges)
        return manifest.findCollisions()
    }
}
