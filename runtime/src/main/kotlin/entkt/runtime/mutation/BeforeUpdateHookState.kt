package entkt.runtime.mutation

import entkt.query.EntktInternal
import entkt.runtime.entity.EntEntity

/** Marker for immutable state transformed by before-update hooks. */
@SubclassOptInRequired(EntktInternal::class)
interface BeforeUpdateHookState<Entity : EntEntity<*>>
