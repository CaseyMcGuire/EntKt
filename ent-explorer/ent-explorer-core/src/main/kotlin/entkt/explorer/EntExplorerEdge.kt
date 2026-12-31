package entkt.explorer

/**
 * One edge as the explorer shows it. With [localFkColumn] the row links to the target's detail
 * page; with [targetFilterColumn] it links to the target's list, filtered to this row. With neither
 * (many-to-many) it is plain text. A link does not mean the target row is readable.
 */
data class EntExplorerEdge(
  val name: String,
  /** Route name of the target entity, or null when the target is not viewable. */
  val targetRouteName: String?,
  /** "to-one", "to-many", "many-to-many" — display only. */
  val cardinality: String,
  val localFkColumn: String? = null,
  val targetFilterColumn: String? = null,
)
