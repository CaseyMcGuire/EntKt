package entkt.runtime.result

/**
 * Where a LOAD denial arose: the terminal's root selection, or a related entity reached through
 * selected edges.
 *
 * Collection root denials are retained per entry; selected-edge denial fails
 * the entire graph. One [EntPrivacyDeniedException] never mixes both origins.
 * This lets [visibleOrNull] map only root denial to singular absence and
 * [deniedAsNull] map only denied root entries to null slots. Selecting an edge
 * can never turn a visible root into apparent absence.
 */
sealed interface LoadDenialOrigin {
  /** The denied row is the terminal's own selected root. */
  data object Root : LoadDenialOrigin

  /** The denied entity was reached through the non-empty selected-edge [steps]. */
  data class SelectedEdgePath(
    /** Complete path from the query root to the denied entity, outermost edge first. */
    val steps: List<SelectedEdgeStep>,
  ) : LoadDenialOrigin {
    init {
      require(steps.isNotEmpty()) { "SelectedEdgePath requires at least one edge" }
    }
  }
}
