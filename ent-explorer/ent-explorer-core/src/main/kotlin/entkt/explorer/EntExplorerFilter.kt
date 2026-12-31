package entkt.explorer

data class EntExplorerFilter(
  val column: String,
  val op: EntExplorerFilterOp,
  val value: String?,
)
