package entkt.runtime.mutation

import entkt.query.EntktInternal
import entkt.runtime.entity.EntEntity

/** Marker for a schema-specific snapshot of pending edge operations. */
@SubclassOptInRequired(EntktInternal::class)
interface UpdatePendingEdges<Entity : EntEntity<*>>
