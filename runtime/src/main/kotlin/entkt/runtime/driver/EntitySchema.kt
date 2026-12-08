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
    /** SQL-style table name (e.g. `"users"`). */
    val table: String,
    /** Column name of the primary key (almost always `"id"`). */
    val idColumn: String,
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
    val edges: Map<String, EdgeMetadata>,
    /**
     * Composite indexes declared on the entity. Single-column unique
     * constraints live on [ColumnMetadata.unique] instead.
     */
    val indexes: List<IndexMetadata> = emptyList(),
    /** Required inverse to-one relationships, enforced at transaction commit. */
    val requiredOneConstraints: List<RequiredOneConstraint> = emptyList(),
    /** Plain-text schema documentation, if any. Does not affect storage or migrations. */
    val comment: String? = null,
)
