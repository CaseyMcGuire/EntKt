package entkt.runtime.mutation

/**
 * Whether an update locks the row it changes.
 *
 * - [ReadCurrent], the default: the row is read without a lock, so another transaction can change
 *   or delete it between the rule checks and the write.
 * - [Pessimistic]: the row is locked when it is read, so what the rules checked is what is written.
 *   It needs a transaction ([TransactionRequiredException] without one) and a driver with row
 *   locks ([UnsupportedDriverCapabilityException] without). Both are checked before anything runs.
 */
enum class UpdateConsistency {
  ReadCurrent,
  Pessimistic,
}
