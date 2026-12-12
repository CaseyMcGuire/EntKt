package entkt.runtime.mutation

import entkt.query.EntktInternal
import entkt.runtime.entity.EntEntity

/** Marker for schema-specific writable values evaluated by mutation rules for [Entity]. */
@SubclassOptInRequired(EntktInternal::class)
interface WriteCandidate<Entity : EntEntity<*>>
