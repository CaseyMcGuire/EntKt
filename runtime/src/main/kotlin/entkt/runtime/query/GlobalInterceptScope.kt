package entkt.runtime.query

/**
 * Global interceptor scope. Mirrors [InterceptScope] minus
 * `addPredicate` (entity-typing isn't available globally) and
 * uses the erased [UntypedQueryShape] view.
 *
 * Live-vs-snapshot rule matches [InterceptScope.shape] — the
 * property accessor re-derives on each call; a captured value remains
 * an immutable snapshot of the state observed at that time.
 */
interface GlobalInterceptScope {
  /** Read-only erased view of the current query state. */
  val shape: UntypedQueryShape

  fun requireLimitAtMost(max: Int)
  fun setDefaultLimitIfAbsent(default: Int)
  fun rejectIfLimitGreaterThan(max: Int, reason: () -> String)
  fun addAnnotation(key: String, value: String)
  fun reject(reason: String, code: String? = null): Nothing
}
