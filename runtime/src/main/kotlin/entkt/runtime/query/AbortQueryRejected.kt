package entkt.runtime.query

import entkt.runtime.result.EntQueryRejectedException

/**
 * Thrown by `scope.reject(...)` to stop the interceptor chain; the framework turns it into the
 * read's failed result. It is public only so that generated code can catch it. Application code
 * calls `scope.reject(...)` and never throws or catches this.
 */
public class AbortQueryRejected public constructor(
  public val rejected: EntQueryRejectedException,
) : RuntimeException("query rejected by interceptor '${rejected.interceptor}': ${rejected.reason}")
