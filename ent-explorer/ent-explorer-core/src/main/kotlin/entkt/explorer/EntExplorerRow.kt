package entkt.explorer

/**
 * One rendered row. [id] is the route id string; [values] follow the
 * adapter's column order.
 */
data class EntExplorerRow(
  val id: String,
  val values: List<EntExplorerValue>,
)
