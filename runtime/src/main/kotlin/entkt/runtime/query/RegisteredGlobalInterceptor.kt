package entkt.runtime.query

@ConsistentCopyVisibility
public data class RegisteredGlobalInterceptor<Viewer : Any> internal constructor(
  val name: String,
  val interceptor: GlobalQueryInterceptor<Viewer>,
)
