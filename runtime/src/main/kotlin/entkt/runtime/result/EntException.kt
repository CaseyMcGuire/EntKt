package entkt.runtime.result

/**
 * Base class for framework-created exceptions. Each typed subclass
 * carries its structured payload as direct properties — the supported
 * inspection surface. Callers do not parse exception messages, and no
 * subclass wraps a universal error payload.
 *
 * Framework-created exceptions retain ordinary JVM stack traces. This
 * is an intentional initial cost: the getOrThrow projections throw the
 * stored exception directly, and suppressing stack capture would make
 * privacy, validation, and other typed failures harder to diagnose.
 */
abstract class EntException(
  message: String,
  cause: Throwable? = null,
) : RuntimeException(message, cause)
