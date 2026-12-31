package entkt.runtime.query

import entkt.runtime.result.EntQueryRejectedException
import entkt.query.Predicate

/**
 * Per-entity interceptor scope. Exposes only the operations that
 * preserve the reduce-or-reject safety property.
 *
 * The [shape] property is **recomputed on each access** — every
 * read re-derives from the underlying mutable spec. Calling
 * `scope.addPredicate(X)` then reading `scope.shape.predicates`
 * shows X immediately (and increments
 * `interceptorPredicateCount`). However, capturing the result into
 * a local (`val snap = scope.shape`) freezes a [QueryShape] data
 * value at capture time — that local does NOT see subsequent
 * mutations. Application code that wants the latest state must
 * re-read through the `scope.shape` accessor.
 */
interface InterceptScope<E : Any> {
  /** Read-only view of the typed effective query state. */
  val shape: QueryShape<E>

  /** Adds a predicate AND-ed with caller / prior-interceptor / structural predicates. */
  fun addPredicate(predicate: Predicate<E>)

  /**
   * Clamps the effective limit to at most [max] on read shapes
   * where limit operations apply. If no limit is present, sets
   * [max]. If a smaller limit is already in place (caller or
   * prior interceptor), keeps it. Silent no-op on shapes where
   * row limits have no meaning (BY_ID / FIRST / aggregates /
   * eager / edge-predicate). [max] must be `>= 0`; zero is
   * allowed (caller asks for zero rows).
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
