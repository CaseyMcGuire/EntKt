package entkt.runtime.result

/**
 * Receiver scope of the `withTransaction { tx -> ... }` block,
 * providing the [orRollback] projections. Constructed only by the
 * runtime transaction boundary ([runEntTransaction]) — never by
 * application or generated code — which is what lets the constructor
 * stay internal even though generated clients compile in the
 * application module.
 */
class TransactionScope internal constructor(
  private val coordinator: TransactionCoordinator,
) {
  /**
   * Return a successful read value, or use the stored exception to
   * stop the block so the current transaction boundary rolls back.
   *
   * Read failures do not mark the scope rollback-only merely by
   * being constructed — a caller may legitimately transform root
   * LOAD denial with [visibleOrNull] — so a *required* read uses
   * this projection. (A database read failure that puts the
   * underlying transaction into an aborted state still fails the
   * boundary regardless.)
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
   * Return a successful mutation value, or use the stored exception
   * to stop the block so the current transaction boundary rolls
   * back. This is the ordinary composition style: it stops dependent
   * code immediately. It is not required for transaction safety —
   * a failed transaction-client mutation has already marked the
   * scope rollback-only even if its result is ignored.
   */
  fun <T> MutationResult<T>.orRollback(): T = when (this) {
    is MutationResult.Success<T> -> value
    is MutationResult.Failed -> {
      coordinator.recordFailure(exception)
      throw AbortEntTransaction(exception)
    }
  }
}
