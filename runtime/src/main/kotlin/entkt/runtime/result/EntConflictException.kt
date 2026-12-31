package entkt.runtime.result

/**
 * An expected concurrency or compare-and-set conflict. Always
 * [MutationWriteState.NotPersisted] by construction — recognized
 * conflicts are statement-level failures whose effect did not persist.
 * A conflict detected from an affected-row count may have no
 * underlying [cause].
 */
class EntConflictException(
  val entityType: String,
  val operation: EntOperation,
  val code: String?,
  message: String,
  cause: Exception? = null,
) : EntMutationException(MutationWriteState.NotPersisted, message, cause), EntConflictFailure
