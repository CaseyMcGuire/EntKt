package entkt.codegen

data class ExplainedThrough(
  val junctionTable: String,
  /** Storage name of the junction edge pointing at the source schema. */
  val sourceEdge: String,
  /** Kotlin declaration name of that junction edge. */
  val sourceEdgeApiName: String,
  /** Storage name of the junction edge pointing at the target schema. */
  val targetEdge: String,
  /** Kotlin declaration name of that junction edge. */
  val targetEdgeApiName: String,
  /**
   * The concrete link-table mutation surface this edge exposes:
   * `["add", "remove", "set"]` for a `throughLink` edge, or `null` for
   * a `throughEntity` edge, which is mutated through its junction repo.
   */
  val writeHelpers: List<String>? = null,
)
