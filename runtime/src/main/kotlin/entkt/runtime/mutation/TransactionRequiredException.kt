package entkt.runtime.mutation

/**
 * Thrown by generated saves when the client's
 * [TransactionRequirement] is not satisfied — e.g. a write under
 * [TransactionRequirement.RequiredForAllWrites] called on a normal
 * (non-transactional) client. The save throws *before* hooks,
 * privacy, validation, driver reads, or driver writes, so this
 * exception is never racy with partial writes.
 */
class TransactionRequiredException(message: String) : RuntimeException(message)
