package entkt.codegen

data class ExplainedEdge(
  /** Storage edge name — the driver's edge-lookup key. */
  val name: String,
  /** Kotlin declaration name — the generated edge API. */
  val apiName: String,
  val kind: String,
  val targetSchema: String,
  val fkColumn: String? = null,
  /** Storage name of the inverse edge on the target schema. */
  val inverse: String? = null,
  /** Kotlin declaration name of that inverse edge. */
  val inverseApiName: String? = null,
  val through: ExplainedThrough? = null,
  val comment: String? = null,
)
