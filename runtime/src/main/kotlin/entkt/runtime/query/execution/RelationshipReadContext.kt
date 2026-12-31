@file:OptIn(entkt.query.EntktInternal::class)

package entkt.runtime.query.execution

import entkt.runtime.privacy.ViewerContext
import entkt.runtime.query.EdgeMapping
import entkt.runtime.query.EdgeStep
import kotlin.reflect.KClass

/** Read state shared by all storage work for one selected relationship. */
internal class RelationshipReadContext<Viewer : Any>(
  /** Viewer context supplied to relationship read interceptors. */
  val viewerContext: ViewerContext<Viewer>,

  /** Entity type at the root of the complete graph read. */
  val rootEntity: KClass<*>,

  /** Selected-edge path from the root to this relationship target. */
  val interceptorPath: List<EdgeStep>,
) {
  /** Return the read context for a child selected edge. */
  fun child(edge: EdgeMapping<*, *>): RelationshipReadContext<Viewer> = RelationshipReadContext(
    viewerContext = viewerContext,
    rootEntity = rootEntity,
    interceptorPath = interceptorPath + EdgeStep(
      source = edge.source.entityClass,
      edgeName = edge.name,
      target = edge.target.entityClass,
    ),
  )
}
