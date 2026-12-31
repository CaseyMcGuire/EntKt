package entkt.runtime.query

import entkt.query.Predicate

/**
 * Global (entity-agnostic) interceptor that runs on every read
 * regardless of root entity. Useful for cross-cutting concerns like
 * enforce-max-limit guards and query tracing.
 *
 * Globals run AFTER per-entity interceptors in registration order
 * (see Ordering in the contract). They can't add predicates because typed
 * `Predicate<E>` would be unsafe for varying `E`; they operate on
 * the entity-agnostic mutators (limit / annotate / reject) and can
 * inspect the current shape via [GlobalInterceptScope.shape].
 *
 * `Viewer` is the application's viewer type, as for [QueryInterceptor].
 */
fun interface GlobalQueryInterceptor<in Viewer : Any> {
  fun intercept(scope: GlobalInterceptScope, context: QueryContext<Viewer>)
}
