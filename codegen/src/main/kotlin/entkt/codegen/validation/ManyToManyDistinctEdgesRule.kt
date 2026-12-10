package entkt.codegen.validation

import entkt.codegen.apiName
import entkt.codegen.entityName
import entkt.schema.EdgeKind
import entkt.schema.EntSchema

/** A many-to-many edge's source and target edges must be two different edges of the junction. */
internal object ManyToManyDistinctEdgesRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val reasons = mutableListOf<String>()

        for (edge in schema.edges()) {
            val kind = edge.kind
            if (kind !is EdgeKind.ManyToMany) {
                continue
            }

            val through = kind.through
            if (through.sourceEdge == through.targetEdge) {
                reasons.add(
                    "Schema '${schema.entityName}': M2M edge \"${edge.apiName}\" (storage \"${edge.name}\"): " +
                        "sourceEdge and targetEdge resolved to the same junction edge \"${through.sourceEdge}\" on " +
                        "${through.junction.entityName} — the two refs must be distinct.",
                )
            }
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
