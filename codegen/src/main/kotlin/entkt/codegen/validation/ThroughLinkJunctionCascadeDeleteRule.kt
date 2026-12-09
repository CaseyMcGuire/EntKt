package entkt.codegen.validation

import entkt.codegen.apiName
import entkt.schema.EdgeKind
import entkt.schema.EntSchema
import entkt.schema.OnDelete

/** `throughLink` needs `OnDelete.CASCADE` declared on both of the junction's edges. */
internal object ThroughLinkJunctionCascadeDeleteRule : SchemaValidationRule.AcrossSchemas {
    override fun validate(schemas: List<EntSchema>): SchemaValidationResult {
        val reasons = mutableListOf<String>()

        for (junction in ThroughLinkJunction.findAll(schemas)) {
            for ((sideName, edge) in junction.sideNameToEdge) {
                val belongsTo = edge.kind as EdgeKind.BelongsTo
                if (belongsTo.onDelete == OnDelete.CASCADE) {
                    continue
                }

                reasons.add(
                    "${junction.description}: $sideName junction edge '${edge.apiName}' " +
                        "(storage '${edge.name}') has onDelete=" +
                        "${belongsTo.onDelete}; throughLink requires explicit OnDelete.CASCADE on " +
                        "both junction belongsTo edges. Add `.onDelete(OnDelete.CASCADE)` or " +
                        "model this relationship as throughEntity.",
                )
            }
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
