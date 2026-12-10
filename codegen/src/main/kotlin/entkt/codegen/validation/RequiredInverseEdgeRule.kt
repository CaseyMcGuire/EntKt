package entkt.codegen.validation

import entkt.codegen.apiName
import entkt.codegen.entityName
import entkt.codegen.metadata.findInverseBelongsToEdges
import entkt.schema.EdgeKind
import entkt.schema.EntSchema

/** A `hasMany` or `hasOne` edge is read through the `belongsTo` on its target that names it as its inverse. */
internal object RequiredInverseEdgeRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val reasons = mutableListOf<String>()

        for (edge in schema.edges()) {
            val kind = edge.kind
            if (kind !is EdgeKind.HasMany && kind !is EdgeKind.HasOne) {
                continue
            }

            if (findInverseBelongsToEdges(edge, schema).isEmpty()) {
                val sourceName = schema.entityName
                val targetName = edge.target.entityName

                reasons.add(
                    "Schema '$sourceName': edge '${edge.apiName}' (storage '${edge.name}') is a " +
                        "${kind::class.simpleName} edge, but no belongsTo edge on '$targetName' names it as its " +
                        "inverse. Add .inverse($sourceName::${edge.apiName}) to the belongsTo<$sourceName>(...) " +
                        "edge on '$targetName'.",
                )
            }
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
