package entkt.migrations

/** One column of a table, as a schema declares it or as the database reports it. */
data class DatabaseColumn(
  val name: String,
  /** Canonical SQL type, such as `text`, `integer` or `serial`. */
  val sqlType: String,
  val nullable: Boolean,
  val primaryKey: Boolean,
  /** The SQL `DEFAULT` expression, or null. The differ compares it through [ColumnDefaultNormalizer]. */
  val default: String? = null,
  /** The extension the column's type needs, such as `vector`, or null. */
  val requiredExtension: String? = null,
  /**
   * The expression of a `GENERATED ALWAYS AS (...) STORED` column in the database, or null. A
   * declared column is never generated, so one that is counts as a difference.
   */
  val generatedAs: String? = null,
)
