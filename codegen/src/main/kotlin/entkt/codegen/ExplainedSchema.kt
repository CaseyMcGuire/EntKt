package entkt.codegen

/**
 * Explain carries all three naming identities separately, because they
 * are independent and a reader needs to see which is which:
 * the schema class name ([entityName]), the generated client property
 * ([clientName]), and the storage table ([tableName]). Field and edge
 * entries follow the same split — `apiName` is the Kotlin declaration,
 * `name` stays the storage identifier the relational view is about.
 *
 * See `docs/02-schema.md#names`.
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
