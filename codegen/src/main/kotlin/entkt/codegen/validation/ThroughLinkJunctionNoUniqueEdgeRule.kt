package entkt.codegen.validation

import entkt.codegen.apiName
import entkt.codegen.entityName
import entkt.schema.EdgeKind
import entkt.schema.EntSchema

/** A unique junction edge allows each endpoint one junction row, which makes the relationship one-to-one. */
internal object ThroughLinkJunctionNoUniqueEdgeRule : SchemaValidationRule.AcrossSchemas {
    override fun validate(schemas: List<EntSchema>): SchemaValidationResult {
        val reasons = mutableListOf<String>()

        for (junction in ThroughLinkJunction.findAll(schemas)) {
            for ((sideName, edge) in junction.sideNameToEdge) {
                val belongsTo = edge.kind as EdgeKind.BelongsTo
                if (!belongsTo.unique) {
                    continue
                }

                reasons.add(
                    "${junction.description}: $sideName junction edge '${edge.apiName}' " +
                        "(storage '${edge.name}') declares `.uniqueIndex()`; this " +
                        "constrains each ${edge.target.entityName} " +
                        "to at most one junction row, turning the relationship into 1:1 and breaking " +
                        "M2M helper semantics. Drop `.uniqueIndex()` (the composite unique pair " +
                        "index already enforces pair uniqueness) or model this " +
                        "relationship as throughEntity / hasOne+belongsTo.",
                )
            }
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
