package entkt.runtime.mutation

/**
 * Per-save owner-row-stability mode for generated `update(...)` saves
 * (transaction locking).
 *
 * - [ReadCurrent]: the default. The owner row is read but not locked
 *   before hooks, privacy, validation, and writes. Another transaction
 *   may change the owner row's scalar fields or delete it between the
 *   read and the write — the staleness window from id-rooted update behavior's
 *   id-based update roots.
 * - [Pessimistic]: the owner row is read under a true row lock
 *   (`SELECT ... FOR UPDATE`-equivalent) before hooks, privacy,
 *   validation, and writes. The checked owner state stays stable
 *   through the write.
 *
 * `Pessimistic` requires a transaction-scoped client and a driver
 * that reports `supportsReadRowForUpdate = true`. Both checks fire
 * at the start of `save()`, before any observable work — a missing
 * transaction throws [TransactionRequiredException], a driver without
 * true row-lock support throws [UnsupportedDriverCapabilityException].
 */
enum class UpdateConsistency {
  ReadCurrent,
  Pessimistic,
}
