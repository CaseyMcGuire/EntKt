package entkt.codegen.validation

import entkt.codegen.metadata.resolveEdgeJoin
import entkt.codegen.metadata.resolveM2MEdgeJoin
import entkt.schema.EdgeKind
import entkt.schema.EntSchema

/** Resolves each edge's join only to report the ones that cannot be resolved. */
internal object EdgeJoinRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val reasons = mutableListOf<String>()
        for (edge in schema.edges()) {
            try {
                if (edge.kind is EdgeKind.ManyToMany) {
                    resolveM2MEdgeJoin(edge, schema)
                } else {
                    resolveEdgeJoin(edge, schema)
                }
            } catch (e: Exception) {
                reasons.add(e.message ?: e.toString())
            }
        }
        return SchemaValidationResult.fromReasons(reasons)
    }
}
