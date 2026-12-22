package entkt.codegen.metadata

import entkt.schema.Edge
import entkt.schema.EdgeKind
import entkt.schema.EntSchema

/**
 * Join shape for a single edge: which column on *this* row joins to
 * which column on the target row.
 */
internal sealed interface EdgeJoin {
    val sourceColumn: String
    val targetColumn: String

    /** Both directions of a foreign key: the owning side uses its FK, the owned side uses its id. */
    data class Direct(
        override val sourceColumn: String,
        override val targetColumn: String,
    ) : EdgeJoin {
        companion object {
            /**
             * Resolve [edge]'s join columns based on its [EdgeKind].
             *
             * - **BelongsTo**: the FK sits on this row, in the exact declared column.
             * - **HasMany / HasOne**: the FK sits on the target row, in the column of the
             *   `belongsTo` that names this edge as its inverse.
             * - **ManyToMany**: handled by [resolveM2MEdgeJoin]; returns null here.
             *
             * Also returns null for a `hasMany` or `hasOne` that no single `belongsTo` names, which
             * validation reports.
             */
            fun from(edge: Edge, source: EntSchema): Direct? {
                when (val kind = edge.kind) {
                    is EdgeKind.ManyToMany -> return null

                    is EdgeKind.BelongsTo -> return Direct(sourceColumn = kind.column, targetColumn = "id")

                    is EdgeKind.HasMany, is EdgeKind.HasOne -> {
                        val inverse = source.findInverseEdge(edge) ?: return null
                        val inverseBelongsTo = inverse.kind as EdgeKind.BelongsTo

                        return Direct(sourceColumn = "id", targetColumn = inverseBelongsTo.column)
                    }
                }
            }
        }
    }

    /** A many-to-many edge, which also joins through a junction table. */
    data class Junction(
        override val sourceColumn: String,
        override val targetColumn: String,
        val junctionTable: String,
        val junctionSourceColumn: String,
        val junctionTargetColumn: String,
    ) : EdgeJoin
}
