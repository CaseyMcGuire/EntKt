package entkt.runtime.result

/**
 * The receiver of a `withTransaction { ... }` block. It provides `orRollback()` on read and mutation
 * results. Only the runtime creates one.
 */
class TransactionScope internal constructor(
  private val coordinator: TransactionCoordinator,
) {
  /**
   * The read's value, or its exception thrown so that the transaction rolls back. A failed read does
   * not mark the transaction for rollback by itself, so a read the block depends on uses this.
   */
  fun <T> ReadResult<T>.orRollback(): T = when (this) {
    is ReadResult.Success<T> -> value
    is ReadResult.Failed -> {
      coordinator.recordFailure(exception)
      throw AbortEntTransaction(exception)
    }
  }

  /**
   * Return every collection value, or roll back on a whole-query failure or any failed entry.
   * Apply [deniedAsNull] first when denied roots should be successful null entries instead.
   */
  fun <T> ReadCollectionResult<T>.orRollback(): List<T> = try {
    getOrThrow()
  } catch (e: java.util.concurrent.CancellationException) {
    throw e
  } catch (e: Exception) {
    coordinator.recordFailure(e)
    throw AbortEntTransaction(e)
  }

  /**
   * The mutation's value, or its exception thrown so that the block stops at once. The transaction
   * rolls back after a failed mutation even when its result is ignored.
   */
  fun <T> MutationResult<T>.orRollback(): T = when (this) {
    is MutationResult.Success<T> -> value
    is MutationResult.Failed -> {
      coordinator.recordFailure(exception)
      throw AbortEntTransaction(exception)
    }
  }
}
