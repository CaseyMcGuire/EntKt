package entkt.runtime.query

/**
 * A registered interceptor plus its stable name. The read query resolver evaluates
 * registrations in the order supplied by [EntInterceptors].
 */
@ConsistentCopyVisibility
public data class RegisteredInterceptor<Viewer : Any, E : Any> internal constructor(
  val name: String,
  val interceptor: QueryInterceptor<Viewer, E>,
)
