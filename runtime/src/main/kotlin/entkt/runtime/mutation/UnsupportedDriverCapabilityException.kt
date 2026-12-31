package entkt.runtime.mutation

/**
 * Thrown by the runtime update lifecycle when the requested consistency mode (or
 * a multi-write helper) needs a driver capability the configured
 * [DatabaseDriver] doesn't expose — e.g. `UpdateConsistency.Pessimistic` on a
 * driver that reports `supportsReadRowForUpdate = false`.
 *
 * The save throws *before* hooks, privacy, validation, driver reads,
 * or driver writes, so this exception is never racy with partial
 * writes.
 */
class UnsupportedDriverCapabilityException(message: String) : RuntimeException(message)
