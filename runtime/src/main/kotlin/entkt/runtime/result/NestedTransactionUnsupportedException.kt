package entkt.runtime.result

/**
 * Thrown when `withTransaction()` is called on a transaction-scoped
 * driver, before the nested block or any nested transaction I/O runs.
 * Generated transaction clients omit `withTransaction()` entirely, so
 * the equivalent client-level misuse does not compile.
 */
class NestedTransactionUnsupportedException : IllegalStateException(
  "Nested withTransaction() is not supported",
)
