package entkt.runtime.result

/**
 * A recognized database constraint (UNIQUE, FOREIGN KEY, CHECK, …)
 * rejected the write and the framework-owned write transaction was
 * confirmed rolled back — hence always
 * [MutationWriteState.NotPersisted] by construction. The original
 * driver exception is preserved as [cause]; [driverCode] is the
 * driver-specific code (e.g. PostgreSQL SQLSTATE `"23505"`).
 */
class EntConstraintViolationException(
  val entityType: String,
  val operation: EntOperation,
  val constraint: String?,
  val field: String?,
  val driverCode: String?,
  message: String,
  cause: Exception,
) : EntMutationException(MutationWriteState.NotPersisted, message, cause)
