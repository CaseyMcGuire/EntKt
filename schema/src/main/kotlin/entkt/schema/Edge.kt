package entkt.schema

data class Edge(
  /** Relationship identifier, taken verbatim from the delegated Kotlin property. */
  val name: String,
  val target: EntSchema,
  val kind: EdgeKind,
  val ref: String? = null,
  val comment: String? = null,
  /**
   * The name of the `val` that declared the edge, which every generated edge API uses. Null only for
   * a builder that was never bound, which [EntSchema.findDeclarationProblems] reports.
   */
  val declarationName: String? = null,
)
