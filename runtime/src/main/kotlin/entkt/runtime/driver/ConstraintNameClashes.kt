package entkt.runtime.driver

/**
 * One message for each constraint name that two constraints on this schema's table would share.
 *
 * The constraints are the primary key, each column's foreign key, and the reverse key of each
 * required hasOne. Every name goes through [normalizeIdentifier] first, so two names that the
 * database would store identically count as one.
 */
fun EntitySchema.findConstraintNameClashes(normalizeIdentifier: (String) -> String): List<String> {
    val holdersByConstraintName = linkedMapOf<String, MutableList<String>>()
    holdersByConstraintName.getOrPut(primaryKeyConstraintName(tableName)) { mutableListOf() }.add("the primary key")
    for (column in columns) {
        val reference = column.foreignKey ?: continue
        val constraintName = normalizeIdentifier(reference.resolveConstraintName(tableName, column.name))
        holdersByConstraintName.getOrPut(constraintName) { mutableListOf() }.add("the foreign key on ${column.name}")
    }
    for (constraint in requiredOneConstraints) {
        val constraintName = normalizeIdentifier(constraint.constraintName(tableName))
        holdersByConstraintName.getOrPut(constraintName) { mutableListOf() }
            .add("the reverse key of required hasOne '${constraint.edgeName}'")
    }

    val clashes = mutableListOf<String>()
    for ((constraintName, holders) in holdersByConstraintName) {
        if (holders.size > 1) {
            clashes.add(
                "Table '$tableName' would have ${holders.size} constraints named '$constraintName': " +
                    "${holders.joinToString(" and ")} — a constraint's name must be unique within its table",
            )
        }
    }
    return clashes
}

/** PostgreSQL names an unnamed primary key `<table>_pkey`, keeping at most 58 characters of the table name. */
private fun primaryKeyConstraintName(table: String): String = table.take(58) + "_pkey"
