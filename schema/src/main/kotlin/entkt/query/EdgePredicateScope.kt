package entkt.query

/**
 * The receiver of an [EdgeRef.has] block. It offers only `where`, since ordering, limits and edge
 * loads have no meaning inside an edge predicate. Using them there does not compile.
 */
interface EdgePredicateScope<E : Any> {
  /** AND another predicate into this query's where-list. */
  fun where(predicate: Predicate<E>): EdgePredicateScope<E>
}
