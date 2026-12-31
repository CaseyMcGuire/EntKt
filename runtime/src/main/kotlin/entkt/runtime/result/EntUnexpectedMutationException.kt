package entkt.runtime.result

/**
 * An unexpected failure during mutation terminal execution: an
 * unclassified exception crossing an application callback boundary (hook,
 * validator, normalizer, derivation, privacy rule), an unrecognized
 * driver or materialization exception, an unavailable capability
 * discovered during execution, or an EntKt invariant failure. The
 * original exception is always preserved as [cause]; [writeState] is
 * EntKt's own assessment at the failing execution boundary — never a
 * state claim read from the foreign exception. Already-classified database
 * conflicts instead use [EntMutationDatabaseConflictException].
 */
class EntUnexpectedMutationException(
  writeState: MutationWriteState,
  cause: Exception,
) : EntMutationException(
  writeState,
  "Unexpected mutation failure with write state $writeState",
  cause,
)
