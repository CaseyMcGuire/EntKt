package entkt.runtime.result

import entkt.query.EntktInternal

/**
 * The result of a generated mutation.
 *
 * `Success(value)` means the mutation did what was asked. Inside a transaction the caller opened,
 * the write is part of that transaction and is not committed yet.
 *
 * [Failed] means it did not produce its value. That does not mean nothing was written: the
 * exception's [EntMutationException.writeState] says what is known about the database.
 */
sealed interface MutationResult<out T> {
  /** The requested mutation terminal completed. */
  data class Success<T>(
    val value: T,
  ) : MutationResult<T>

  /**
   * The mutation did not produce its value. [exception] says why, and its
   * [EntMutationException.writeState] what is known about the database. Only entkt creates one.
   */
  @ConsistentCopyVisibility
  data class Failed internal constructor(
    val exception: EntMutationException,
  ) : MutationResult<Nothing>

  companion object {
    /**
     * Constructs [Failed] for generated code, which compiles in
     * the application module and cannot reach the internal
     * constructor. Guarded by the error-level [EntktInternal]
     * opt-in; also the initial test-fixture path for application
     * tests exercising exhaustive `Failed` branches.
     */
    @EntktInternal
    fun failedForInternalUse(
      exception: EntMutationException,
    ): MutationResult<Nothing> = Failed(exception)
  }

  /** Discard only the success value after execution; preserve failures and their write state unchanged. */
  @EntktInternal
  fun withoutValue(): MutationResult<Unit> = when (this) {
    is Success -> Success(Unit)
    is Failed -> this
  }

  /**
   * The value, or the stored [EntMutationException] thrown as it is. It does no I/O.
   *
   * A thrown exception does not mean the write was rolled back, so do not retry blindly. Read
   * [EntMutationException.writeState] first: `Committed` must not be repeated, `PersistenceUnknown`
   * needs a check or an idempotent retry, `TransactionPending` is settled by the transaction, and
   * `NotPersisted` means only that nothing was written. There is no `orNull()`, which would hide
   * these differences.
   */
  fun getOrThrow(): T = when (this) {
    is Success<T> -> value
    is Failed -> throw exception
  }
}
