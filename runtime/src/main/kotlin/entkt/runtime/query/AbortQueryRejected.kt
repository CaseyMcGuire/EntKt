package entkt.runtime.query

import entkt.runtime.result.EntQueryRejectedException

/**
 * Internal marker thrown by [InterceptScope.reject] /
 * [GlobalInterceptScope.reject] to short-circuit the interceptor
 * chain. The framework catches this at the wrapper boundary and
 * converts it to the terminal's typed failure outcome.
 *
 * Public so generated wrapper code in a different module can catch
 * it; application code should never throw or catch this directly
 * (use `scope.reject(...)` to produce one).
 */
public class AbortQueryRejected public constructor(
  public val rejected: EntQueryRejectedException,
) : RuntimeException("query rejected by interceptor '${rejected.interceptor}': ${rejected.reason}")
