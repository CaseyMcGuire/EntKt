package entkt.runtime.query

import entkt.query.Predicate
import entkt.runtime.result.EntQueryRejectedException

/**
 * The [InterceptScope] over a query being built. The limit operations do nothing when
 * [readOperation] is one where a row limit has no meaning; see [limitOpsApply].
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
