package entkt.runtime.mutation

import entkt.runtime.entity.EntEntity

/**
 * What a DELETE rule receives: the entity being deleted, and the candidate with its values. Every
 * entity uses this class, through a generated `<Entity>DeleteRuleInput` alias. Rules share one
 * instance, so treat it as read-only.
 */
data class DeleteRuleInput<Entity : EntEntity<*>, Candidate : WriteCandidate<Entity>>(
  val entity: Entity,
  val candidate: Candidate,
)
