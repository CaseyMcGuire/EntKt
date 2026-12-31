package entkt.runtime.driver

import entkt.runtime.result.TransactionFailureState

/**
 * What [DatabaseDriver.withTransaction] reports: whether the transaction committed. A driver builds
 * this, and never a `ReadResult`, `MutationResult` or `TransactionResult`. Both variants have
 * public constructors because third-party drivers build them. [DatabaseDriver.withTransaction]
 * states which outcome each case must produce.
 */
sealed interface DriverTransactionResult<out T> {
  /** Commit confirmed; [value] is the block's return value. */
  data class Success<T>(
    val value: T,
  ) : DriverTransactionResult<T>

  /**
   * The transaction did not commit ([TransactionFailureState.NotCommitted],
   * rollback or commit rejection confirmed) or its outcome could not be
   * established ([TransactionFailureState.OutcomeUnknown]). [exception]
   * is the ordinary or classified exception that stopped the block or
   * boundary, with any rollback/cleanup failures attached as suppressed.
   */
  data class Failed(
    val exception: Exception,
    val transactionState: TransactionFailureState,
  ) : DriverTransactionResult<Nothing>
}
