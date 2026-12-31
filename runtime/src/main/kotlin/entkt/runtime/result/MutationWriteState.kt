package entkt.runtime.result

/**
 * What entkt knows about the database after a mutation failed. Every [EntMutationException] has
 * one, and it decides whether a retry is safe. A successful mutation has none.
 */
enum class MutationWriteState {
  /**
   * The mutation has no durable effect. It did not execute, was
   * rejected before execution, or was rolled back successfully.
   */
  NotPersisted,

  /**
   * The mutation's SQL executed inside a caller-owned transaction
   * that remains open. The transaction owner still determines
   * whether it commits.
   */
  TransactionPending,

  /** EntKt received confirmation that the transaction committed. */
  Committed,

  /**
   * EntKt cannot determine whether the mutation committed, normally
   * because the driver connection failed during commit or outcome
   * confirmation. Never retried automatically; the affected
   * connection and transaction are treated as unusable.
   */
  PersistenceUnknown,
}
