package entkt.runtime.result

/**
 * A database concurrency conflict, outside of a mutation. [code] is the driver's code and [cause]
 * the database exception. It says nothing about what was persisted or committed. Inside a mutation
 * it becomes the cause of an [EntMutationDatabaseConflictException].
 */
class EntDatabaseConflictException(
  val code: String?,
  message: String,
  cause: Exception,
) : EntException(message, cause), EntConflictFailure
