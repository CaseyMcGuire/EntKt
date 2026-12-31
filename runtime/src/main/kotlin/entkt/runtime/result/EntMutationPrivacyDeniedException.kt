package entkt.runtime.result

/**
 * A privacy decision surfaced by a mutation terminal was denied.
 *
 * [operation] identifies the privacy decision that was denied, not
 * necessarily the mutation terminal that initiated it: a pre-write
 * rejection carries the mutation's operation ([EntOperation.CREATE],
 * [EntOperation.UPDATE], [EntOperation.DELETE], or
 * [EntOperation.EDGE_MUTATION]), while returned-entity disclosure
 * denial from `saveAndLoad()` carries [EntOperation.LOAD]. [writeState]
 * independently reports the database effect — a returned-entity denial
 * after a committed write carries [MutationWriteState.Committed].
 *
 * [entityKey] is nullable because a create privacy denial may not yet
 * have a usable entity key. The key and the privacy-rule-supplied
 * [reason] are trusted diagnostic data; applications must not expose
 * them to untrusted clients without an explicit boundary mapping.
 *
 * A *read* LOAD denial uses [EntPrivacyDeniedException] instead.
 */
class EntMutationPrivacyDeniedException(
  writeState: MutationWriteState,
  val entityType: String,
  val operation: EntOperation,
  val entityKey: EntityKey?,
  val reason: String,
) : EntMutationException(
  writeState,
  "$operation denied on $entityType: $reason",
), EntPrivacyFailure
