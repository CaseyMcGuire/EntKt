package entkt.runtime.query

import entkt.query.OrderField
import entkt.query.Predicate
import entkt.query.QueryFlag

/**
 * A read-only view of a query as it stands, for an interceptor.
 *
 * Each predicate is counted as the caller's, as structural (added by the framework for the kind of
 * read, such as `id = ?` for a read by id), or as an interceptor's. The three counts add up to
 * `predicates.size`.
 *
 * `callerLimit` is the limit the caller set, before any interceptor changed it. `orderBy` is the
 * order the database will use, which for an eager load can include a primary-key term the caller
 * did not write; `callerOrderBy` has only the caller's terms.
 */
data class QueryShape<E : Any>(
  val table: String,
  val predicates: List<Predicate<E>>,
  val orderBy: List<OrderField<E>>,
  val callerOrderBy: List<OrderField<E>>,
  val limit: Int?,
  val callerLimit: Int?,
  val offset: Int?,
  val flags: Set<QueryFlag>,
  val annotations: Map<String, String>,
  val callerPredicateCount: Int,
  val structuralPredicateCount: Int,
  val interceptorPredicateCount: Int,
) {
  val hasCallerPredicates: Boolean get() = callerPredicateCount > 0
  val hasInterceptorPredicates: Boolean get() = interceptorPredicateCount > 0
  val hasCallerOrderBy: Boolean get() = callerOrderBy.isNotEmpty()

  init {
    val total = callerPredicateCount + structuralPredicateCount + interceptorPredicateCount
    check(total == predicates.size) {
      "QueryShape attribution identity violated: caller=$callerPredicateCount + " +
        "structural=$structuralPredicateCount + interceptor=$interceptorPredicateCount = " +
        "$total but predicates.size=${predicates.size}"
    }
  }
}
