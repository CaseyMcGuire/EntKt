package entkt.query

/**
 * The receiver of a range block on a generated index helper:
 *
 * ```kotlin
 * client.posts.indexes
 *     .authorId(authorId)
 *     .createdAt { gte(since); lt(until) }
 *     .query()
 * ```
 *
 * A block needs at least one bound, and at most one lower (`gt` or `gte`) and one upper (`lt` or
 * `lte`). Anything else throws [IllegalArgumentException].
 */
class IndexRangeBuilder<E : Any, T>(
  private val column: OrderedColumn<E, T>,
) {
  private var lower: Predicate<E>? = null
  private var upper: Predicate<E>? = null

  /** Lower bound: column value strictly greater than [value]. */
  fun gt(value: T) = setLower(column.gt(value))

  /** Lower bound: column value greater than or equal to [value]. */
  fun gte(value: T) = setLower(column.gte(value))

  /** Upper bound: column value strictly less than [value]. */
  fun lt(value: T) = setUpper(column.lt(value))

  /** Upper bound: column value less than or equal to [value]. */
  fun lte(value: T) = setUpper(column.lte(value))

  private fun setLower(predicate: Predicate<E>) {
    require(lower == null) {
      "Index range block on '${column.name}' has more than one lower bound; " +
        "use at most one of gt/gte"
    }
    lower = predicate
  }

  private fun setUpper(predicate: Predicate<E>) {
    require(upper == null) {
      "Index range block on '${column.name}' has more than one upper bound; " +
        "use at most one of lt/lte"
    }
    upper = predicate
  }

  /**
   * The accumulated bound predicates, lower bound first. Throws when the
   * block added no bound at all.
   */
  fun build(): List<Predicate<E>> {
    require(lower != null || upper != null) {
      "Index range block on '${column.name}' must add at least one bound " +
        "(gt/gte/lt/lte)"
    }
    return listOfNotNull(lower, upper)
  }
}
