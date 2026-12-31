package entkt.codegen

data class ExplainedForeignKey(
  val column: String,
  /** The generated FK property, e.g. `curatorId`. */
  val propertyName: String,
  val targetTable: String,
  val targetColumn: String,
  val nullable: Boolean,
  val onDelete: String,
  /** Storage name of the edge that owns this FK. */
  val sourceEdge: String,
  /** Kotlin declaration name of that edge. */
  val sourceEdgeApiName: String,
  val onUpdate: String,
  /** The constraint's name: the declared one, or the derived default. */
  val constraintName: String,
)
