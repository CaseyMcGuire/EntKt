package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.codegen.metadata.findInverseEdge
import entkt.schema.EdgeKind
import entkt.schema.EntSchema

/** A `belongsTo` has a unique index exactly when the edge it names with `.inverse(...)` is a `hasOne`. */
internal object InverseEdgeUniquenessRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val reasons = mutableListOf<String>()

        for (edge in schema.edges()) {
            val kind = edge.kind
            if (kind !is EdgeKind.BelongsTo) {
                continue
            }

            val inverseEdge = findInverseEdge(edge, schema) ?: continue
            if (inverseEdge.kind is EdgeKind.HasOne && !kind.unique) {
                reasons.add(
                    "Schema '${schema.entityName}': edge '${edge.name}': inverse edge '${inverseEdge.name}' is " +
                        "hasOne, so this belongsTo must have .uniqueIndex()",
                )
            }
            if (inverseEdge.kind is EdgeKind.HasMany && kind.unique) {
                reasons.add(
                    "Schema '${schema.entityName}': edge '${edge.name}': belongsTo has .uniqueIndex() but inverse " +
                        "edge '${inverseEdge.name}' is hasMany — use hasOne on the inverse or remove " +
                        ".uniqueIndex() from the belongsTo",
                )
            }
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
