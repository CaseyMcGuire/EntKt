package entkt.runtime.query

import entkt.runtime.result.EntQueryRejectedException

/**
 * Concrete [GlobalInterceptScope] mirror of [InterceptScopeImpl].
 *
 * Holds the builder as `QuerySpecBuilder<*>` — globals are entity-
 * agnostic, so the underlying `E` is irrelevant here. The shape
 * surfaced to global interceptors is the erased [UntypedQueryShape]
 * via `builder.untypedShape()`. Limit / annotate / reject mutations
 * don't reference E either, so the wildcard is sound.
 */
internal class GlobalInterceptScopeImpl(
  private val builder: QuerySpecBuilder<*>,
  private val rejectingInterceptor: String,
  private val entity: String,
  private val readOperation: ReadOperation,
) : GlobalInterceptScope {
  override val shape: UntypedQueryShape get() = builder.untypedShape()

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
