package entkt.postgres

import entkt.runtime.driver.ColumnMetadata
import entkt.runtime.driver.EntitySchema
import entkt.runtime.driver.IdStrategy

/**
 * One foreign key that a schema declares: the statement that adds it, and the fields that
 * [PostgresAutoDdl] compares with the catalog.
 */
internal data class ForeignKeyDdl(
  /** Table the constraint is added to. */
  val table: String,
  /** FK column on [table]. */
  val column: String,
  /** Table the FK points at — must exist before [sql] can run. */
  val targetTable: String,
  /** Referenced column on [targetTable]. */
  val targetColumn: String,
  /** `ON DELETE` action as SQL, e.g. `CASCADE`. */
  val onDelete: String,
  /**
   * `pg_constraint.confdeltype` code matching [onDelete], for
   * comparing against a constraint already in the catalog.
   */
  val onDeleteCode: Char,
  /** `ON UPDATE` action as SQL, e.g. `CASCADE`. */
  val onUpdate: String,
  /** `pg_constraint.confupdtype` code matching [onUpdate]. */
  val onUpdateCode: Char,
  /** The name the key must have: declared or derived for a column FK, derived for a required inverse. */
  val constraintName: String,
  /**
   * The `ALTER TABLE ... ADD CONSTRAINT` statement. It has no `IF NOT EXISTS` form, so
   * [PostgresAutoDdl] checks the catalog before running it.
   */
  val sql: String,
  val deferrable: Boolean = false,
  val initiallyDeferred: Boolean = false,
)

/**
 * One index that a schema declares: the statement that creates it, and the fields that
 * [PostgresAutoDdl] compares with the catalog.
 */
internal data class IndexDdl(
  /** Table the index is created on. */
  val table: String,
  /** Index name: derived (`idx_<table>_<col>_unique`) or declared. */
  val name: String,
  val unique: Boolean,
  /** Column names in index order. */
  val columns: List<String>,
  /** Declared partial-index predicate, or null. */
  val where: String?,
  /** Access method (`hnsw` / `ivfflat`), or null for btree. */
  val using: String?,
  /** Declared per-column operator classes, or null. */
  val opclasses: List<String>?,
  /** Declared storage parameters, or null when none. */
  val with: Map<String, String>?,
  /** The `CREATE [UNIQUE] INDEX IF NOT EXISTS` statement. */
  val sql: String,
  /**
   * Lowercased column name to declared SQL type, for the whole table. [entkt.migrations.normalizeWhere]
   * needs it to compare a declared predicate with the catalog's.
   */
  val columnTypes: Map<String, String> = emptyMap(),
)

/**
 * Renders the statements that auto-DDL runs for an [EntitySchema]: `CREATE TABLE`, the indexes and
 * the foreign keys. [PostgresSqlRenderer] is the migration path's renderer and works from a schema
 * diff instead.
 */
internal class PostgresDdl {

  private val typeMapper = PostgresTypeMapper()

  fun createTableSql(schema: EntitySchema): String {
    val cols = schema.columns.joinToString(",\n  ") { col ->
      renderColumnDdl(schema, col)
    }
    return "CREATE TABLE IF NOT EXISTS ${quote(schema.tableName)} (\n  $cols\n)"
  }

  private fun renderColumnDdl(schema: EntitySchema, col: ColumnMetadata): String {
    val sqlType = sqlTypeFor(schema, col)
    val constraints = buildList {
      if (col.isPrimaryKey) add("PRIMARY KEY")
      if (!col.isNullable && !col.isPrimaryKey && !isAutoSerial(schema, col)) add("NOT NULL")
      // Foreign keys are deliberately NOT rendered inline — see
      // [foreignKeysFor].
    }.joinToString(" ")
    val tail = if (constraints.isEmpty()) "" else " $constraints"
    return "${quote(col.name)} $sqlType$tail"
  }

  /**
   * One [ForeignKeyDdl] per foreign key column and per required inverse on [schema]. Each is a
   * separate `ALTER TABLE ... ADD CONSTRAINT`, not an inline `REFERENCES`, so that tables which
   * reference each other can all be created before any key is added. Fails when two constraints
   * on the table would share a name.
   */
  fun foreignKeysFor(schema: EntitySchema): List<ForeignKeyDdl> {
    // PostgreSQL forbids two constraints with one name on a table.
    val nameClashes = schema.findConstraintNameClashes(typeMapper::normalizeIdentifier)
    require(nameClashes.isEmpty()) { nameClashes.joinToString("\n") }
    return renderForeignKeysFor(schema)
  }

