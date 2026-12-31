package entkt.explorer

import entkt.schema.FieldType

/** Display/filter metadata for one column, derived from the schema at codegen time. */
data class EntExplorerColumn(
  /** snake_case column name (stable filter/order key). */
  val name: String,
  val type: FieldType,
  val nullable: Boolean,
  val unique: Boolean,
  /** Redacted-by-default display contract from `.sensitive()`. */
  val sensitive: Boolean,
  /** Whether the explorer accepts filters on this column. */
  val filterable: Boolean,
  /** Whether the explorer accepts ordering by this column. */
  val orderable: Boolean,
  /**
   * Kotlin-facing type as codegen resolved it — `Instant`, `Priority`,
   * `List<HighlightRect>` — for schema pages. Empty means "derive a
   * display from [type]" (hand-built adapters).
   */
  val entType: String = "",
)
