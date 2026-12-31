package entkt.runtime.query

import entkt.query.EntktInternal
import entkt.runtime.entity.EntEntity

/** Attach an ordered target list to an immutable source entity. */
@EntktInternal
interface ToManyEdgeMapping<
  Source : EntEntity<*>,
  Target : EntEntity<*>,
> : LoadableEdgeMapping<Source, Target> {
  fun attach(source: Source, targets: List<Target>): Source
}
