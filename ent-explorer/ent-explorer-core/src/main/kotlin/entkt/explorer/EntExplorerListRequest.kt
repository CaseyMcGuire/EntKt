package entkt.explorer

/** Parsed, validated list-page inputs handed to a generated adapter. */
data class EntExplorerListRequest(
  val filters: List<EntExplorerFilter>,
  val order: EntExplorerOrder?,
  /** Maximum rows to render on this page. */
  val pageSize: Int,
  /** Raw-window offset: `(page - 1) * pageSize`. */
  val offset: Int,
)
