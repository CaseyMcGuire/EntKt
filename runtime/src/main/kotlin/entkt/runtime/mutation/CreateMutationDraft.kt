package entkt.runtime.mutation

import entkt.query.EntktInternal
import entkt.runtime.entity.EntEntity

/** A generated draft containing changes for creating one [Entity]. */
@OptIn(EntktInternal::class)
@SubclassOptInRequired(EntktInternal::class)
interface CreateMutationDraft<Entity : EntEntity<*>> : MutationDraft<Entity>
