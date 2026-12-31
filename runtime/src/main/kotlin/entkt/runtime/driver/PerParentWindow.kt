package entkt.runtime.driver

import entkt.query.EntktInternal

/**
 * Skip [offset] rows for each parent, then take up to [limit] rows in order.
 * A null limit includes all remaining rows. Drivers compute `offset + limit`
 * in `Long` or wider to avoid overflow.
 */
@EntktInternal
public data class PerParentWindow(
  val offset: Int,
  val limit: Int?,
) {
  init {
    require(offset >= 0) { "per-parent offset must be non-negative; was $offset" }
    require(limit == null || limit >= 0) { "per-parent limit must be non-negative; was $limit" }
  }
}
