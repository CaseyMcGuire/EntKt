@file:OptIn(entkt.query.EntktInternal::class)

package entkt.runtime.query.execution

import entkt.runtime.entity.EntEntity
import entkt.runtime.privacy.ViewerContext
import entkt.runtime.query.EdgeSelection
import entkt.runtime.query.EntityQuery
import entkt.runtime.query.QueryLockMode
import entkt.runtime.query.ReadOperation

/** Database operations required by the recursive entity-graph algorithm. */
internal interface GraphStorage<Viewer : Any> {
  /** Prepare, execute, and decode the root entity query. */
  fun <Entity : EntEntity<*>> loadRoot(
    query: EntityQuery<Entity>,
    operation: ReadOperation,
    maximumRows: Int?,
    viewerContext: ViewerContext<Viewer>,
    lockMode: QueryLockMode = QueryLockMode.None,
  ): List<Entity>

  /** Load one selected relationship and retain how its targets correlate to the sources. */
  fun <Source : EntEntity<*>, Target : EntEntity<*>> loadRelationship(
    selection: EdgeSelection<Source, Target>,
    sources: List<Source>,
    context: RelationshipReadContext<Viewer>,
  ): LoadedRelationship<Source, Target>
}
