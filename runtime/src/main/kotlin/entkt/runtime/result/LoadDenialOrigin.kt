package entkt.runtime.result

/**
 * Where a LOAD denial arose: at a row the read selected itself, or at one reached through a loaded
 * edge. Only the first can be turned into an absent result, by [visibleOrNull] or [deniedAsNull];
 * a denial on a loaded edge fails the whole read.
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
