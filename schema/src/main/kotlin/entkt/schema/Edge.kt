package entkt.schema

data class Edge(
  /** Relationship identifier, taken verbatim from the delegated Kotlin property. */
  val name: String,
  val target: EntSchema,
  val kind: EdgeKind,
  val ref: String? = null,
  val comment: String? = null,
  /**
   * Kotlin `val` name of the delegated schema property that declared
   * this edge — the name every generated edge API and internal lookup uses.
   * Physical FK columns live in [EdgeKind.BelongsTo.column], independently
   * of this name.
   *
   * Bound by the edge builder's `provideDelegate` during schema
   * construction. Nullable only for a builder that was registered but
   * never bound, which [EntSchema.findDeclarationProblems] reports.
   *
   * See `docs/02-schema.md#names`.
   */
  val declarationName: String? = null,
)
