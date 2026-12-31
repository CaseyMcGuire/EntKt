package entkt.runtime.result

/**
 * A privacy rule denied something a mutation did. [operation] is what was denied: the mutation
 * itself, or [EntOperation.LOAD] when `saveAndLoad()` wrote the row and could not return it. In
 * that case [writeState] is [MutationWriteState.Committed].
 *
 * [entityKey] is null when a create was denied before it had a key. The key and the rule's
 * [reason] are for diagnostics; do not show them to untrusted clients. A denied read uses
 * [EntPrivacyDeniedException].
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
