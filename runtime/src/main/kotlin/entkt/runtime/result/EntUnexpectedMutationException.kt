package entkt.runtime.result

/**
 * A failure during a mutation that entkt does not classify: an exception from a hook, rule or other
 * application callback, an unrecognized driver exception, or a broken invariant. [cause] is the
 * original exception. [writeState] is entkt's own assessment, never taken from the cause.
 */
class EntUnexpectedMutationException(
  writeState: MutationWriteState,
  cause: Exception,
) : EntMutationException(
  writeState,
  "Unexpected mutation failure with write state $writeState",
  cause,
)
