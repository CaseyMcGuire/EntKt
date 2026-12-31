package entkt.runtime.query

/**
 * Thrown by [requireLoaded] when the query did not load the edge. That is a mistake in the calling
 * code, so it is thrown and is not a failed result.
 */
class EdgeNotLoadedException : IllegalStateException(
  "Edge was not loaded; select it with the query's load{Edge} method before calling requireLoaded()",
)
