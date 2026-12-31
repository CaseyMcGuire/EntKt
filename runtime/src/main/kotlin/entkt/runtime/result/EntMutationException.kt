package entkt.runtime.result

/**
 * The base of every failure in a [MutationResult.Failed]. [writeState] says what is known about the
 * mutation's effect on the database, which decides whether a retry is safe.
 *
 * It is sealed so that a `when` over it can be exhaustive. An exception from application code or a
 * driver never becomes one of these directly: it is kept as the cause of an
 * [EntUnexpectedMutationException], and the write state is always entkt's own assessment.
 */
sealed class EntMutationException(
  val writeState: MutationWriteState,
  message: String,
  cause: Throwable? = null,
) : EntException(message, cause)
