package entkt.explorer

/**
 * One page of results. [hasNext] is null when the entity has row-level privacy: the explorer then
 * always offers a next page, so that the link does not reveal whether denied rows follow.
 */
data class EntExplorerListResult(
  val rows: List<EntExplorerRow>,
  val hasNext: Boolean? = null,
  /** True when root LOAD denial replaced the strict page with an empty result. */
  val privacyFiltered: Boolean = false,
)
