@file:MustUseReturnValues

package entkt.query

/**
 * A predicate in a query's WHERE clause. Compound predicates are built
 * from leaves with [and]/[or]:
 *
 * ```
 * (User.active eq true) and (User.age gte 18)
 * ```
 *
 * The phantom type parameter [E] is the entity scope the predicate
 * filters. It carries no runtime data; it's a compile-time witness so
 * `Predicate<Post>` can't be passed where `Predicate<User>` is expected.
 * `and` / `or` preserve `E`, so combining two predicates from different
 * entity scopes fails to compile (variance is invariant on purpose).
 *
 * Constructors marked `@EntktInternal` ([HasEdge], [HasEdgeWith],
 * [HasM2MEdgeFrom], [HasEdgeFromShape], [HasM2MEdgeFromShape])
 * participate in the edge-predicate walker's edge-name-validated
 * unchecked-cast soundness story. Application code constructs the
 * edge predicates via the generated `EdgeRef.has { ... }` /
 * `EdgeRef.exists()` surface; the shaped traversal bridges are
 * constructed only by generated `queryX()` traversal code.
 */
sealed class Predicate<E : Any> {
    infix fun and(other: Predicate<E>): Predicate<E> = And(this, other)
    infix fun or(other: Predicate<E>): Predicate<E> = Or(this, other)

    /** A single field/op/value comparison. */
    data class Leaf<E : Any>(
        val field: String,
        val op: Op,
        val value: Any?,
    ) : Predicate<E>()

    /** Conjunction of two predicates. */
    data class And<E : Any>(
        val left: Predicate<E>,
        val right: Predicate<E>,
    ) : Predicate<E>()

    /** Disjunction of two predicates. */
    data class Or<E : Any>(
        val left: Predicate<E>,
        val right: Predicate<E>,
    ) : Predicate<E>()

    /**
     * "Has any related row across [edge]." For required edges this is
     * trivially true; for nullable edges it filters out rows whose FK is
     * null (or whose join-table row is missing).
     *
     * Not a `data class` — Kotlin would auto-generate a public
     * `copy(...)` whose visibility we cannot annotate with
     * `@EntktInternal`, reopening the walker-cast fabrication hole.
     * A caller could legitimately
     * obtain a `HasEdge<User>("posts")` via `User.posts.exists()`,
     * cast back to `Predicate.HasEdge<User>`, and call
     * `copy(edge = "comments")` without opting in. As a regular
     * class with one `@EntktInternal` entry point, that bypass is
     * closed.
     */
    class HasEdge<E : Any> @EntktInternal constructor(
        val edge: String,
    ) : Predicate<E>() {
        override fun toString(): String = "HasEdge(edge=$edge)"
        override fun equals(other: Any?): Boolean =
            other is HasEdge<*> && other.edge == edge
        override fun hashCode(): Int = edge.hashCode()
    }

    /**
     * "Has at least one related row across [edge] that matches [inner]."
     * Lowered by the runtime into an EXISTS subquery (or join, depending
     * on the driver). [inner] is the AND of every where added to the
     * inner block.
     *
     * The [Target] type parameter is the inner predicate's scope: an
     * `EdgeRef<User, Post, …>.has { … }` block produces
     * `HasEdgeWith<User, Post>("posts", inner: Predicate<Post>)`. The
     * generated edge-predicate walker uses the edge name as a runtime
     * witness to recover `Target` for an unchecked cast on the inner
     * predicate.
     *
     * Not a `data class` — same copy-bypass rationale as [HasEdge].
     */
    class HasEdgeWith<E : Any, Target : Any> @EntktInternal constructor(
        val edge: String,
        val inner: Predicate<Target>,
    ) : Predicate<E>() {
        override fun toString(): String = "HasEdgeWith(edge=$edge, inner=$inner)"
        override fun equals(other: Any?): Boolean =
            other is HasEdgeWith<*, *> && other.edge == edge && other.inner == inner
        override fun hashCode(): Int = 31 * edge.hashCode() + inner.hashCode()
    }

