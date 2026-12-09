package entkt.codegen.validation

import entkt.codegen.apiName
import entkt.schema.EdgeKind
import entkt.schema.EntSchema

/** `throughLink` needs both of the junction's edges to be non-null. */
internal object ThroughLinkJunctionRequiredEdgesRule : SchemaValidationRule.AcrossSchemas {
    override fun validate(schemas: List<EntSchema>): SchemaValidationResult {
        val reasons = mutableListOf<String>()

        for (junction in ThroughLinkJunction.findAll(schemas)) {
            for ((sideName, edge) in junction.sideNameToEdge) {
                val belongsTo = edge.kind as EdgeKind.BelongsTo
                if (belongsTo.required) {
                    continue
                }

                reasons.add(
                    "${junction.description}: $sideName junction edge '${edge.apiName}' " +
                        "(storage '${edge.name}') is nullable; " +
                        "throughLink requires both junction belongsTo edges to be non-null. " +
                        "Drop `.nullable()` on the junction, or model this relationship as throughEntity.",
                )
            }
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
