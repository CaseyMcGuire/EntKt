package entkt.postgres

import entkt.migrations.ForeignKeyAction
import entkt.migrations.MigrationOp
import entkt.migrations.MigrationSqlRenderer
import entkt.migrations.DatabaseColumn
import entkt.migrations.DatabaseTable

/**
 * Renders [MigrationOp] values to PostgreSQL DDL statements.
 */
class PostgresSqlRenderer(
  private val dialect: PostgresDialect = PostgresDialect(),
) : MigrationSqlRenderer {

  override fun render(op: MigrationOp): List<String> = when (op) {
    is MigrationOp.CreateExtension -> listOf("CREATE EXTENSION IF NOT EXISTS ${quote(op.name)}")
    is MigrationOp.CreateTable -> renderCreateTable(op.table)
    is MigrationOp.AddColumn -> renderAddColumn(op.table, op.column)
    is MigrationOp.AddIndex -> renderAddIndex(op.table, op.index)
    is MigrationOp.AddForeignKey -> renderAddForeignKey(op.table, op.fk)
    is MigrationOp.SetColumnDefault -> listOf(
      "ALTER TABLE ${quote(op.table)} ALTER COLUMN ${quote(op.columnName)} SET DEFAULT ${op.default}",
    )
    is MigrationOp.DropColumnDefault -> listOf(
      "ALTER TABLE ${quote(op.table)} ALTER COLUMN ${quote(op.columnName)} DROP DEFAULT",
    )
    // Destructive / manual ops — rendered as the raw DDL the operation
    // would run. They are NOT meant to be applied as-is: the migration
    // writer emits these commented out for human review (see
    // FlywayMigrationWorkflow.buildMigrationContent). Keeping render()
    // a pure op→SQL function — commenting is the caller's concern.
    is MigrationOp.DropTable -> listOf("DROP TABLE ${quote(op.tableName)}")
    is MigrationOp.DropColumn -> listOf("ALTER TABLE ${quote(op.table)} DROP COLUMN ${quote(op.columnName)}")
    is MigrationOp.AlterColumnType -> listOf(
      "ALTER TABLE ${quote(op.table)} ALTER COLUMN ${quote(op.columnName)} TYPE ${op.newType}",
    )
    is MigrationOp.SetColumnNotNull -> listOf(
      "ALTER TABLE ${quote(op.table)} ALTER COLUMN ${quote(op.columnName)} SET NOT NULL",
    )
    is MigrationOp.DropColumnNotNull -> listOf(
      "ALTER TABLE ${quote(op.table)} ALTER COLUMN ${quote(op.columnName)} DROP NOT NULL",
    )
    is MigrationOp.DropColumnExpression -> listOf(
      "ALTER TABLE ${quote(op.table)} ALTER COLUMN ${quote(op.columnName)} DROP EXPRESSION",
    )
    // A PK change is not a single statement (it needs DROP CONSTRAINT +
    // ADD PRIMARY KEY), so there is no candidate DDL to emit. Return
    // nothing rather than a prose "hint" that would be commented as if it
    // were uncommentable SQL — the .describe() checklist line carries the
    // guidance instead.
    is MigrationOp.AlterPrimaryKey -> emptyList()
    is MigrationOp.DropIndex -> listOf(
      "DROP INDEX ${quote(truncateIdentifier(op.name))}",
    )
    is MigrationOp.DropForeignKey -> listOf(
      "ALTER TABLE ${quote(op.table)} DROP CONSTRAINT " +
        quote(truncateIdentifier(op.constraintName ?: "fk_${op.table}_${op.columns.joinToString("_")}")),
    )
  }

  /** Emits CREATE TABLE with columns + PK only. No indexes or FKs. */
  private fun renderCreateTable(table: DatabaseTable): List<String> {
    val cols = table.columns.joinToString(",\n  ") { col ->
      renderColumnDdl(col)
    }
    return listOf("CREATE TABLE ${quote(table.name)} (\n  $cols\n)")
  }

  private fun renderColumnDdl(col: DatabaseColumn): String {
    val parts = buildList {
      add(quote(col.name))
      add(col.sqlType)
      if (col.default != null) add("DEFAULT ${col.default}")
      if (col.primaryKey) add("PRIMARY KEY")
      if (!col.nullable && !col.primaryKey && col.sqlType !in setOf("serial", "bigserial")) {
        add("NOT NULL")
      }
    }
    return parts.joinToString(" ")
  }

  private fun renderAddColumn(table: String, column: DatabaseColumn): List<String> {
    val default = if (column.default != null) " DEFAULT ${column.default}" else ""
    val nullable = if (column.nullable) "" else " NOT NULL"
    return listOf("ALTER TABLE ${quote(table)} ADD COLUMN ${quote(column.name)} ${column.sqlType}$default$nullable")
  }

  private fun renderAddIndex(
    table: String,
    index: entkt.migrations.DatabaseIndex,
  ): List<String> {
    val name = truncateIdentifier(index.name)
    val keyword = if (index.unique) "CREATE UNIQUE INDEX" else "CREATE INDEX"
    // Native (pgvector) index: USING <method> (col opclass[, ...]) WITH (...).
    val cols = if (index.using != null) {
      index.columns.mapIndexed { i, c -> "${quote(c)} ${index.opclasses?.getOrNull(i).orEmpty()}".trim() }
        .joinToString(", ")
    } else {
      index.columns.joinToString(", ") { quote(it) }
    }
    val usingClause = if (index.using != null) " USING ${index.using}" else ""
    val withClause = index.with?.takeIf { it.isNotEmpty() }
      ?.entries?.joinToString(", ") { "${it.key} = ${it.value}" }
      ?.let { " WITH ($it)" } ?: ""
    val whereSuffix = if (index.where != null) " WHERE ${index.where}" else ""
    return listOf("$keyword ${quote(name)} ON ${quote(table)}$usingClause ($cols)$withClause$whereSuffix")
  }

  private fun renderAddForeignKey(
    table: String,
    fk: entkt.migrations.DatabaseForeignKey,
  ): List<String> {
    val constraintName = truncateIdentifier(fk.constraintName ?: "fk_${table}_${fk.columns.joinToString("_")}")
    val onDelete = renderForeignKeyAction(fk.onDelete)
    // A key with no ON UPDATE clause is NO ACTION.
    val onUpdate = if (fk.onUpdate == ForeignKeyAction.NO_ACTION) {
      ""
    } else {
      " ON UPDATE ${renderForeignKeyAction(fk.onUpdate)}"
    }
    val timing = if (fk.deferrable) {
      if (fk.initiallyDeferred) " DEFERRABLE INITIALLY DEFERRED" else " DEFERRABLE INITIALLY IMMEDIATE"
    } else {
      ""
    }
    val cols = fk.columns.joinToString(", ") { quote(it) }
    val targetCols = fk.targetColumns.joinToString(", ") { quote(it) }
    return listOf(
      "ALTER TABLE ${quote(table)} ADD CONSTRAINT ${quote(constraintName)} " +
        "FOREIGN KEY ($cols) REFERENCES ${quote(fk.targetTable)} ($targetCols) " +
        "ON DELETE $onDelete$onUpdate$timing",
    )
  }

  private fun truncateIdentifier(name: String): String =
    dialect.normalizeIdentifier(name)

  private fun renderForeignKeyAction(action: ForeignKeyAction): String =
    when (action) {
      ForeignKeyAction.CASCADE -> "CASCADE"
      ForeignKeyAction.SET_NULL -> "SET NULL"
      ForeignKeyAction.RESTRICT -> "RESTRICT"
      ForeignKeyAction.NO_ACTION -> "NO ACTION"
      ForeignKeyAction.SET_DEFAULT -> "SET DEFAULT"
    }
}
