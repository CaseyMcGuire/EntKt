package entkt.codegen.metadata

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
    ) : EdgeJoin

    /** A many-to-many edge, which also joins through a junction table. */
    data class Junction(
        override val sourceColumn: String,
        override val targetColumn: String,
        val junctionTable: String,
        val junctionSourceColumn: String,
        val junctionTargetColumn: String,
    ) : EdgeJoin
}
