package entkt.runtime.result

/**
 * The base of the exceptions entkt creates. Each subclass has its details as properties; do not
 * parse the message.
 */
abstract class EntException(
  message: String,
  cause: Throwable? = null,
) : RuntimeException(message, cause)
