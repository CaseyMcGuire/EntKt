package entkt.runtime.result

/**
 * A query was put together in a way the generated API does not allow, such as loading the same
 * edge twice. `load{Name}` and `query{Name}` throw it at once; a terminal that finds the problem
 * returns it as a [ReadResult.Failed] before any interceptor or database call. A query that an
 * interceptor rejects is an [EntQueryRejectedException].
 */
class EntQueryConfigurationException(
  val entityType: String,
  val reason: String,
) : EntException(reason)
