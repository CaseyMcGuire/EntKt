package entkt.migrations

/** What [SchemaDiffer.diff] found. */
data class DiffResult(
  /** The changes a migration can be generated for, in the order they must run. */
  val ops: List<MigrationOp>,
  /** The changes that need a hand-written migration, such as a dropped column. */
  val manual: List<MigrationOp>,
)