    /**
     * "Is the M2M target of at least one row in [sourceTable] (matched
     * by [sourceFilter]) via the forward edge [edgeName] declared on
     * [sourceTable]."
     *
     * The predicate compiles to an EXISTS subquery in either direction
     * without referencing a synthesized reverse-edge name on the
     * target's `SCHEMA.edgeNameToEdgeMetadata` — the runtime walks the junction
     * backwards using the source schema's forward-edge metadata.
     * Generated `queryX()` traversal emits the shape-carrying
     * [HasM2MEdgeFromShape] instead; this predicate-only variant is
     * retained for hand-built queries.
     *
     * `sourceFilter == null` means "any related row" (mirrors
     * [HasEdge] vs [HasEdgeWith]).
     *
     * [Source] is the source-table entity scope, carried through
     * `sourceFilter: Predicate<Source>?`.
     *
     * Not a `data class` — same copy-bypass rationale as [HasEdge].
     */
    class HasM2MEdgeFrom<E : Any, Source : Any> @EntktInternal constructor(
        val sourceTable: String,
        val edgeName: String,
        val sourceFilter: Predicate<Source>?,
    ) : Predicate<E>() {
        override fun toString(): String =
            "HasM2MEdgeFrom(sourceTable=$sourceTable, edgeName=$edgeName, sourceFilter=$sourceFilter)"
        override fun equals(other: Any?): Boolean =
            other is HasM2MEdgeFrom<*, *> &&
                other.sourceTable == sourceTable &&
                other.edgeName == edgeName &&
                other.sourceFilter == sourceFilter
        override fun hashCode(): Int {
            var h = sourceTable.hashCode()
            h = 31 * h + edgeName.hashCode()
            h = 31 * h + (sourceFilter?.hashCode() ?: 0)
            return h
        }
    }

    /**
     * "Is related across [edge] to a row in the shaped traversal
     * source [source]." The shaped bridge generated `queryX()`
     * traversal embeds for direct edges: [edge] names the edge on
     * the *candidate* entity that points back at the traversal
     * source (the inverse edge), and [source] carries the source
     * query's post-interceptor shape — predicates, order, limit,
     * offset — so the driver lowers traversal into a source-id
     * subquery that follows the source query as written.
     *
     * [Source] is the traversal source's entity scope, carried
     * through [TraversalSourceShape]'s typed predicate / order
     * lists.
     *
     * Not a `data class` — same copy-bypass rationale as [HasEdge].
     */
    class HasEdgeFromShape<E : Any, Source : Any> @EntktInternal constructor(
        val edge: String,
        val source: TraversalSourceShape<Source>,
    ) : Predicate<E>() {
        override fun toString(): String = "HasEdgeFromShape(edge=$edge, source=$source)"
        override fun equals(other: Any?): Boolean =
            other is HasEdgeFromShape<*, *> && other.edge == edge && other.source == source
        override fun hashCode(): Int = 31 * edge.hashCode() + source.hashCode()
    }

    /**
     * "Is the M2M target of at least one row in the shaped traversal
     * source [source] via the forward edge [edgeName] declared on the
     * source." The shaped bridge generated `queryX()` traversal
     * embeds for many-to-many edges: like [HasM2MEdgeFrom], the
     * runtime walks the junction backwards using the source schema's
     * forward-edge metadata, but the source row set comes from
     * [source]'s full shape (predicates, order, limit, offset)
     * rather than a bare predicate.
     *
     * [Source] is the traversal source's entity scope, carried
     * through [TraversalSourceShape]'s typed predicate / order
     * lists.
     *
     * Not a `data class` — same copy-bypass rationale as [HasEdge].
     */
    class HasM2MEdgeFromShape<E : Any, Source : Any> @EntktInternal constructor(
        val edgeName: String,
        val source: TraversalSourceShape<Source>,
    ) : Predicate<E>() {
        override fun toString(): String =
            "HasM2MEdgeFromShape(edgeName=$edgeName, source=$source)"
        override fun equals(other: Any?): Boolean =
            other is HasM2MEdgeFromShape<*, *> && other.edgeName == edgeName && other.source == source
        override fun hashCode(): Int = 31 * edgeName.hashCode() + source.hashCode()
    }
}

enum class Op {
    EQ,
    NEQ,
    GT,
    GTE,
    LT,
    LTE,
    IN,
    NOT_IN,
    IS_NULL,
    IS_NOT_NULL,
    CONTAINS,
    HAS_PREFIX,
    HAS_SUFFIX,
}
