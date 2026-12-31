package entkt.runtime.result

/**
 * Implemented by the exceptions that stand for a concurrency conflict. It does not say whether the
 * transaction committed or whether a retry is safe: read [TransactionResult.Failed.transactionState]
 * or [EntMutationException.writeState] for that.
 */
sealed interface EntConflictFailure
