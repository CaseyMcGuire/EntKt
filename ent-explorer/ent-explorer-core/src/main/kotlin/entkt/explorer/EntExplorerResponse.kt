package entkt.explorer

/** Framework-neutral response for the host to write out. */
data class EntExplorerResponse(
  val status: Int,
  val contentType: String = "text/html; charset=utf-8",
  val body: String,
  /**
   * True when the response must look like a route that does not exist, as for a caller who is not
   * authorized. A host should then answer with its own 404 and ignore [body].
   */
  val unmapped: Boolean = false,
)
