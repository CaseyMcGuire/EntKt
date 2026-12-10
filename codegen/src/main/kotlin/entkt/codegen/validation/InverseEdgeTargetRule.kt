package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.codegen.metadata.findInverseEdge
import entkt.schema.EdgeKind
import entkt.schema.EntSchema

/** The edge a `belongsTo` names with `.inverse(...)` must target the schema that declares the `belongsTo`. */
internal object InverseEdgeTargetRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val reasons = mutableListOf<String>()

        for (edge in schema.edges()) {
            if (edge.kind !is EdgeKind.BelongsTo) {
                continue
            }

            val inverseEdge = findInverseEdge(edge, schema) ?: continue
            if (inverseEdge.target !== schema) {
                reasons.add(
                    "Schema '${schema.entityName}': edge '${edge.name}': inverse edge '${inverseEdge.name}' targets " +
                        "${inverseEdge.target.entityName}, not the owning schema ${schema.entityName}",
                )
            }
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
