package entkt.runtime.query

import entkt.query.EntktInternal
import entkt.runtime.entity.EntEntity

/** Attach one nullable target to an immutable source entity. */
@EntktInternal
interface ToOneEdgeMapping<
  Source : EntEntity<*>,
  Target : EntEntity<*>,
> : LoadableEdgeMapping<Source, Target> {
  fun attach(source: Source, target: Target?): Source
}
