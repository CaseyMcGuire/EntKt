package entkt.runtime.query

import entkt.query.Predicate
import entkt.runtime.result.EntQueryRejectedException

/**
 * Concrete [InterceptScope] implementation backed by a
 * [QuerySpecBuilder]. Forwards mutator calls to the builder and
 * re-derives [shape] on every access. A captured [QueryShape] remains the
 * snapshot observed at the time it was read.
 *
 * Limit mutators (`requireLimitAtMost` / `setDefaultLimitIfAbsent` /
 * `rejectIfLimitGreaterThan`) silently no-op when [readOperation]
 * is a shape on which limit operations have no meaning — see
 * [limitOpsApply] for the per-operation table. Those unsupported
 * shapes are silent no-ops, as documented on the [InterceptScope]
 * mutator KDocs.
 */
internal class InterceptScopeImpl<E : Any>(
  private val builder: QuerySpecBuilder<E>,
  private val rejectingInterceptor: String,
  private val entity: String,
  private val readOperation: ReadOperation,
) : InterceptScope<E> {
  override val shape: QueryShape<E> get() = builder.typedShape()

  override fun addPredicate(predicate: Predicate<E>) {
    builder.addInterceptorPredicate(predicate)
  }

  override fun requireLimitAtMost(max: Int) {
    require(max >= 0) { "requireLimitAtMost: max must be non-negative; was $max" }
    if (!limitOpsApply(readOperation)) return
    builder.clampLimit(max)
  }

  override fun setDefaultLimitIfAbsent(default: Int) {
    require(default >= 0) { "setDefaultLimitIfAbsent: default must be non-negative; was $default" }
    if (!limitOpsApply(readOperation)) return
    builder.setDefaultLimit(default)
  }

  override fun rejectIfLimitGreaterThan(max: Int, reason: () -> String) {
    require(max >= 0) { "rejectIfLimitGreaterThan: max must be non-negative; was $max" }
    if (!limitOpsApply(readOperation)) return
    val effective = builder.effectiveLimit
    if (effective == null || effective > max) {
      reject(reason(), code = "max_limit_exceeded")
    }
  }

  override fun addAnnotation(key: String, value: String) {
    builder.putAnnotation(key, value)
  }

  override fun reject(reason: String, code: String?): Nothing {
    throw AbortQueryRejected(
      EntQueryRejectedException(
        entityType = entity,
        reason = reason,
        code = code,
        interceptor = rejectingInterceptor,
      )
    )
  }
}
