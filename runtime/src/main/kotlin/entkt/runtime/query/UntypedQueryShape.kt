package entkt.runtime.query

import entkt.query.Predicate
import kotlin.reflect.KClass

/**
 * A read-only view of a query for a global interceptor: counts and flags, with no typed
 * predicates. `hasOrderBy` is about the order the database will use; `hasCallerOrderBy` is true
 * only when the caller wrote an ordering term.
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
