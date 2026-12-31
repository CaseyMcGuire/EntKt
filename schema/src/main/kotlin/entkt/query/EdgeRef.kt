@file:OptIn(EntktInternal::class)
@file:MustUseReturnValues

package entkt.query

/**
 * A typed reference to an edge of a generated entity, such as `User.posts`. It builds predicates
 * about related rows:
 *
 * ```
 * // users who have any post
 * client.users.query { where(User.posts.exists()) }
 *
 * // users with at least one published post
 * client.users.query { where(User.posts.has { where(Post.published eq true) }) }
 * ```
 *
 * `Source` is the entity the predicate filters, `Target` the entity across the edge, and `Q` the
 * target's query scope. Only generated code creates one.
 */
class EdgeRef<Source : Any, Target : Any, Q> @EntktInternal constructor(
  val name: String,
  private val newQuery: () -> Q,
) where Q : EdgeQuery<Target>, Q : EdgePredicateScope<Target> {
  /** Predicate: this row has *some* row across [name]. */
  fun exists(): Predicate<Source> = Predicate.HasEdge(name)

  /**
   * This row has at least one row across the edge that matches the `where` calls of [block]. An empty
   * block is the same as [exists]. Inside the block only `where` is available.
   */
  fun has(block: EdgePredicateScope<Target>.() -> Unit): Predicate<Source> {
    val q = newQuery()
    q.block()
    val inner = q.combinedPredicate() ?: return Predicate.HasEdge(name)
    return Predicate.HasEdgeWith<Source, Target>(name, inner)
  }
}
