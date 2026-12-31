@file:MustUseReturnValues

package entkt.query

/**
 * A condition in a query's WHERE clause. Conditions combine with [and] and [or]:
 *
 * ```
 * (User.active eq true) and (User.age gte 18)
 * ```
 *
 * `E` is the entity the predicate filters. It holds no data; it stops a `Predicate<Post>` from being
 * used in a query of users. The edge predicates are built by `EdgeRef.has { ... }` and
 * `EdgeRef.exists()`, and by generated traversal code; their constructors need an opt-in.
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
   * The row has at least one related row across [edge]. It is a plain class, not a data class: a
   * generated `copy` could not be marked, and would let a caller change the edge without opting in.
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
   * The row has at least one related row across [edge] that matches [inner]. `Target` is the entity
   * that [inner] filters. Not a data class, for the reason given on [HasEdge].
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
   * The row is the many-to-many target of at least one row of [sourceTable], through the edge
   * [edgeName] that the source declares. A null [sourceFilter] means any source row. Generated
   * traversal uses [HasM2MEdgeFromShape]; this one is for queries built by hand. Not a data class,
   * for the reason given on [HasEdge].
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
   * The row is related across [edge] to a row of the traversed query [source]. Generated
   * `query{Edge}()` traversal builds it for direct edges. [edge] is the edge on this entity that
   * points back at the source, and [source] carries the source query's predicates, order, limit and
   * offset. Not a data class, for the reason given on [HasEdge].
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
   * The row is the many-to-many target of at least one row of the traversed query [source], through
   * the edge [edgeName] that the source declares. Generated `query{Edge}()` traversal builds it for
   * many-to-many edges. Not a data class, for the reason given on [HasEdge].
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
