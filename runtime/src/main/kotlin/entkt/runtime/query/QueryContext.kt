package entkt.runtime.query

import entkt.runtime.privacy.ViewerContext
import entkt.query.QueryFlag
import kotlin.reflect.KClass

/**
 * Per-call context passed to an interceptor's `intercept(...)`.
 * Root reads have `currentEntity == rootEntity`, `sourceEntity` /
 * `edgeName` null, and `path` empty. Edge-traversal / eager-load /
 * edge-predicate subqueries carry the traversal context so an
 * interceptor can branch on what step it's running for.
 *
 * One instance is shared by every interceptor in a chain, so the
 * framework constructs `path` as an unmodifiable snapshot —
 * attempting to mutate it through a cast throws rather than
 * corrupting what later interceptors observe.
 *
 * [viewerContext] is the context the terminal was given. Interceptors
 * also run for a privacy bypass, so it is either a
 * [ViewerContext.AsViewer] or a [ViewerContext.PrivacyBypass], and an
 * interceptor that reads the viewer must branch on the two cases.
 */
data class QueryContext<out Viewer : Any>(
  val viewerContext: ViewerContext<Viewer>,
  val operation: ReadOperation,
  val rootEntity: KClass<*>,
  val currentEntity: KClass<*>,
  val sourceEntity: KClass<*>?,
  val edgeName: String?,
  val path: List<EdgeStep>,
  val flags: Set<QueryFlag>,
  /** Lock intent for [currentEntity] at this step. Read-only; source and eager steps report [QueryLockMode.None]. */
  val lockMode: QueryLockMode = QueryLockMode.None,
) {
  val isEagerSubquery: Boolean
    get() = operation == ReadOperation.EAGER_LOAD || operation == ReadOperation.EAGER_JUNCTION
}
