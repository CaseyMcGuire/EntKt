package entkt.runtime.result

/**
 * The state of one transaction that its mutations share. A failed mutation marks the transaction
 * for rollback and is recorded; later failures are attached to the first as suppressed. A block
 * that returns normally after a failure is rolled back, so an ignored failure cannot commit.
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
