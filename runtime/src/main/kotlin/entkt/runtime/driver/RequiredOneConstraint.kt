package entkt.runtime.driver

/**
 * Requires each row's [EntitySchema.idColumnName] to occur in the unique
 * [targetColumnName] on [targetTableName]. This is the reverse of a hasOne's
 * backing foreign key, checked at transaction commit so both rows can
 * be created or removed together. It adds no column.
 */
data class RequiredOneConstraint(
    val edgeName: String,
    val targetTableName: String,
    val targetColumnName: String,
) {
    /** Drivers normalize this name to their identifier length limit. */
    fun constraintName(tableName: String): String = "required_one_${tableName}_$edgeName"
}
