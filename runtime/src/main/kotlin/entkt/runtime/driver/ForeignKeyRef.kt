package entkt.runtime.driver

import entkt.schema.OnDelete
import entkt.schema.OnUpdate

/**
 * Describes a foreign key reference from one column to another table's
 * column. SQL drivers use this to emit `REFERENCES`, `ON DELETE` and
 * `ON UPDATE` clauses.
 */
data class ForeignKeyRef(
    val targetTableName: String,
    val targetColumnName: String,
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
        /** The name a foreign key on [tableName].[columnName] gets when the schema declares none. */
        fun defaultConstraintName(tableName: String, columnName: String): String = "fk_${tableName}_$columnName"
    }

    /** The constraint's name on [tableName].[columnName]: the declared [constraintName], or the default. */
    fun resolveConstraintName(tableName: String, columnName: String): String =
        constraintName ?: defaultConstraintName(tableName, columnName)
}
