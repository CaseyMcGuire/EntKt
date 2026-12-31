package entkt.runtime.result

/**
 * A database conflict that reached a mutation, such as one from a locking read in a hook or from a
 * commit. [cause] is the conflict and [code] the driver's code. [writeState] may be committed or
 * unknown, so the conflict alone does not make a retry safe.
 */
class EntMutationDatabaseConflictException internal constructor(
  writeState: MutationWriteState,
  override val cause: EntDatabaseConflictException,
) : EntMutationException(
  writeState,
  "Database conflict during mutation with write state $writeState",
  cause,
), EntConflictFailure {
  val code: String?
    get() = cause.code
}
