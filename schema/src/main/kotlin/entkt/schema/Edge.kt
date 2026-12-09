package entkt.schema

data class Edge(
    /** Relationship identifier, taken verbatim from the delegated Kotlin property. */
    val name: String,
    val target: EntSchema,
    val kind: EdgeKind,
    val ref: String? = null,
    val comment: String? = null,
    /**
     * Kotlin `val` name of the delegated schema property that declared
     * this edge — the name every generated edge API and internal lookup uses.
     * Physical FK columns live in [EdgeKind.BelongsTo.column], independently
     * of this name.
     *
     * Bound by the edge builder's `provideDelegate` during schema
     * construction. Nullable only for a builder that was registered but
     * never bound, which [EntSchema.findDeclarationProblems] reports.
     *
     * See `docs/02-schema.md#names`.
     */
    val declarationName: String? = null,
)

/**
 * Many-to-many "through" metadata as a sealed type so codegen branches
 * on the write model (link table vs through-entity) at the call site
 * with exhaustive `when`. A future variant drops in without retrofitting
 * an enum or adding nullable disambiguators.
 */
sealed interface ManyToManyThrough {
    /**
     * The junction `EntSchema` (e.g. `PostTag` for `Post.tags`). Named
     * `junction` rather than `target` because in M2M edge metadata
     * "target" already means the edge's *target schema* (the type
     * parameter of `manyToMany<Target>`, e.g. `Tag` for `Post.tags`).
     * Codegen reads the M2M edge target from `Edge.target`; this
     * carries the junction class separately.
     */
    val junction: EntSchema

    /**
     * Junction edge name pointing at the source schema (the schema
     * declaring the `manyToMany`).
     */
    val sourceEdge: String

    /**
     * Junction edge name pointing at the M2M target schema (the type
     * parameter of `manyToMany<Target>`).
     */
    val targetEdge: String

    data class LinkTable(
        override val junction: EntSchema,
        override val sourceEdge: String,
        override val targetEdge: String,
    ) : ManyToManyThrough

    data class ThroughEntity(
        override val junction: EntSchema,
        override val sourceEdge: String,
        override val targetEdge: String,
    ) : ManyToManyThrough
}
