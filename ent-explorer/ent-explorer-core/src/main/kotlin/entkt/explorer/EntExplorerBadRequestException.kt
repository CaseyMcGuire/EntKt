package entkt.explorer

/**
 * Thrown by generated adapters for filters/orders they cannot translate
 * (unknown column, unsupported op for the type, unparseable value). The
 * explorer renders it as a 400 with the message — before any query executes.
 */
class EntExplorerBadRequestException(message: String) : RuntimeException(message)
