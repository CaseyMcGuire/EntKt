package entkt.runtime.mutation

import entkt.runtime.entity.EntEntity

/**
 * What an UPDATE rule receives. Every entity uses this class, through a generated
 * `<Entity>UpdateRuleInput` alias. Rules share one instance, so treat it as read-only.
 */
data class UpdateRuleInput<Entity : EntEntity<*>, Patch, Candidate : WriteCandidate<Entity>, EdgeChanges>(
  /** The stored row, as loaded for this update. */
  val before: Entity,
  /** The fields the caller and the before-hooks set. Every other field is `Unset`. */
  val requestedPatch: Patch,
  /** [requestedPatch] plus the fields filled in by an update default, such as `updatedAt`. These are written. */
  val effectivePatch: Patch,
  /** The values the row will have: [before] with [effectivePatch] applied. */
  val candidate: Candidate,
  /** The link-table targets this update adds and removes, for each edge. */
  val edgeChanges: EdgeChanges,
)
