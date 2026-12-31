package entkt.runtime.query

import entkt.query.EntktInternal
import entkt.runtime.entity.EntEntity
import entkt.runtime.entity.EntityMapping

/** An edge that a query can load with its entities. */
@EntktInternal
abstract class LoadableEdgeMapping<
  Source : EntEntity<*>,
  Target : EntEntity<*>,
>(
  name: String,
  storageName: String,
  source: EntityMapping<Source>,
  target: EntityMapping<Target>,
  traversal: EdgeTraversal<Source>?,
  /** How the tables are joined, and how a source entity is matched with its targets. */
  val storageStrategy: EdgeStorage<Source, Target>,
) : EdgeMapping<Source, Target>(name, storageName, source, target, traversal)
