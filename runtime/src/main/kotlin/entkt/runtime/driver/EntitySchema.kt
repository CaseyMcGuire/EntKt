package entkt.runtime.driver

/**
 * Runtime metadata describing one entity to a [DatabaseDriver]: enough to look
 * up rows by id, evaluate predicates, and resolve edges into joins.
 *
 * The codegen emits one of these per generated entity (e.g.
 * `User.SCHEMA`) and the repository base registers it with the driver
 * during construction. Drivers MUST NOT depend on the schema DSL itself —
 * everything they need at runtime lives here.
 */
data class EntitySchema(
    val tableName: String,
    val idColumnName: String,
    /**
     * Strategy used to generate ids on insert when the caller doesn't
     * supply one. The driver consults this when building a row.
     */
    val idStrategy: IdStrategy,
    /**
     * Every column the entity carries, in declaration order: id first,
     * then declared/mixin fields, then any synthesized edge FKs. Carries
     * enough type information for SQL drivers to emit DDL without
     * reflecting on the generated entity classes.
     */
    val columns: List<ColumnMetadata>,
    /**
     * Outgoing edges keyed by their delegated Kotlin property names.
     * For `val outgoing by hasMany<Friendship>()`, the key is `"outgoing"`.
     * FK column names are independent and live in each edge's join metadata.
     *
     * DatabaseDriver authors: predicates reaching a driver carry the relationship
     * identifier too, so a lookup with the value out of a `Predicate` matches.
     * Each entry is the join recipe — see [EdgeMetadata].
     */
    val edgeNameToEdgeMetadata: Map<String, EdgeMetadata>,
    /**
     * Indexes declared on the entity, over one or more columns. A unique index
     * declared with `.uniqueIndex()` is on [ColumnMetadata.hasUniqueIndex] instead.
     */
    val indexes: List<IndexMetadata> = emptyList(),
    /** Required inverse to-one relationships, enforced at transaction commit. */
    val requiredOneConstraints: List<RequiredOneConstraint> = emptyList(),
    /** Plain-text schema documentation, if any. Does not affect storage or migrations. */
    val comment: String? = null,
) {
    /**
     * One message for each constraint name that two constraints on this schema's table would share.
     *
     * The constraints are the primary key, each column's foreign key, and the reverse key of each
     * required hasOne. Every name goes through [normalizeIdentifier] first, so two names that the
     * database would store identically count as one.
     */
    fun findConstraintNameClashes(normalizeIdentifier: (String) -> String): List<String> {
        val holdersByConstraintName = linkedMapOf<String, MutableList<String>>()
        holdersByConstraintName.getOrPut(primaryKeyConstraintName()) { mutableListOf() }.add("the primary key")
        for (column in columns) {
            val reference = column.foreignKey ?: continue
            val constraintName = normalizeIdentifier(reference.resolveConstraintName(tableName, column.name))
            holdersByConstraintName.getOrPut(constraintName) { mutableListOf() }
                .add("the foreign key on ${column.name}")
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
    private fun primaryKeyConstraintName(): String = tableName.take(58) + "_pkey"
}
