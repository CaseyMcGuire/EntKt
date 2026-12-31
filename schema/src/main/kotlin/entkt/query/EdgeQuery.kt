package entkt.query

/**
 * Implemented by generated query scopes so that [EdgeRef.has] can combine a block's `where` calls
 * into one predicate, or null when the block added none.
 */
interface EdgeQuery<E : Any> {
  fun combinedPredicate(): Predicate<E>?
}
