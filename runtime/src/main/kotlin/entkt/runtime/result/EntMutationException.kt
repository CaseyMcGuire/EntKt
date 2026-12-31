package entkt.runtime.result

/**
 * Base of every mutation failure stored in [MutationResult.Failed].
 * [writeState] records what EntKt knows about the mutation's database
 * effect when the failure was produced, so the raw result and the
 * [getOrThrow] projection expose the same retry-safety information.
 *
 * Sealed because every direct failure kind is owned by the runtime
 * module: application callbacks and third-party drivers preserve
 * custom exceptions as *causes* (via [EntUnexpectedMutationException])
 * rather than adding hierarchy members. This permits exhaustive `when`
 * handling; adding a new direct subtype is consequently a
 * source-breaking algebra change that must be recorded as such.
 *
 * Only EntKt's classification points may place one of these directly in a
 * [MutationResult.Failed]. An exception crossing an application callback
 * boundary never supplies this mutation's write state. Already-classified
 * database conflicts retain their category via
 * [EntMutationDatabaseConflictException], using the boundary's state assessment.
 * Other callback exceptions are wrapped in [EntUnexpectedMutationException],
 * even if application code constructed an EntKt exception type.
 */
sealed class EntMutationException(
  val writeState: MutationWriteState,
  message: String,
  cause: Throwable? = null,
) : EntException(message, cause)