  /** One [ForeignKeyDdl] per FK column, then one per required inverse. */
  private fun renderForeignKeysFor(schema: EntitySchema): List<ForeignKeyDdl> =
    schema.columns.mapNotNull { col ->
      val ref = col.foreignKey ?: return@mapNotNull null
      val name = typeMapper.normalizeIdentifier(ref.resolveConstraintName(schema.tableName, col.name))
      val onDelete = ref.onDelete.toSql(col.isNullable)
      val onUpdate = ref.onUpdate.toSql(col.isNullable)
      // A key with no ON UPDATE clause is NO ACTION.
      val onUpdateClause = if (onUpdate == "NO ACTION") {
        ""
      } else {
        " ON UPDATE $onUpdate"
      }
      ForeignKeyDdl(
        table = schema.tableName,
        column = col.name,
        targetTable = ref.targetTableName,
        targetColumn = ref.targetColumnName,
        onDelete = onDelete,
        onDeleteCode = catalogActionCodeFor(onDelete),
        onUpdate = onUpdate,
        onUpdateCode = catalogActionCodeFor(onUpdate),
        constraintName = name,
        sql = "ALTER TABLE ${quote(schema.tableName)} ADD CONSTRAINT ${quote(name)} " +
          "FOREIGN KEY (${quote(col.name)}) REFERENCES ${quote(ref.targetTableName)}(${quote(ref.targetColumnName)}) " +
          "ON DELETE $onDelete$onUpdateClause",
      )
    } + schema.requiredOneConstraints.map { constraint ->
      val name = typeMapper.normalizeIdentifier(constraint.constraintName(schema.tableName))
      ForeignKeyDdl(
        table = schema.tableName,
        column = schema.idColumnName,
        targetTable = constraint.targetTableName,
        targetColumn = constraint.targetColumnName,
        onDelete = "NO ACTION",
        onDeleteCode = 'a',
        onUpdate = "NO ACTION",
        onUpdateCode = 'a',
        constraintName = name,
        sql = "ALTER TABLE ${quote(schema.tableName)} ADD CONSTRAINT ${quote(name)} " +
          "FOREIGN KEY (${quote(schema.idColumnName)}) " +
          "REFERENCES ${quote(constraint.targetTableName)}(${quote(constraint.targetColumnName)}) " +
          "ON DELETE NO ACTION DEFERRABLE INITIALLY DEFERRED",
        deferrable = true,
        initiallyDeferred = true,
      )
    }

  /** The code `pg_constraint` stores for a referential action, so a rendered key can be compared with the catalog. */
  private fun catalogActionCodeFor(action: String): Char = when (action) {
    "CASCADE" -> 'c'
    "SET NULL" -> 'n'
    "RESTRICT" -> 'r'
    "SET DEFAULT" -> 'd'
    "NO ACTION" -> 'a'
    else -> error("Unmapped referential action '$action' — cannot verify against pg_constraint")
  }

  /**
   * One [IndexDdl] per index that [schema] declares and per unique column. Unique columns get a
   * standalone index, not an inline `UNIQUE`, so that the constraint is also applied to a table
   * that already exists.
   */
  fun indexesFor(schema: EntitySchema): List<IndexDdl> {
    val columnTypes = schema.columns.associate { it.name.lowercase() to sqlTypeFor(schema, it) }
    val columnUniques = schema.columns
      .filter { it.hasUniqueIndex && !it.isPrimaryKey }
      .map { col ->
        val name = typeMapper.normalizeIdentifier("idx_${schema.tableName}_${col.name}_unique")
        IndexDdl(
          table = schema.tableName,
          name = name,
          unique = true,
          columns = listOf(col.name),
          where = null,
          using = null,
          opclasses = null,
          with = null,
          sql = "CREATE UNIQUE INDEX IF NOT EXISTS ${quote(name)} ON ${quote(schema.tableName)} (${quote(col.name)})",
          columnTypes = columnTypes,
        )
      }

    val compositeIndexes = schema.indexes.map { idx ->
      val name = typeMapper.normalizeIdentifier(idx.name)
      val keyword = if (idx.isUnique) "CREATE UNIQUE INDEX" else "CREATE INDEX"
      // Native (pgvector) index: USING <method> (col opclass[, ...]) WITH (...).
      // Btree: (col[, ...]) with an optional partial WHERE.
      val cols = if (idx.accessMethod != null) {
        idx.columnNames.mapIndexed { i, c -> "${quote(c)} ${idx.operatorClasses?.getOrNull(i).orEmpty()}".trim() }
          .joinToString(", ")
      } else {
        idx.columnNames.joinToString(", ") { quote(it) }
      }
      val usingClause = if (idx.accessMethod != null) " USING ${idx.accessMethod}" else ""
      val withClause = idx.storageParameterNameToValue?.takeIf { it.isNotEmpty() }
        ?.entries?.joinToString(", ") { "${it.key} = ${it.value}" }
        ?.let { " WITH ($it)" } ?: ""
      val whereSuffix = if (idx.whereClause != null) " WHERE ${idx.whereClause}" else ""
      IndexDdl(
        table = schema.tableName,
        name = name,
        unique = idx.isUnique,
        columns = idx.columnNames,
        where = idx.whereClause,
        using = idx.accessMethod,
        opclasses = idx.operatorClasses,
        with = idx.storageParameterNameToValue?.takeIf { it.isNotEmpty() },
        sql = "$keyword IF NOT EXISTS ${quote(name)} ON ${quote(schema.tableName)}$usingClause ($cols)$withClause$whereSuffix",
        columnTypes = columnTypes,
      )
    }

    return columnUniques + compositeIndexes
  }

  private fun isAutoSerial(schema: EntitySchema, col: ColumnMetadata): Boolean {
    if (!col.isPrimaryKey) return false
    return schema.idStrategy == IdStrategy.AUTO_INT ||
      schema.idStrategy == IdStrategy.AUTO_LONG
  }

  private fun sqlTypeFor(schema: EntitySchema, col: ColumnMetadata): String =
    typeMapper.sqlTypeFor(col.fieldType, col.isPrimaryKey, schema.idStrategy, col.storage)
}
