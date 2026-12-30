package entkt.migrations

/**
 * A single schema change detected by [SchemaDiffer]. Additive ops
 * (v1: [CreateTable], [AddColumn], [AddIndex], [AddForeignKey]) can be
 * auto-generated into migration files. Destructive or complex ops are
 * detected but classified as manual — the user must write the DDL
 * themselves.
 */
sealed interface MigrationOp {
  /** A one-line description of the change, for people. */
  fun describe(): String = when (this) {
    is MigrationOp.CreateExtension -> "CreateExtension: ${name}"
    is MigrationOp.CreateTable -> "CreateTable: ${table.name}"
    is MigrationOp.AddColumn -> {
      val notNull = if (column.nullable) "" else " NOT NULL"
      "AddColumn: ${table}.${column.name} (${column.sqlType}$notNull)"
    }
    is MigrationOp.AddIndex -> {
      val cols = index.columns.joinToString(", ")
      val u = if (index.unique) " unique" else ""
      val w = if (index.where != null) " WHERE ${index.where}" else ""
      "AddIndex: ${table} ($cols)$u$w"
    }
    is MigrationOp.AddForeignKey ->
      "AddForeignKey: ${table}.${fk.columns.joinToString(", ")} -> " +
        "${fk.targetTable}.${fk.targetColumns.joinToString(", ")}"
    is MigrationOp.SetColumnDefault -> "SetColumnDefault: ${table}.${columnName} DEFAULT ${default}"
    is MigrationOp.DropColumnDefault -> "DropColumnDefault: ${table}.${columnName}"
    is MigrationOp.DropTable -> "DropTable: ${tableName}"
    is MigrationOp.DropColumn -> "DropColumn: ${table}.${columnName}"
    is MigrationOp.AlterColumnType -> "AlterColumnType: ${table}.${columnName} (${oldType} -> ${newType})"
    is MigrationOp.SetColumnNotNull -> "SetColumnNotNull: ${table}.${columnName}"
    is MigrationOp.DropColumnNotNull -> "DropColumnNotNull: ${table}.${columnName}"
    is MigrationOp.DropColumnExpression ->
      "DropColumnExpression: ${table}.${columnName} is GENERATED ALWAYS AS " +
        "(${expression}) STORED but the declaration expects a writable column"
    is MigrationOp.AlterPrimaryKey -> {
      val action = if (added) "add to" else "remove from"
      "AlterPrimaryKey: $action ${table}.${columnName} (requires DROP CONSTRAINT + ADD PRIMARY KEY)"
    }
    is MigrationOp.DropIndex -> {
      val cols = columns.joinToString(", ")
      val u = if (unique) " unique" else ""
      val name = if (name != null) " [${name}]" else ""
      val reason = if (reason != null) " — ${reason}" else ""
      "DropIndex: ${table} ($cols)$u$name$reason"
    }
    is MigrationOp.DropForeignKey -> {
      val name = if (constraintName != null) " [${constraintName}]" else ""
      "DropForeignKey: ${table}.${columns.joinToString(", ")}$name"
    }
  }

  // ---- Auto-generated in v1 ----

  /**
   * `CREATE EXTENSION IF NOT EXISTS <name>`. Sorted before [CreateTable] so a
   * column whose type the extension provides (e.g. pgvector's `vector`) can be
   * created. Emitted when a new table/column needs the extension.
   */
  data class CreateExtension(val name: String) : MigrationOp

  /** Emits CREATE TABLE with columns + PK only. Indexes and FKs are separate ops. */
  data class CreateTable(val table: DatabaseTable) : MigrationOp

  data class AddColumn(val table: String, val column: DatabaseColumn) : MigrationOp

  data class AddIndex(val table: String, val index: DatabaseIndex) : MigrationOp

  /**
   * Can fail if existing rows violate the constraint. The renderer
   * should emit a comment warning about this for existing tables.
   */
  data class AddForeignKey(val table: String, val fk: DatabaseForeignKey) : MigrationOp

  /**
   * Set or change a column's `DEFAULT`. Safe metadata-only change in
   * PostgreSQL — it does not rewrite existing rows. [default] is the
   * rendered SQL default expression (e.g. `'ACTIVE'`, `42`, `now()`).
   */
  data class SetColumnDefault(val table: String, val columnName: String, val default: String) : MigrationOp

  /** Drop a column's `DEFAULT`. Safe metadata-only change. */
  data class DropColumnDefault(val table: String, val columnName: String) : MigrationOp

  // ---- Detected but not auto-generated in v1 ----

  data class DropTable(val tableName: String) : MigrationOp

  data class DropColumn(val table: String, val columnName: String) : MigrationOp

  data class AlterColumnType(
    val table: String,
    val columnName: String,
    val oldType: String,
    val newType: String,
  ) : MigrationOp

  data class SetColumnNotNull(val table: String, val columnName: String) : MigrationOp

  data class DropColumnNotNull(val table: String, val columnName: String) : MigrationOp

  /**
   * Convert a `GENERATED ALWAYS AS (...) STORED` column into the
   * ordinary writable column the declaration expects. Always manual:
   * dropping the expression keeps existing values but changes who
   * computes the column from then on.
   */
  data class DropColumnExpression(
    val table: String,
    val columnName: String,
    val expression: String,
  ) : MigrationOp

  data class DropIndex(
    val table: String,
    val columns: List<String>,
    val unique: Boolean,
    val name: String?,
    val where: String? = null,
    /**
     * Why the differ wants this index gone, when the rendered
     * definition alone would read as identical to a kept or
     * re-added one — e.g. the index is INVALID, or carries
     * `INCLUDE` columns the declaration doesn't. Display-only;
     * never affects the rendered SQL.
     */
    val reason: String? = null,
  ) : MigrationOp

  data class AlterPrimaryKey(val table: String, val columnName: String, val added: Boolean) : MigrationOp

  data class DropForeignKey(val table: String, val columns: List<String>, val constraintName: String?) : MigrationOp
}

/**
 * Result of [SchemaDiffer.diff]: additive ops safe to generate, plus
 * destructive ops that require manual migration.
 */
data class DiffResult(
  /** Additive ops safe to generate, in dependency order. */
  val ops: List<MigrationOp>,
  /** Destructive ops requiring manual migration. */
  val manual: List<MigrationOp>,
)
