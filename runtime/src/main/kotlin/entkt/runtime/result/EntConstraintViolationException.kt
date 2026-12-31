package entkt.runtime.result

/**
 * A database constraint, such as UNIQUE or FOREIGN KEY, rejected the write, and the write was
 * rolled back. [cause] is the driver's exception and [driverCode] its code, such as PostgreSQL's
 * `23505`.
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
