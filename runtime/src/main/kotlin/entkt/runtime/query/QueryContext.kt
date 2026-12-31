package entkt.runtime.query

import entkt.runtime.privacy.ViewerContext
import entkt.query.QueryFlag
import kotlin.reflect.KClass

/**
 * What an interceptor is told about the read it runs for. For a read of the root entity,
 * `currentEntity` equals `rootEntity` and `path` is empty. For a read that follows an edge, the
 * source entity, edge name and path say which step it is.
 *
 * Every interceptor of a chain receives the same instance, and `path` cannot be changed.
 * [viewerContext] may be a privacy bypass, since interceptors run for those too.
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
