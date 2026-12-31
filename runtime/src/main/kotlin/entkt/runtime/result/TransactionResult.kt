package entkt.runtime.result

import entkt.query.EntktInternal
import entkt.runtime.driver.DatabaseDriver
import entkt.runtime.driver.DriverTransactionResult
import entkt.runtime.driver.IsolationLevel

/**
 * The result of `withTransaction`. `Success(value)` is returned only after the commit is
 * confirmed. [Failed] does not hold the block's value; its [Failed.transactionState] is either
 * [TransactionFailureState.NotCommitted] or [TransactionFailureState.OutcomeUnknown].
 */
sealed interface TransactionResult<out T> {
  /** The transaction committed; [value] is the block's return value. */
  data class Success<T>(
    val value: T,
  ) : TransactionResult<T>

  /**
   * The transaction did not commit, or its outcome is unknown.
   * [exception] is the failure that stopped the block or boundary;
   * only EntKt constructs this variant.
   */
  @ConsistentCopyVisibility
  data class Failed internal constructor(
    val exception: Exception,
    val transactionState: TransactionFailureState,
  ) : TransactionResult<Nothing>

  companion object {
    /**
     * Constructs [Failed] for generated code, which compiles in
     * the application module and cannot reach the internal
     * constructor. Guarded by the error-level [EntktInternal]
     * opt-in; also the initial test-fixture path.
     */
    @EntktInternal
    fun failedForInternalUse(
      exception: Exception,
      transactionState: TransactionFailureState,
    ): TransactionResult<Nothing> = Failed(exception, transactionState)
  }

  /**
   * The block's value. When the transaction is known not to have committed, the stored exception is
   * thrown as it is. When that is not known, [EntTransactionOutcomeUnknownException] is thrown with
   * it as the cause. It does no I/O.
   *
   * A mutation exception thrown here keeps the write state it had when the mutation failed, such as
   * `TransactionPending`; how the transaction ended is told by which exception is thrown.
   *
   * Do not retry blindly. After an unknown outcome the transaction may have committed, and after a
   * known rollback the block may still have had effects outside the transaction.
   */
  fun getOrThrow(): T = when (this) {
    is Success<T> -> value
    is Failed -> when (transactionState) {
      TransactionFailureState.NotCommitted -> throw exception
      TransactionFailureState.OutcomeUnknown -> throw EntTransactionOutcomeUnknownException(exception)
    }
  }
}

/**
 * Runs a client transaction. [driver] must be the root driver. [makeTxClient] builds the client
 * the block uses, wired to the [TransactionCoordinator]. An isolation level the driver does not
 * support fails before either runs, as `NotCommitted`.
 *
 * - The block returns and no mutation failed: commit, then `Success(value)`.
 * - The block stops with `orRollback()` or throws: that exception is the failure, with recorded
 *   mutation failures suppressed on it; `NotCommitted` when the rollback is confirmed, else
 *   `OutcomeUnknown`.
 * - The block returns after a mutation failed: roll back; the first recorded failure is the
 *   failure, with the later ones suppressed on it.
 * - The commit fails: the driver's exception and outcome are kept.
 * - A `CancellationException` is rethrown only after a confirmed rollback. A JVM `Error` is
 *   rethrown.
 */
internal fun <C, T> runEntTransaction(
  driver: DatabaseDriver,
  makeTxClient: (DatabaseDriver, TransactionCoordinator) -> C,
  isolation: IsolationLevel? = null,
  block: TransactionScope.(C) -> T,
): TransactionResult<T> {
  // The result boundary begins with this call, so even the
  // transaction-posture read is inside it: an ordinary exception
  // from a third-party driver's [DatabaseDriver.inTransaction] becomes
  // Failed(NotCommitted) — nothing began — rather than escaping the
  // algebra. The nested-transaction rejection itself stays a thrown
  // exception by contract, so it is raised outside the capture.
  val nested = try {
    driver.inTransaction
  } catch (e: java.util.concurrent.CancellationException) {
    throw e
  } catch (e: Exception) {
    return TransactionResult.Failed(e, TransactionFailureState.NotCommitted)
  }
  if (nested) {
    throw NestedTransactionUnsupportedException()
  }
  val coordinator = TransactionCoordinator()
  val scope = TransactionScope(coordinator)

  val driverResult: DriverTransactionResult<T> = try {
    driver.withTransaction(isolation = isolation) { txDriver ->
      val txClient = makeTxClient(txDriver, coordinator)
      val value = scope.block(txClient)
      if (coordinator.rollbackOnly) {
        // Fail-closed backstop: a recorded mutation failure whose
        // result was ignored must not commit earlier writes. The
        // throw makes the driver roll back; the boundary below
        // reports the first recorded failure as primary (RFC
        // precedence rule for a normal return while rollback-only).
        throw AbortEntTransaction(coordinator.firstFailure()!!)
      }
      value
    }
  } catch (e: java.util.concurrent.CancellationException) {
    throw e
  } catch (e: Exception) {
    // The driver SPI returns ordinary mid-transaction failures
    // structurally and only throws cancellation, JVM errors, and
    // pre-begin failures (connection acquisition, setup). A thrown
    // ordinary exception therefore means no transaction began.
    return TransactionResult.Failed(e, TransactionFailureState.NotCommitted)
  }

  return when (driverResult) {
    is DriverTransactionResult.Success -> TransactionResult.Success(driverResult.value)
    is DriverTransactionResult.Failed -> {
      val cause = driverResult.exception
      // The exit cause is primary: for an orRollback() exit or
      // the rollback-only backstop that is the abort's stored
      // cause (the backstop stores the first recorded failure);
      // for a block- or commit-thrown exception it is the
      // exception itself.
      val primary: Exception = if (cause is AbortEntTransaction) cause.cause else cause
      if (cause is AbortEntTransaction) {
        // The driver attached rollback/cleanup failures to the
        // abort wrapper it stored; the wrapper is discarded, so
        // transfer them onto the reported primary.
        for (cleanup in cause.suppressed) {
          if (cleanup !== primary && primary.suppressed.none { it === cleanup }) {
            primary.addSuppressed(cleanup)
          }
        }
      }
      // Distinct recorded mutation failures attach to the primary
      // as FLAT suppressed exceptions in encounter order; the
      // recorded exceptions themselves are never mutated.
      for (recorded in coordinator.recordedFailures()) {
        if (recorded !== primary && primary.suppressed.none { it === recorded }) {
          primary.addSuppressed(recorded)
        }
      }
      TransactionResult.Failed(primary, driverResult.transactionState)
    }
  }
}
