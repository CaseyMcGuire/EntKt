package entkt.runtime.result

/**
 * Thrown when a root client or driver is used from inside a transaction
 * opened by that same root. Such work would otherwise run on a separate
 * connection and could commit independently of the surrounding transaction.
 */
class RootOperationInsideTransactionException : IllegalStateException(
  "An operation through a transaction's root client or driver cannot run inside its " +
    "withTransaction block; use the transaction-scoped client or driver supplied to the block",
)
