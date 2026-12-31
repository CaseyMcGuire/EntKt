package entkt.runtime.result

/**
 * Thrown by [TransactionResult.getOrThrow] when neither a commit nor a rollback could be confirmed.
 * [exception], also its cause, is the failure the result holds. When the transaction is known not
 * to have committed, `getOrThrow()` throws that failure itself.
 */
class EntTransactionOutcomeUnknownException internal constructor(
  val exception: Exception,
) : EntException("Transaction outcome is unknown", exception)
