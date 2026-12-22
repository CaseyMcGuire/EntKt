package entkt.codegen.validation

import entkt.codegen.manifest.GeneratedClassMemberManifestBuilder
import entkt.codegen.manifest.MemberCollision
import entkt.codegen.metadata.LinkTableEdge
import entkt.schema.EntSchema

/** A generated type cannot declare one member name twice. */
internal object UniqueGeneratedMemberNameRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val collisions = findMemberCollisions(schema)
        val reasons = collisions.map { collision -> collision.formatDiagnostic() }

        return SchemaValidationResult.fromReasons(reasons)
    }

    /** Every generated member name that [schema] would declare twice on one generated type. */
    private fun findMemberCollisions(schema: EntSchema): List<MemberCollision> {
        val linkTableEdges = LinkTableEdge.allOf(schema)
        val manifest = GeneratedClassMemberManifestBuilder.buildManifest(schema, linkTableEdges)
        return manifest.findCollisions()
    }
}
