package entkt.runtime.result

/**
 * Internal control-flow signal thrown by [TransactionScope.orRollback]
 * to stop the transaction block. The boundary in [runEntTransaction]
 * recognizes it in the driver's failed outcome and reports [cause] as
 * the transaction failure; it never escapes `withTransaction()`.
 */
internal class AbortEntTransaction(
  override val cause: Exception,
) : RuntimeException("transaction aborted: ${cause.message}", cause)
