package entkt.runtime.query

import entkt.query.Predicate
import kotlin.reflect.KClass

/**
 * Read-only erased view for global interceptors. Exposes
 * attribution-count metadata but no typed `Predicate` references.
 *
 * `hasOrderBy` reflects the *effective* order (on eager-load
 * subqueries the framework appends a primary-key term when the
 * caller didn't order by the primary key, so it is true for every
 * eager shape); `hasCallerOrderBy` is true only when the caller
 * authored at least one ordering term.
 */
data class UntypedQueryShape(
  val table: String,
  val entity: KClass<*>,
  val predicateCount: Int,
  val callerPredicateCount: Int,
  val structuralPredicateCount: Int,
  val interceptorPredicateCount: Int,
  val limit: Int?,
  val callerLimit: Int?,
  val offset: Int?,
  val hasOrderBy: Boolean,
  val hasCallerOrderBy: Boolean,
  val annotations: Map<String, String>,
) {
  val hasCallerPredicates: Boolean get() = callerPredicateCount > 0
  val hasInterceptorPredicates: Boolean get() = interceptorPredicateCount > 0

  init {
    val total = callerPredicateCount + structuralPredicateCount + interceptorPredicateCount
    check(total == predicateCount) {
      "UntypedQueryShape attribution identity violated: caller=$callerPredicateCount + " +
        "structural=$structuralPredicateCount + interceptor=$interceptorPredicateCount = " +
        "$total but predicateCount=$predicateCount"
    }
  }
}
