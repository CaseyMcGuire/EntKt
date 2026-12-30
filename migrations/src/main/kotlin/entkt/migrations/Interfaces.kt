@file:JvmName("MigrationsKt")

package entkt.migrations

import java.math.BigInteger

const val MANUAL_STEPS_MARKER = "!! MANUAL STEPS REQUIRED !!"

/** Human-readable description of a migration operation. */
fun describeOp(op: MigrationOp): String = when (op) {
  is MigrationOp.CreateExtension -> "CreateExtension: ${op.name}"
  is MigrationOp.CreateTable -> "CreateTable: ${op.table.name}"
  is MigrationOp.AddColumn -> "AddColumn: ${op.table}.${op.column.name} (${op.column.sqlType}${if (op.column.nullable) "" else " NOT NULL"})"
  is MigrationOp.AddIndex -> {
    val cols = op.index.columns.joinToString(", ")
    val u = if (op.index.unique) " unique" else ""
    val w = if (op.index.where != null) " WHERE ${op.index.where}" else ""
    "AddIndex: ${op.table} ($cols)$u$w"
  }
  is MigrationOp.AddForeignKey ->
    "AddForeignKey: ${op.table}.${op.fk.columns.joinToString(", ")} -> " +
      "${op.fk.targetTable}.${op.fk.targetColumns.joinToString(", ")}"
  is MigrationOp.SetColumnDefault -> "SetColumnDefault: ${op.table}.${op.columnName} DEFAULT ${op.default}"
  is MigrationOp.DropColumnDefault -> "DropColumnDefault: ${op.table}.${op.columnName}"
  is MigrationOp.DropTable -> "DropTable: ${op.tableName}"
  is MigrationOp.DropColumn -> "DropColumn: ${op.table}.${op.columnName}"
  is MigrationOp.AlterColumnType -> "AlterColumnType: ${op.table}.${op.columnName} (${op.oldType} -> ${op.newType})"
  is MigrationOp.SetColumnNotNull -> "SetColumnNotNull: ${op.table}.${op.columnName}"
  is MigrationOp.DropColumnNotNull -> "DropColumnNotNull: ${op.table}.${op.columnName}"
  is MigrationOp.DropColumnExpression ->
    "DropColumnExpression: ${op.table}.${op.columnName} is GENERATED ALWAYS AS " +
      "(${op.expression}) STORED but the declaration expects a writable column"
  is MigrationOp.AlterPrimaryKey -> {
    val action = if (op.added) "add to" else "remove from"
    "AlterPrimaryKey: $action ${op.table}.${op.columnName} (requires DROP CONSTRAINT + ADD PRIMARY KEY)"
  }
  is MigrationOp.DropIndex -> {
    val cols = op.columns.joinToString(", ")
    val u = if (op.unique) " unique" else ""
    val name = if (op.name != null) " [${op.name}]" else ""
    val reason = if (op.reason != null) " — ${op.reason}" else ""
    "DropIndex: ${op.table} ($cols)$u$name$reason"
  }
  is MigrationOp.DropForeignKey -> {
    val name = if (op.constraintName != null) " [${op.constraintName}]" else ""
    "DropForeignKey: ${op.table}.${op.columns.joinToString(", ")}$name"
  }
}

/**
 * Extract the version number from a filename like `V3__foo.sql`, whatever
 * its size. Returns null if the name doesn't match.
 */
fun parseVersionNumber(filename: String): BigInteger? {
  val match = Regex("^V(\\d+)").find(filename) ?: return null
  return match.groupValues[1].toBigIntegerOrNull()
}
