package entkt.codegen.validation

import entkt.codegen.apiName
import entkt.codegen.entityName
import entkt.schema.EdgeKind
import entkt.schema.EntSchema
import entkt.schema.ManyToManyThrough

/**
 * Two many-to-many declarations may share a junction and edge pair only as the two sides of one
 * relationship: both `throughLink` or both `throughEntity`, with the source and target edges
 * swapped.
 */
internal object ManyToManyOrientationRule : SchemaValidationRule.AcrossSchemas {
    override fun validate(schemas: List<EntSchema>): SchemaValidationResult {
        data class M2MDecl(
            val declaringSchema: String,
            val edgeName: String,
            val edgeApiName: String,
            val junctionName: String,
            val sourceEdge: String,
            val targetEdge: String,
            val mode: String, // "throughLink" or "throughEntity"
        )

        fun canonicalKey(d: M2MDecl): ManyToManyRelationshipKey =
            ManyToManyRelationshipKey(d.junctionName, setOf(d.sourceEdge, d.targetEdge))

        val declarations = mutableListOf<M2MDecl>()
        for (schema in schemas) {
            for (edge in schema.edges()) {
                val m2m = edge.kind as? EdgeKind.ManyToMany ?: continue
                val through = m2m.through
                val junctionName = through.junction.entityName
                val mode = when (through) {
                    is ManyToManyThrough.LinkTable -> "throughLink"
                    is ManyToManyThrough.ThroughEntity -> "throughEntity"
                }
                declarations += M2MDecl(
                    declaringSchema = schema.entityName,
                    edgeName = edge.name,
                    edgeApiName = edge.apiName,
                    junctionName = junctionName,
                    sourceEdge = through.sourceEdge,
                    targetEdge = through.targetEdge,
                    mode = mode,
                )
            }
        }

        val reasons = mutableListOf<String>()
        val byCanonical = declarations.groupBy { canonicalKey(it) }
        for ((_, group) in byCanonical) {
            if (group.size < 2) continue

            val modes = group.map { it.mode }.toSet()
            if (modes.size > 1) {
                val descriptions = group.joinToString(", ") {
                    "${it.mode} on '${it.declaringSchema}.${it.edgeApiName}' " +
                        "(storage '${it.edgeName}'; junction edges ${it.sourceEdge}, ${it.targetEdge})"
                }
                reasons.add(
                    "Mixed M2M write models for the same canonical relationship over junction " +
                        "'${group[0].junctionName}' with edge pair {${group[0].sourceEdge}, ${group[0].targetEdge}}: " +
                        "$descriptions. The same junction edge pair must be modelled consistently — " +
                        "both sides as throughLink (pair-swapped) or both as throughEntity, not one of each.",
                )
                continue
            }

            // Three or more declarations always repeat an orientation, so this rejects them too.
            val byOrientation = group.groupBy { it.sourceEdge to it.targetEdge }
            for ((orientation, sameOrientation) in byOrientation) {
                if (sameOrientation.size < 2) continue
                val descriptions = sameOrientation.joinToString(", ") {
                    "'${it.declaringSchema}.${it.edgeApiName}' (storage '${it.edgeName}')"
                }
                reasons.add(
                    "Same-orientation alias M2M declarations on junction '${group[0].junctionName}' " +
                        "with orientation key (${orientation.first}, ${orientation.second}): $descriptions. " +
                        "Two declarations over one junction must be pair-swapped (the two endpoints, " +
                        "one (source, target) and the other (target, source)); multiple declarations " +
                        "sharing the same (sourceEdge, targetEdge) alias the same relationship and " +
                        "direction and aren't supported.",
                )
            }
        }
        return SchemaValidationResult.fromReasons(reasons)
    }
}
