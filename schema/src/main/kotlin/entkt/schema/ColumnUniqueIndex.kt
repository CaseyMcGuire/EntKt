package entkt.schema

/** A unique index on one column, declared with `.uniqueIndex()`. */
data class ColumnUniqueIndex(
  /** The declared index name, or null for the default `idx_<table>_<column>_unique`. */
  val name: String? = null,
) {
  init {
    if (name != null) {
      EntSchema.validateName(name, "Index")
    }
  }

  /** The index's name on [tableName].[columnName]: the declared [name], or the default. */
  fun resolveName(tableName: String, columnName: String): String =
    name ?: "idx_${tableName}_${columnName}_unique"
}
