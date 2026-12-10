package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.schema.EdgeKind
import entkt.schema.EntSchema

/**
 * A many-to-many edge's source edge must target the schema that declares the many-to-many edge,
 * and its target edge the schema that the many-to-many edge targets.
 */
internal object ManyToManyJunctionEdgeTargetRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val reasons = mutableListOf<String>()

        for (edge in schema.edges()) {
            val kind = edge.kind
            if (kind !is EdgeKind.ManyToMany) {
                continue
            }

            val through = kind.through
            val junctionName = through.junction.entityName
            val junctionEdges = through.junction.edges()
            val sourceEdge = junctionEdges.first { junctionEdge -> junctionEdge.name == through.sourceEdge }
            val targetEdge = junctionEdges.first { junctionEdge -> junctionEdge.name == through.targetEdge }

            if (sourceEdge.target !== schema) {
                reasons.add(
                    "Schema '${schema.entityName}': manyToMany edge '${edge.name}': sourceEdge '${sourceEdge.name}' " +
                        "on $junctionName targets ${sourceEdge.target.entityName}, not the declaring schema " +
                        "${schema.entityName} — pass the junction belongsTo that points back at the schema " +
                        "declaring this manyToMany.",
                )
            }
            if (targetEdge.target !== edge.target) {
                reasons.add(
                    "Schema '${schema.entityName}': manyToMany edge '${edge.name}': targetEdge '${targetEdge.name}' " +
                        "on $junctionName targets ${targetEdge.target.entityName}, not the M2M target " +
                        "${edge.target.entityName} — pass the junction belongsTo that points at the " +
                        "manyToMany<Target> type parameter.",
                )
            }
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
