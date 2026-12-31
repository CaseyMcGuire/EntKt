package entkt.runtime.query

import entkt.query.Predicate

/**
 * An interceptor that runs on every read, whatever the entity, after that entity's own
 * interceptors. It can limit, annotate or reject a query, and cannot add predicates. It suits rules
 * such as a maximum limit or query tracing.
 */
fun interface GlobalQueryInterceptor<in Viewer : Any> {
  fun intercept(scope: GlobalInterceptScope, context: QueryContext<Viewer>)
}
