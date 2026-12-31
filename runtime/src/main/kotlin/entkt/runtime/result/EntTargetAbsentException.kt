package entkt.runtime.result

/**
 * The mutation's target row does not exist. Produced by `update(id)`
 * pipelines when the target is absent at load time or vanished before
 * the write. Always [MutationWriteState.NotPersisted] by construction.
 *
 * Idempotent deletes never produce this: `deleteById(id)` reports
 * `Success(false)` when the row is already absent.
 */
class EntTargetAbsentException(
  val entityType: String,
  val key: EntityKey,
) : EntMutationException(
  MutationWriteState.NotPersisted,
  "$entityType with ${key.field}=${key.value} not found",
)
