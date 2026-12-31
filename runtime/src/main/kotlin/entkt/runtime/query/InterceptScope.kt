package entkt.runtime.query

import entkt.runtime.result.EntQueryRejectedException
import entkt.query.Predicate

/**
 * What an interceptor can do to a query of one entity: narrow it or reject it, never widen it.
 *
 * [shape] is worked out again on each read, so it shows a predicate just added. A value read from
 * it does not change afterwards; read `scope.shape` again for the current state.
 */
interface InterceptScope<E : Any> {
  /** Read-only view of the typed effective query state. */
  val shape: QueryShape<E>

  /** Adds a predicate AND-ed with caller / prior-interceptor / structural predicates. */
  fun addPredicate(predicate: Predicate<E>)

  /**
   * Lowers the limit to [max], or sets it when the query has none. A smaller limit is kept. It does
   * nothing on a read where a row limit has no meaning, such as a read by id or an aggregate. [max]
   * may be zero.
   */
  fun requireLimitAtMost(max: Int)

  /**
   * Sets a default limit when none is in place. No-op if a limit
   * is already in place, AND a silent no-op on shapes where row
   * limits have no meaning. [default] must be `>= 0`.
   */
  fun setDefaultLimitIfAbsent(default: Int)

  /**
   * Rejects the query (on shapes where limit operations apply)
   * if the effective limit is null (unbounded) or exceeds [max].
   * Silent no-op on shapes where row limits have no meaning.
   * Framework sets `EntQueryRejectedException.code = "max_limit_exceeded"`
   * on rejections triggered here.
   */
  fun rejectIfLimitGreaterThan(max: Int, reason: () -> String)

  /** Attaches diagnostic metadata visible to later interceptors. */
  fun addAnnotation(key: String, value: String)

  /**
   * Rejects the query with the given reason. The framework
   * converts this into the per-API outcome described in the
   * rejection semantics.
   */
  fun reject(reason: String, code: String? = null): Nothing
}
