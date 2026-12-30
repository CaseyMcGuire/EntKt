package entkt.migrations

/** Writes the SQL statements of a [MigrationOp]. */
interface MigrationSqlRenderer {
  fun render(op: MigrationOp): List<String>
}
