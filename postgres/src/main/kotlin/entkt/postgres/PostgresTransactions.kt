package entkt.postgres

import java.sql.Connection

/**
 * How the two places that drive a JDBC transaction clean up: [PostgresDriver.withTransaction] and
 * the multi-statement helper of [PostgresOperations]. Cleanup never changes what the caller sees
 * and never decides whether the transaction committed.
 */

/**
 * Rolls back [conn]. A failure of the rollback is added to [cause] as suppressed and does not
 * replace it. Returns whether the rollback succeeded; pass that to [restoreAutoCommit].
 */
internal fun rollbackAttributingFailure(conn: Connection, cause: Throwable): Boolean =
  try {
    conn.rollback()
    true
  } catch (rollbackFailure: Throwable) {
    if (rollbackFailure !is Exception) {
      // JVM errors cannot be represented by the transaction
      // result algebra, so they still escape with the original
      // failure retained as context.
      if (rollbackFailure !== cause) rollbackFailure.addSuppressed(cause)
      throw rollbackFailure
    }
    if (rollbackFailure !== cause) cause.addSuppressed(rollbackFailure)
    false
  }

/**
 * Turns autocommit back on, but only when the transaction was committed or rolled back. Turning
 * it on with a transaction still open commits that transaction, so after a failed rollback this
 * does nothing and the caller closes the connection, which rolls back.
 *
 * A failure here is added to [propagating] as suppressed. When [propagating] is null the
 * transaction committed, and the failure is dropped: reporting it would invite a retry of work
 * that is already saved.
 */
internal fun restoreAutoCommit(conn: Connection, propagating: Throwable?, transactionResolved: Boolean) {
  if (!transactionResolved) return
  try {
    conn.autoCommit = true
  } catch (restoreFailure: Throwable) {
    if (propagating != null && propagating !== restoreFailure) {
      propagating.addSuppressed(restoreFailure)
    }
  }
}

/**
 * Closes [conn]. A failure of the close is added to [propagating] as suppressed, or dropped when
 * there is none. `use` would throw it after a block that succeeded, and a write in autocommit is
 * already saved by then, so the caller would see a failure for work that happened.
 */
internal fun closeAttributingFailure(conn: Connection, propagating: Throwable?) {
  try {
    conn.close()
  } catch (closeFailure: Throwable) {
    if (propagating != null && propagating !== closeFailure) {
      propagating.addSuppressed(closeFailure)
    }
  }
}

/**
 * Like `use`, except that a failure of the close after a block that succeeded is dropped instead
 * of thrown, for the reason given on [closeAttributingFailure]. A failure of the close while the
 * block is failing is added as suppressed, as `use` does.
 */
internal inline fun <T : AutoCloseable?, R> T.useQuietClose(block: (T) -> R): R {
  var propagating: Throwable? = null
  try {
    return block(this)
  } catch (e: Throwable) {
    propagating = e
    throw e
  } finally {
    try {
      this?.close()
    } catch (closeFailure: Throwable) {
      if (propagating != null && propagating !== closeFailure) {
        propagating.addSuppressed(closeFailure)
      }
    }
  }
}
