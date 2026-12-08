package entkt.postgres

import entkt.runtime.driver.ColumnMetadata
import entkt.runtime.driver.EntitySchema
import entkt.runtime.driver.findConstraintNameClashes
import entkt.runtime.driver.IdStrategy

/**
 * The DDL for one foreign key constraint, produced by
 * [PostgresDdl.foreignKeysFor].
 *
 * Carries [table] / [column] / [targetTable] alongside the statement so
 * a failure can name what it was trying to link. See
 * [PostgresDdl.foreignKeysFor] for why FKs are split out of
 * `CREATE TABLE` at all.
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
     * Plain `ALTER TABLE ... ADD CONSTRAINT`. Applying this idempotently
     * is the driver's job — see `PostgresDriver.createOrVerifyForeignKey`, which
     * reconciles against the catalog first because `ADD CONSTRAINT` has
     * no `IF NOT EXISTS` form.
     */
    val sql: String,
    val deferrable: Boolean = false,
    val initiallyDeferred: Boolean = false,
)

/**
 * One index the schema declares, in both structured and executable
 * form. The structured fields exist for reconciliation:
 * `CREATE INDEX IF NOT EXISTS` skips on a name match without comparing
 * definitions, so `PostgresDriver.createOrVerifyIndex` compares these against
 * `pg_index` before trusting the name — the index-side analogue of
 * [ForeignKeyDdl]'s `pg_constraint` fields.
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
     * Lowercased column name → declared SQL type for the whole table,
     * so predicate reconciliation can tell a deparser-added textual
     * promotion from a semantic cast (citext) — see
     * [entkt.migrations.normalizeWhere].
     */
    val columnTypes: Map<String, String> = emptyMap(),
)

/**
 * Renders `register(autoDdl = true)`'s DDL from a registered
 * [EntitySchema]: the `CREATE TABLE IF NOT EXISTS` statement, the
 * `CREATE [UNIQUE] INDEX IF NOT EXISTS` statements, and the
 * [ForeignKeyDdl]s carrying its foreign key constraints. Distinct from
 * [PostgresSqlRenderer], which renders migration-path [entkt.migrations.MigrationOp]s
 * from a normalized schema diff — this class renders directly from runtime
 * entity metadata for the auto-DDL convenience path.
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
     * Build one [ForeignKeyDdl] per FK column or required inverse on [schema], as a
     * standalone `ALTER TABLE ... ADD CONSTRAINT` rather than an inline
     * `REFERENCES` in [createTableSql].
     *
     * **Why not inline.** An inline `REFERENCES` requires the target
     * table to already exist. For mutually-referencing entities
     * (`user.pinned_post_id → posts`, `post.author_id → users`) no
     * creation order satisfies both: codegen's topological sort breaks
     * the cycle arbitrarily, and whichever table lands first fails with
     * `42P01 undefined_table`. Separating these from [createTableSql]
     * lets `PostgresDriver.registerAll` create every table in a batch
     * and its unique indexes before adding any constraint, at which point ordering is
     * irrelevant. This also matches [PostgresSqlRenderer], which has
     * always emitted FKs as separate `ALTER TABLE` statements on the
     * migration path.
     *
     * The rendered statement is a plain `ADD CONSTRAINT`, which is not
     * idempotent — registration is routinely replayed across driver
     * instances and test runs, so `PostgresDriver.createOrVerifyForeignKey`
     * reconciles against `pg_constraint` before running it. The
     * structured fields here are what that comparison needs.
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

    /**
     * Map a referential action to the code Postgres stores for it in
     * `pg_constraint.confdeltype` and `confupdtype`, so a rendered
     * constraint can be compared against one already in the catalog.
     */
    private fun catalogActionCodeFor(action: String): Char = when (action) {
        "CASCADE" -> 'c'
        "SET NULL" -> 'n'
        "RESTRICT" -> 'r'
        "SET DEFAULT" -> 'd'
        "NO ACTION" -> 'a'
        else -> error("Unmapped referential action '$action' — cannot verify against pg_constraint")
    }

    /**
     * Build structured `CREATE [UNIQUE] INDEX IF NOT EXISTS` DDL for
     * both composite indexes declared via [EntitySchema.indexes] and
     * single-column unique constraints from [ColumnMetadata.hasUniqueIndex].
     * Using standalone index DDL (rather than inline `UNIQUE` in
     * `CREATE TABLE`) ensures the constraint is applied even when the
     * table already exists.
     *
     * Each entry carries the declared attributes alongside the
     * executable [IndexDdl.sql], because `IF NOT EXISTS` alone is not a
     * safe idempotent apply: Postgres skips on a *name* match without
     * comparing the definition. `PostgresDriver.createOrVerifyIndex` uses the
     * structured fields to reconcile against `pg_index` — the same
     * arrangement [foreignKeysFor] has with `pg_constraint`.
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

    /** The executable statements from [indexesFor], for callers that only render. */
    fun createIndexesSql(schema: EntitySchema): List<String> = indexesFor(schema).map { it.sql }

    private fun isAutoSerial(schema: EntitySchema, col: ColumnMetadata): Boolean {
        if (!col.isPrimaryKey) return false
        return schema.idStrategy == IdStrategy.AUTO_INT ||
            schema.idStrategy == IdStrategy.AUTO_LONG
    }

    private fun sqlTypeFor(schema: EntitySchema, col: ColumnMetadata): String =
        typeMapper.sqlTypeFor(col.fieldType, col.isPrimaryKey, schema.idStrategy, col.storage)
}
