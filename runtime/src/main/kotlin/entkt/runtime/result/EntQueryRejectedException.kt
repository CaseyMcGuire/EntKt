package entkt.runtime.result

/**
 * A read-path interceptor rejected the query before driver execution.
 * Stored in [ReadResult.Failed] by canonical data terminals. [interceptor] is the rejecting
 * interceptor's stable registration name (or `"framework:<id>"`).
 */
class EntQueryRejectedException(
  val entityType: String,
  val reason: String,
  val code: String?,
  val interceptor: String,
) : EntException(reason)
