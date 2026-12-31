package entkt.runtime.query

import entkt.query.EntktInternal
import entkt.runtime.entity.EntEntity
import entkt.runtime.entity.EntityMapping

/** A loadable edge to a list of targets. */
@EntktInternal
class ToManyEdgeMapping<
  Source : EntEntity<*>,
  Target : EntEntity<*>,
>(
  name: String,
  storageName: String,
  source: EntityMapping<Source>,
  target: EntityMapping<Target>,
  traversal: EdgeTraversal<Source>?,
  storageStrategy: EdgeStorage<Source, Target>,
  private val attachTargets: (source: Source, targets: List<Target>) -> Source,
) : LoadableEdgeMapping<Source, Target>(name, storageName, source, target, traversal, storageStrategy) {
  /** A copy of [source] with this edge loaded as [targets], in their order. */
  fun attach(source: Source, targets: List<Target>): Source = attachTargets(source, targets)
}
