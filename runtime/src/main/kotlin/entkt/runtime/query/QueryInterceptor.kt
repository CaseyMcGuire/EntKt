package entkt.runtime.query

/**
 * Read-path interception extension point.
 *
 * Each registered `QueryInterceptor<Viewer, E>` runs once per terminal read
 * on the entity it's registered for, with a chance to add predicates,
 * clamp limits, attach annotations, or reject the query before the
 * driver call.
 *
 * Per the read-path interceptors, interceptors operate under a
 * "reduce or reject" safety property: they can NARROW a query
 * (additional ANDed predicates, stricter limits, rejection) but
 * cannot remove caller predicates, raise caller-set limits, change
 * ordering, or swap the table. The narrow public API on
 * [InterceptScope] enforces this at compile time.
 *
 * `Viewer` is the application's viewer type. An interceptor that does not
 * read the viewer can be declared for `Any`, as [ExcludeDeleted] is, and then
 * registers on a client generated for any viewer type.
 */
fun interface QueryInterceptor<in Viewer : Any, E : Any> {
  fun intercept(scope: InterceptScope<E>, context: QueryContext<Viewer>)
}
