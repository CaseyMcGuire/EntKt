package entkt.runtime.driver

import entkt.schema.OnDelete
import entkt.schema.OnUpdate

/**
 * Describes a foreign key reference from one column to another table's
 * column. SQL drivers use this to emit `REFERENCES`, `ON DELETE` and
 * `ON UPDATE` clauses.
 */
data class ForeignKeyRef(
    /** Target table name. */
    val table: String,
    /** Target column name (usually `"id"`). */
    val column: String,
    /**
     * Referential action when the referenced row is deleted.
     * `null` means the driver infers from column nullability
     * (SET NULL for nullable, NO ACTION for required).
     */
    val onDelete: OnDelete? = null,
    /**
     * Referential action when the referenced row's key changes.
     * `null` means none is declared, which is NO ACTION.
     */
    val onUpdate: OnUpdate? = null,
    /**
     * Name of the foreign key constraint.
     * `null` means none is declared, and [resolveConstraintName] derives one.
     */
    val constraintName: String? = null,
) {
    companion object {
        /** The name a foreign key on [table].[column] gets when the schema declares none. */
        fun defaultConstraintName(table: String, column: String): String = "fk_${table}_$column"
    }

    /** The constraint's name on [table].[column]: the declared [constraintName], or the default. */
    fun resolveConstraintName(table: String, column: String): String =
        constraintName ?: defaultConstraintName(table, column)
}
