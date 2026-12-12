package entkt.runtime.mutation

import entkt.query.EntktInternal
import entkt.runtime.entity.EntEntity

/** Marker for immutable state transformed by before-create hooks. */
@SubclassOptInRequired(EntktInternal::class)
interface BeforeCreateHookState<Entity : EntEntity<*>>
