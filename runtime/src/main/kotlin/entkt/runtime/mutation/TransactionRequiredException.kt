package entkt.runtime.mutation

/**
 * Thrown when a write needs a transaction that the client is not in. It is thrown before any hook,
 * rule or database call runs, so nothing has been written.
 */
class TransactionRequiredException(message: String) : RuntimeException(message)
