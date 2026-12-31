package entkt.runtime.query

import entkt.query.EntktInternal
import entkt.runtime.entity.EntEntity
import entkt.runtime.entity.EntityMapping

/** A loadable edge to at most one target. */
@EntktInternal
class ToOneEdgeMapping<
  Source : EntEntity<*>,
  Target : EntEntity<*>,
>(
  name: String,
  storageName: String,
  source: EntityMapping<Source>,
  target: EntityMapping<Target>,
  traversal: EdgeTraversal<Source>?,
  storageStrategy: EdgeStorage<Source, Target>,
  private val attachTarget: (source: Source, target: Target?) -> Source,
) : LoadableEdgeMapping<Source, Target>(name, storageName, source, target, traversal, storageStrategy) {
  /** A copy of [source] with this edge loaded as [target]. */
  fun attach(source: Source, target: Target?): Source = attachTarget(source, target)
}
