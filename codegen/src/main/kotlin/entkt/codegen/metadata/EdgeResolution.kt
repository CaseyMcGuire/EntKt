package entkt.codegen.metadata

import entkt.schema.Edge
import entkt.schema.EdgeKind
import entkt.schema.EntSchema

/**
 * Lists the `belongsTo` edges on [edge]'s target that name [edge], declared on [source], as their
 * inverse. A valid `hasMany` or `hasOne` edge has exactly one.
 */
internal fun findInverseBelongsToEdges(edge: Edge, source: EntSchema): List<Edge> =
    edge.target.edges().filter { candidate ->
        candidate.kind is EdgeKind.BelongsTo && candidate.target === source && candidate.ref == edge.name
    }

/**
 * Find the inverse of [edge] on its target schema, given that [edge] is declared on [source].
 *
 * A `belongsTo` names its inverse with `.inverse(...)`, and has none without it. A `hasMany` or
 * `hasOne` is the inverse of the one `belongsTo` on its target that names it; this returns null
 * when no single `belongsTo` does, which validation reports.
 */
internal fun findInverseEdge(edge: Edge, source: EntSchema): Edge? {
    if (edge.kind is EdgeKind.BelongsTo) {
        val inverseName = edge.ref ?: return null
        return edge.target.edges().first { candidate -> candidate.name == inverseName }
    }

    return findInverseBelongsToEdges(edge, source).singleOrNull()
}
