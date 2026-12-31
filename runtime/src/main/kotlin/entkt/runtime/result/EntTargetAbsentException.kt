package entkt.runtime.result

/**
 * The row an update targets does not exist, or was gone before the write. Nothing was written. A
 * delete of an absent row is not a failure: `deleteById(id)` returns `Success(false)`.
 */
class EntTargetAbsentException(
  val entityType: String,
  val key: EntityKey,
) : EntMutationException(
  MutationWriteState.NotPersisted,
  "$entityType with ${key.field}=${key.value} not found",
)
