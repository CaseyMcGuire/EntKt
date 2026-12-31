package entkt.runtime.result

/**
 * Thrown by [TransactionResult.getOrThrow] only when commit or rollback
 * could not be confirmed. The type itself represents
 * [TransactionFailureState.OutcomeUnknown]; [exception] is the exact
 * failure stored by [TransactionResult.Failed] and is also the standard
 * exception cause.
 *
 * Confirmed non-commit does not use a carrier exception: `getOrThrow()`
 * rethrows the stored exception directly so ordinary typed catches keep
 * working at application boundaries. The constructor is internal;
 * callers catch and inspect instances produced by EntKt rather than
 * fabricating transaction-outcome claims.
 */
class EntTransactionOutcomeUnknownException internal constructor(
  val exception: Exception,
) : EntException("Transaction outcome is unknown", exception)
