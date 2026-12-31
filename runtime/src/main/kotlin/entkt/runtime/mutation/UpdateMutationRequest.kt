package entkt.runtime.mutation

import entkt.query.EntktInternal

/** Per-operation state passed from [PendingUpdateMutation] to an entity repository. */
@EntktInternal
data class UpdateMutationRequest<Draft : UpdateMutationDraft<*>>(
  val id: Any,
  val draft: Draft,
  val consistency: UpdateConsistency,
  val relationshipLocking: RelationshipLocking,
)
