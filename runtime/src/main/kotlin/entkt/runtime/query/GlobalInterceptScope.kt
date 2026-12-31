package entkt.runtime.query

/**
 * What a global interceptor can do to a query. It is [InterceptScope] without `addPredicate`, since
 * a global interceptor does not know the entity. [shape] is worked out again on each read; a value
 * read from it does not change afterwards.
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
