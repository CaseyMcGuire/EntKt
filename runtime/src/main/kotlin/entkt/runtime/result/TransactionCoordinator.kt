package entkt.runtime.result

/**
 * Per-transaction state shared between the boundary loop and every
 * mutation terminal executed through the transaction-scoped client.
 *
 * Producing a `MutationResult.Failed` through a transaction client
 * marks the scope rollback-only and records the first mutation failure
 * in encounter order; later failures are retained and attached to the
 * first as suppressed exceptions. If the block returns normally while
 * rollback-only, the boundary rolls back instead of committing — the
 * fail-closed correctness backstop that makes ignoring a failed
 * mutation unable to commit earlier writes.
 */
class TransactionCoordinator internal constructor() {
  private val failures = mutableListOf<Exception>()

  /** True once any failure has been recorded. */
  val rollbackOnly: Boolean
    get() = synchronized(failures) { failures.isNotEmpty() }

  /**
   * Record a failure in encounter order and mark the scope
   * rollback-only. Recording the same exception instance twice
   * (e.g. once at Failed construction and again via [TransactionScope.orRollback])
   * keeps a single entry.
   */
  internal fun recordFailure(exception: Exception) {
    synchronized(failures) {
      if (failures.none { it === exception }) {
        failures.add(exception)
      }
    }
  }

  /** The first recorded failure, or null when nothing was recorded. */
  internal fun firstFailure(): Exception? = synchronized(failures) { failures.firstOrNull() }

  /**
   * Every recorded failure in encounter order. A snapshot — the
   * boundary attaches these to the primary transaction failure as
   * flat suppressed exceptions; nothing here mutates the recorded
   * exceptions themselves.
   */
  internal fun recordedFailures(): List<Exception> = synchronized(failures) { failures.toList() }
}
