package entkt.runtime.mutation

import entkt.query.EntktInternal
import entkt.runtime.entity.EntEntity

/** Common entity association implemented by every generated mutation draft. */
@SubclassOptInRequired(EntktInternal::class)
interface MutationDraft<Entity : EntEntity<*>>
