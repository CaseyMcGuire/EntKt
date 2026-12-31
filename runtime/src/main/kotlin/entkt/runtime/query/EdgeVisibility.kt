package entkt.runtime.query

import entkt.query.EntktInternal

/** LOAD-privacy behavior requested for one selected edge. */
@EntktInternal
enum class EdgeVisibility {
  /** Fail the complete root read when a selected target is denied. */
  REQUIRE_VISIBLE,

  /** Omit denied targets from this edge without replacement scanning. */
  FILTER_INVISIBLE,
}
