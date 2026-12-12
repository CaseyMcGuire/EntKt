package entkt.runtime.mutation

import entkt.query.EntktInternal
import entkt.runtime.entity.EntEntity

/** A generated draft containing changes for updating one [Entity]. */
@OptIn(EntktInternal::class)
@SubclassOptInRequired(EntktInternal::class)
interface UpdateMutationDraft<Entity : EntEntity<*>> : MutationDraft<Entity>
