package entkt.codegen.metadata

import entkt.codegen.apiName
import entkt.codegen.entityName
import entkt.codegen.generatedStem
import entkt.schema.Edge
import entkt.schema.EdgeKind
import entkt.schema.EntSchema

/**
 * What the generators need to generate one edge of an entity, worked out once from its schema.
 * A null [join] means the edge gets no eager loading, and a null [inverse] means a direct edge gets
 * no `queryX()` traversal.
 */
internal class EdgeGenerationSpec private constructor(
    val edge: Edge,
    /** The target schema's entity name. */
    val targetName: String,
    /** The simple name of the edge's generated descriptor, such as `UserPostsEdgeDescriptor`. */
    val descriptorClassName: String,
    /** The edge-load entry point, `loadX`. */
    val loadMethodName: String,
    /** The edge-traversal entry point, `queryX`. */
    val queryMethodName: String,
    /** The columns the edge joins on. */
    val join: EdgeJoin?,
    /** The edge on the target that names this one back. Always null for a many-to-many edge. */
    val inverse: Edge?,
    /** The junction entity's name, for a many-to-many edge that has a join. */
    val junctionEntityName: String?,
    /** The target entity's foreign keys, for typed edge correlation. */
    val targetEdgeForeignKeys: List<EdgeForeignKey>,
) {
    companion object {
        /** Builds the spec of [edge], which [source] declares. */
        fun from(edge: Edge, source: EntSchema): EdgeGenerationSpec {
            val isManyToMany = edge.kind is EdgeKind.ManyToMany
            val inverse = if (isManyToMany) {
                null
            } else {
                source.findInverseEdge(edge)
            }
            val join = if (isManyToMany) {
                EdgeJoin.Junction.from(edge)
            } else {
                EdgeJoin.Direct.from(edge, source)
            }

            val junctionEntityName = if (isManyToMany && join != null) {
                (edge.kind as EdgeKind.ManyToMany).through.junction.entityName
            } else {
                null
            }

            val stem = edge.apiName.generatedStem()

            return EdgeGenerationSpec(
                edge = edge,
                targetName = edge.target.entityName,
                descriptorClassName = "${source.entityName}${stem}EdgeDescriptor",
                loadMethodName = "load$stem",
                queryMethodName = "query$stem",
                join = join,
                inverse = inverse,
                junctionEntityName = junctionEntityName,
                targetEdgeForeignKeys = EdgeForeignKey.allOf(edge.target),
            )
        }
    }

    /** The edge's storage name: the driver's edge-lookup key, and the value a predicate on the edge carries. */
    val name: String get() = edge.name

    /** The edge's Kotlin declaration name, for caller-facing text and the generated `Edges` property. */
    val apiName: String get() = edge.apiName

    val isManyToMany: Boolean get() = edge.kind is EdgeKind.ManyToMany
}
