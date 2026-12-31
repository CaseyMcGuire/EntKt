package entkt.runtime.query

import entkt.query.OrderField
import entkt.query.Predicate
import entkt.query.QueryFlag

/**
 * Read-only typed view of a query's current effective state.
 *
 * Predicate attribution is tracked in three buckets:
 *  - **caller** — added via `query { where(...) }` at the call site
 *  - **structural** — added by framework-owned query paths to express
 *    the operation's intrinsic shape: `id = ?` on a by-id read,
 *    `source_id = ?` on an edge traversal, junction-table
 *    constraints on M2M, parent-id `IN` on an eager-load subquery
 *  - **interceptor** — added by framework / per-entity
 *    interceptors via `scope.addPredicate(...)` earlier in the
 *    chain. Globals don't contribute (no addPredicate).
 *
 * Identity: `callerPredicateCount + structuralPredicateCount +
 * interceptorPredicateCount == predicates.size`.
 *
 * `callerLimit` carries the caller-authored limit before any
 * interceptor mutation, enabling attribution-aware policies like
 * "public callers must set a limit" that would otherwise be
 * defeated by a prior `setDefaultLimitIfAbsent`.
 *
 * `orderBy` is the *effective* order storage will execute. On
 * eager-load subqueries the framework appends a primary-key
 * ascending term when the caller didn't order by the primary key
 * (the set-based executor's deterministic-ordering rule), so
 * `orderBy` can be non-empty even when the caller authored no
 * ordering. `callerOrderBy` retains the caller-authored terms
 * only; policies that specifically require caller-authored
 * ordering use it (or [hasCallerOrderBy]) rather than `orderBy`.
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
