package entkt.runtime.result

/**
 * How a failed transaction boundary left the database. Deliberately
 * narrower than [MutationWriteState]: a completed transaction cannot
 * be pending, and no operation can fail after a confirmed commit, so
 * only the not-committed and unknown outcomes are representable.
 */
enum class TransactionFailureState {
  /**
   * The transaction did not commit: it never began, rolled back, or its
   * commit was definitively rejected.
   */
  NotCommitted,

  /**
   * Whether the transaction committed could not be established. A failed
   * commit may already have taken effect; a later rollback alone cannot
   * rule that out. Never retried automatically.
   */
  OutcomeUnknown,
}
