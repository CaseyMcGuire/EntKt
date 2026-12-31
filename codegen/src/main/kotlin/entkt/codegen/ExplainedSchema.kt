package entkt.codegen

/**
 * One schema as the explain output shows it. It keeps the three names apart: the schema class
 * ([entityName]), the client property ([clientName]) and the table ([tableName]). Fields and
 * edges do the same: `apiName` is the Kotlin declaration and `name` the storage name.
 */
data class ExplainedSchema(
  val entityName: String,
  /** The generated client property: `client.<clientName>`. */
  val clientName: String,
  val tableName: String,
  val id: ExplainedId,
  val fields: List<ExplainedField>,
  val foreignKeys: List<ExplainedForeignKey>,
  val edges: List<ExplainedEdge>,
  val indexes: List<ExplainedIndex>,
)
