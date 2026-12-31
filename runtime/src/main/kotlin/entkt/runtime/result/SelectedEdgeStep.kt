package entkt.runtime.result

/** One selected edge in the path from a query root to a denied related entity. */
data class SelectedEdgeStep(
  /** Entity type on which the selected edge is declared. */
  val sourceEntityType: String,

  /** Declaration-derived name of the selected edge. */
  val edgeName: String,

  /** Entity type reached through the selected edge. */
  val targetEntityType: String,
)
