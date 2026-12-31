package entkt.runtime.mutation

/**
 * Thrown when an update asks for something the driver cannot do, such as
 * `UpdateConsistency.Pessimistic` on a driver without row locks. It is thrown before any hook, rule
 * or database call runs, so nothing has been written.
 */
class UnsupportedDriverCapabilityException(message: String) : RuntimeException(message)
