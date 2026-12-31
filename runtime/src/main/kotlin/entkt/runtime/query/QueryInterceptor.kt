package entkt.runtime.query

/**
 * Runs once for each read of the entity it is registered for, before the database call. It can add
 * predicates, lower limits, attach annotations or reject the query. It cannot remove the caller's
 * predicates, raise a limit, change the order or change the table: [InterceptScope] offers no way to.
 *
 * `Viewer` is the application's viewer type. An interceptor that does not read the viewer can be
 * declared for `Any`, as [ExcludeDeleted] is.
 */
fun interface QueryInterceptor<in Viewer : Any, E : Any> {
  fun intercept(scope: InterceptScope<E>, context: QueryContext<Viewer>)
}
