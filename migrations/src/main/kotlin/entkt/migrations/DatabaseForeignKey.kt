package entkt.migrations

/** One foreign key of a table, as a schema declares it or as the database reports it. */
data class DatabaseForeignKey(
  /** The referencing columns, in constraint order. A schema's keys have one; a live key may have more. */
  val columns: List<String>,
  val targetTable: String,
  /** The referenced columns, paired with [columns] by position. */
  val targetColumns: List<String>,
  /** The `ON DELETE` action, with a schema's default already applied. */
  val onDelete: ForeignKeyAction,
  /**
   * The constraint's name: the live one, or the declared or derived one. A declared key is matched
   * only by a live key of that name. Null sets no requirement and renders as `fk_<table>_<columns>`.
   */
  val constraintName: String? = null,
  /** The `ON UPDATE` action. NO_ACTION unless the schema declares another. */
  val onUpdate: ForeignKeyAction = ForeignKeyAction.NO_ACTION,
  val matchType: ForeignKeyMatchType = ForeignKeyMatchType.SIMPLE,
  val deferrable: Boolean = false,
  val initiallyDeferred: Boolean = false,
  /** False for a `NOT VALID` constraint, whose existing rows were never checked. */
  val validated: Boolean = true,
) {
  init {
    require(columns.isNotEmpty()) { "foreign key must reference at least one column" }
    require(columns.size == targetColumns.size) {
      "foreign key columns ($columns) and target columns ($targetColumns) must pair ordinally"
    }
    if (constraintName != null) {
      DatabaseSchema.requireIdentifierFits("foreign key", constraintName)
    }
  }
}
