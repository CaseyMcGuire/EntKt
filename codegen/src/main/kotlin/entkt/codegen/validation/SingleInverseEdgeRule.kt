package entkt.codegen.validation

import entkt.codegen.apiName
import entkt.codegen.entityName
import entkt.codegen.metadata.findInverseBelongsToEdges
import entkt.schema.EdgeKind
import entkt.schema.EntSchema

/** Only one `belongsTo` on the target may name a `hasMany` or `hasOne` edge as its inverse. */
internal object SingleInverseEdgeRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val reasons = mutableListOf<String>()

        for (edge in schema.edges()) {
            val kind = edge.kind
            if (kind !is EdgeKind.HasMany && kind !is EdgeKind.HasOne) {
                continue
            }

            val inverseEdges = findInverseBelongsToEdges(edge, schema)
            if (inverseEdges.size > 1) {
                val inverseEdgeNames = inverseEdges.joinToString(", ") { inverseEdge ->
                    "'${inverseEdge.apiName}' (storage '${inverseEdge.name}')"
                }
                reasons.add(
                    "Schema '${schema.entityName}': edge '${edge.apiName}' (storage '${edge.name}') has " +
                        "${inverseEdges.size} inverse edges ($inverseEdgeNames) that declare an inverse to " +
                        "'${edge.apiName}' — this is ambiguous. Use distinct .inverse() values or remove duplicates",
                )
            }
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
