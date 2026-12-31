package entkt.runtime.query

import entkt.query.EntktInternal
import entkt.runtime.entity.EntEntity

/** Relationship metadata required specifically for selected-edge loading. */
@EntktInternal
interface LoadableEdgeMapping<
  Source : EntEntity<*>,
  Target : EntEntity<*>,
> : EdgeMapping<Source, Target> {
  /** Physical relationship strategy used to correlate source and target entities. */
  val storageStrategy: EdgeStorage<Source, Target>
}
