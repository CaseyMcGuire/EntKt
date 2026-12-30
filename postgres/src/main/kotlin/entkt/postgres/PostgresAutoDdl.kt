package entkt.postgres

import entkt.migrations.MigrationOp
import entkt.migrations.NormalizedSchema
import entkt.migrations.SchemaDiffer
import entkt.migrations.describeOp
import entkt.migrations.normalizeWhere
import entkt.runtime.driver.EntitySchema
import javax.sql.DataSource

/**
 * The auto-DDL step of schema registration: creates the tables, indexes and foreign keys that a
 * schema set declares and the database lacks, and fails when one that exists differs from its
 * declaration. It never alters or drops anything; that is a migration's job.
 */
internal class PostgresAutoDdl(private val dataSource: DataSource) {
  private companion object {
    /** SQLSTATE for `relation "..." does not exist`. */
    const val UNDEFINED_TABLE = "42P01"
  }

  private val ddl = PostgresDdl()

  /** The foreign keys that each of [schemas] declares. Fails on one that cannot be rendered. */
  fun renderForeignKeys(schemas: Collection<EntitySchema>): List<List<ForeignKeyDdl>> =
    schemas.map { schema -> ddl.foreignKeysFor(schema) }

  /**
   * Fails when a table of [schemas] already exists with columns or a primary key that differ from
   * its schema, since `CREATE TABLE IF NOT EXISTS` skips an existing table whatever its shape.
   * Indexes and foreign keys are checked where they are created. Column defaults are not compared:
   * the runtime schema carries none.
   */
  fun checkExistingTableBodies(schemas: Collection<EntitySchema>) {
    val introspected = PostgresIntrospector(dataSource)
      .introspectTableBodies(schemas.map { it.tableName }.toSet())
    if (introspected.tables.isEmpty()) return
    val existing = schemas.filter { it.tableName in introspected.tables }
    val desired = NormalizedSchema.fromEntitySchemas(existing, PostgresTypeMapper())
    val diff = SchemaDiffer().diff(desired, introspected)
    val drift = (diff.ops + diff.manual).filter { op ->
      when (op) {
        is MigrationOp.AddColumn, is MigrationOp.DropColumn,
        is MigrationOp.AlterColumnType,
        is MigrationOp.SetColumnNotNull, is MigrationOp.DropColumnNotNull,
        is MigrationOp.AlterPrimaryKey, is MigrationOp.DropColumnExpression,
        -> true
        else -> false
      }
    }
    check(drift.isEmpty()) {
      "auto-DDL: existing table(s) differ from the requested schema:\n" +
        drift.joinToString("\n") { "  - ${describeOp(it)}" } +
        "\nAuto-DDL never alters an existing table. Reconcile with a " +
        "migration (docs/09-migrations.md), or drop the table(s) and " +
        "re-register."
    }
  }

  /**
   * Creates every table of [schemas] with its extensions and indexes, then every foreign key in
   * [foreignKeysPerSchema], which is what [renderForeignKeys] returned for them.
   */
  fun createTablesThenForeignKeys(
    conn: java.sql.Connection,
    schemas: Collection<EntitySchema>,
    foreignKeysPerSchema: List<List<ForeignKeyDdl>>,
  ) {
    conn.createStatement().useQuietClose { stmt ->
      // Every table first: a foreign key needs its target to exist.
      for (schema in schemas) {
        // An extension must exist before a column of its type is created.
        val extensions = schema.columns
          .mapNotNull { (it.storage as? entkt.schema.ColumnStorage.Native)?.requiredExtension }
          .distinct()
        for (ext in extensions) stmt.execute("CREATE EXTENSION IF NOT EXISTS ${quote(ext)}")
        stmt.execute(ddl.createTableSql(schema))
        for (idx in ddl.indexesFor(schema)) createOrVerifyIndex(conn, stmt, idx)
      }

      for (foreignKeys in foreignKeysPerSchema) {
        for (fk in foreignKeys) createOrVerifyForeignKey(conn, stmt, fk, foreignKeys)
      }
    }
  }

  /**
   * Creates the foreign key [fk] unless the database already has it. Fails when its name is held by
   * a different constraint, when its column has a foreign key the schema does not describe, or when
   * the key exists under another name: auto-DDL does not alter, rename or drop a constraint.
   */
  private fun createOrVerifyForeignKey(
    conn: java.sql.Connection,
    stmt: java.sql.Statement,
    fk: ForeignKeyDdl,
    declarations: List<ForeignKeyDdl>,
  ) {
    val existing = findConstraint(conn, fk)
    checkNameIsNotHeldByAnotherConstraint(fk, existing)
    val sameColumn = findSourceColumnConstraints(conn, fk)
    checkColumnHasNoUndeclaredForeignKey(conn, fk, declarations, sameColumn)
    checkForeignKeyHasNoOtherName(fk, keyHasSchemaName = existing != null, sameColumn)
    if (sameColumn.none { (_, constraint) -> constraint.matches(fk) }) createForeignKey(stmt, fk)
  }

  /**
   * Fails when the constraint that holds [fk]'s name in the database, [existing], is not the
   * key [fk] describes.
   */
  private fun checkNameIsNotHeldByAnotherConstraint(fk: ForeignKeyDdl, existing: ExistingConstraint?) {
    if (existing == null || existing.matches(fk)) {
      return
    }
    // Dropping would be the wrong advice here: the holder can be the table's primary key.
    check(existing.isForeignKey) {
      "Table '${fk.table}' already uses the name '${fk.constraintName}' for a constraint that is " +
        "not a foreign key, such as its primary key. Auto-DDL will not alter it — rename that " +
        "constraint, or give this foreign key another name (constraintName on a belongsTo).\n" +
        "  schema wants: ${fk.sql}"
    }
    error(
      "Table '${fk.table}' already has a constraint named '${fk.constraintName}', but it is not " +
        "the one this schema describes. Auto-DDL will not alter an existing constraint — drop it, " +
        "or move this schema onto the migration path.\n" +
        "  schema wants: ${fk.sql}\n" +
        "  database has: ${existing.describe()}",
    )
  }

  /**
   * Fails when [fk]'s column carries a foreign key that this schema does not describe: one that
   * is neither [fk] nor the key of another of the [declarations] on that column.
   */
  private fun checkColumnHasNoUndeclaredForeignKey(
    conn: java.sql.Connection,
    fk: ForeignKeyDdl,
    declarations: List<ForeignKeyDdl>,
    sameColumn: List<Pair<String, ExistingConstraint>>,
  ) {
    // Several required hasOne edges may constrain the same owner id, so a key that another
    // declaration describes is allowed.
    val declaredPeers = declarations.filter { it.column == fk.column && it != fk }
      .flatMap { peer ->
        findSourceColumnConstraints(conn, peer)
          .filter { (_, constraint) -> constraint.matches(peer) }
          .map { (name, _) -> name }
      }.toSet()
    val foreign = sameColumn.filter { (name, constraint) ->
      !constraint.matches(fk) && name !in declaredPeers
    }
    check(foreign.isEmpty()) {
      "Table '${fk.table}' already has a foreign key on (${fk.column}) under a " +
        "different name, and it is not a constraint this schema describes. " +
        "Auto-DDL will not alter or duplicate it — drop it, or move this schema " +
        "onto the migration path.\n" +
        "  schema wants: ${fk.sql}\n" +
        foreign.joinToString("\n") { (name, constraint) ->
          "  database has: [$name] ${constraint.describe()}"
        }
    }
  }

  /**
   * Fails when the key [fk] describes is in the database under a name other than the schema's.
   * The schema is the source of truth for the name, and auto-DDL neither renames nor drops a
   * constraint. With [keyHasSchemaName] false the key is misnamed; with it true the other one
   * is a surplus copy.
   */
  private fun checkForeignKeyHasNoOtherName(
    fk: ForeignKeyDdl,
    keyHasSchemaName: Boolean,
    sameColumn: List<Pair<String, ExistingConstraint>>,
  ) {
    val otherNames = sameColumn
      .filter { (name, constraint) -> constraint.matches(fk) && name != fk.constraintName }
      .map { (name, _) -> name }

    if (otherNames.isEmpty()) {
      return
    }

    if (keyHasSchemaName) {
      val dropStatements = otherNames.joinToString("\n") { copyName ->
        "  drop with: ALTER TABLE ${quote(fk.table)} DROP CONSTRAINT ${quote(copyName)}"
      }
      error(
        "Table '${fk.table}' has the foreign key this schema describes on (${fk.column}) as " +
          "'${fk.constraintName}', and a second copy of it under another name. The schema " +
          "describes one key, and auto-DDL will not drop a constraint.\n" +
          dropStatements,
      )
    }

    val liveName = otherNames.first()
    error(
      "Table '${fk.table}' already has the foreign key this schema describes on (${fk.column}), " +
        "but under the name '$liveName' instead of '${fk.constraintName}'. The schema is the " +
        "source of truth for the name, and auto-DDL will not rename a constraint.\n" +
        "  rename with: ALTER TABLE ${quote(fk.table)} RENAME CONSTRAINT ${quote(liveName)} " +
        "TO ${quote(fk.constraintName)}\n" +
        "  or, for a belongsTo key, keep the name by declaring it: constraintName = \"$liveName\"",
    )
  }

  /** Execute the `ADD CONSTRAINT`, sharpening a missing-target error. */
  private fun createForeignKey(stmt: java.sql.Statement, fk: ForeignKeyDdl) {
    try {
      stmt.execute(fk.sql)
    } catch (e: java.sql.SQLException) {
      if (e.sqlState != UNDEFINED_TABLE) throw e
      // The caller registered a subset that leaves out the target table.
      throw IllegalStateException(
        "Cannot create foreign key '${fk.constraintName}': ${fk.table}.${fk.column} references " +
          "table '${fk.targetTable}', which is neither registered nor present in the database. " +
          "Register the complete schema set in one call — driver.registerAll(EntClient.SCHEMAS) — " +
          "so every table exists before its constraints are added.",
        e,
      )
    }
  }

  /**
   * The constraint that holds [fk]'s name on its table, or null when the name is free. The target
   * is compared by OID, so schema qualification and the search path cannot cause a false mismatch.
   */
  private fun findConstraint(conn: java.sql.Connection, fk: ForeignKeyDdl): ExistingConstraint? =
    conn.prepareStatement(
      """
      SELECT c.contype = 'f'                       AS is_foreign_key,
             c.confrelid = to_regclass(?)          AS target_matches,
             c.confdeltype                         AS delete_code,
             c.confupdtype                         AS update_code,
             c.confmatchtype                       AS match_code,
             c.convalidated                        AS validated,
             c.condeferrable                       AS deferrable,
             c.condeferred                         AS deferred,
             COALESCE(c.confrelid::regclass::text, '(none)') AS target_table,
             COALESCE(array_length(c.conkey, 1), 0)          AS column_count,
             COALESCE((SELECT a.attname FROM pg_attribute a
                       WHERE a.attrelid = c.conrelid AND a.attnum = c.conkey[1]), '(none)') AS column_name,
             COALESCE((SELECT a.attname FROM pg_attribute a
                       WHERE a.attrelid = c.confrelid AND a.attnum = c.confkey[1]), '(none)') AS target_column
      FROM pg_constraint c
      WHERE c.conname = ? AND c.conrelid = to_regclass(?)
      """.trimIndent(),
    ).useQuietClose { stmt ->
      stmt.setString(1, fk.targetTable)
      stmt.setString(2, fk.constraintName)
      stmt.setString(3, fk.table)
      stmt.executeQuery().useQuietClose { rs ->
        if (!rs.next()) return null
        readExistingConstraint(rs)
      }
    }

  /**
   * Every single-column foreign key on [fk]'s column, whatever its name or target, paired with its
   * constraint name. Constraints inherited from a partitioned parent are left out.
   */
  private fun findSourceColumnConstraints(
    conn: java.sql.Connection,
    fk: ForeignKeyDdl,
  ): List<Pair<String, ExistingConstraint>> =
    conn.prepareStatement(
      """
      SELECT c.conname                             AS constraint_name,
             c.contype = 'f'                       AS is_foreign_key,
             c.confrelid = to_regclass(?)          AS target_matches,
             c.confdeltype                         AS delete_code,
             c.confupdtype                         AS update_code,
             c.confmatchtype                       AS match_code,
             c.convalidated                        AS validated,
             c.condeferrable                       AS deferrable,
             c.condeferred                         AS deferred,
             COALESCE(c.confrelid::regclass::text, '(none)') AS target_table,
             COALESCE(array_length(c.conkey, 1), 0)          AS column_count,
             COALESCE((SELECT a.attname FROM pg_attribute a
                       WHERE a.attrelid = c.conrelid AND a.attnum = c.conkey[1]), '(none)') AS column_name,
             COALESCE((SELECT a.attname FROM pg_attribute a
                       WHERE a.attrelid = c.confrelid AND a.attnum = c.confkey[1]), '(none)') AS target_column
      FROM pg_constraint c
      WHERE c.contype = 'f'
        AND c.conrelid = to_regclass(?)
        AND c.conparentid = 0
        AND array_length(c.conkey, 1) = 1
        AND (SELECT a.attname FROM pg_attribute a
             WHERE a.attrelid = c.conrelid AND a.attnum = c.conkey[1]) = ?
      ORDER BY c.conname
      """.trimIndent(),
    ).useQuietClose { stmt ->
      stmt.setString(1, fk.targetTable)
      stmt.setString(2, fk.table)
      stmt.setString(3, fk.column)
      stmt.executeQuery().useQuietClose { rs ->
        val found = mutableListOf<Pair<String, ExistingConstraint>>()
        while (rs.next()) {
          found.add(rs.getString("constraint_name") to readExistingConstraint(rs))
        }
        found
      }
    }

  private fun readExistingConstraint(rs: java.sql.ResultSet): ExistingConstraint =
    ExistingConstraint(
      isForeignKey = rs.getBoolean("is_foreign_key"),
      targetMatches = rs.getBoolean("target_matches"),
      deleteCode = rs.getString("delete_code")?.firstOrNull() ?: ' ',
      updateCode = rs.getString("update_code")?.firstOrNull() ?: ' ',
      matchCode = rs.getString("match_code")?.firstOrNull() ?: ' ',
      validated = rs.getBoolean("validated"),
      deferrable = rs.getBoolean("deferrable"),
      deferred = rs.getBoolean("deferred"),
      targetTable = rs.getString("target_table"),
      columnCount = rs.getInt("column_count"),
      columnName = rs.getString("column_name"),
      targetColumn = rs.getString("target_column"),
    )

  /** A constraint that the catalog already holds. */
  private data class ExistingConstraint(
    val isForeignKey: Boolean,
    val targetMatches: Boolean,
    val deleteCode: Char,
    val updateCode: Char,
    val matchCode: Char,
    val validated: Boolean,
    val deferrable: Boolean,
    val deferred: Boolean,
    val targetTable: String,
    val columnCount: Int,
    val columnName: String,
    val targetColumn: String,
  ) {
    /**
     * Whether this is exactly the constraint [fk] describes. Actions and timing are compared with
     * the declaration. What a schema cannot declare is compared with the defaults that the rendered
     * `ADD CONSTRAINT` gives, so a `NOT VALID` twin, which never checked the existing rows, fails.
     */
    fun matches(fk: ForeignKeyDdl): Boolean =
      isForeignKey &&
        targetMatches &&
        deleteCode == fk.onDeleteCode &&
        // Every foreign key rendered here has one column.
        columnCount == 1 &&
        columnName == fk.column &&
        targetColumn == fk.targetColumn &&
        updateCode == fk.onUpdateCode &&
        validated &&
        deferrable == fk.deferrable &&
        deferred == fk.initiallyDeferred &&
        // MATCH changes nothing for a single-column key. It is compared so that a match means
        // exactly what the schema would create.
        matchCode == MATCH_SIMPLE

    /**
     * Human-readable rendering for the mismatch error. Attributes that differ from the defaults
     * are spelled out.
     */
    fun describe(): String {
      if (!isForeignKey) return "a non-foreign-key constraint"
      return buildString {
        append("FOREIGN KEY ($columnName) REFERENCES $targetTable($targetColumn)")
        if (matchCode != MATCH_SIMPLE) append(" MATCH ${matchTypeName()}")
        append(" ON DELETE ${actionName(deleteCode)}")
        if (updateCode != NO_ACTION) append(" ON UPDATE ${actionName(updateCode)}")
        if (deferrable) append(if (deferred) " DEFERRABLE INITIALLY DEFERRED" else " DEFERRABLE")
        if (!validated) append(" NOT VALID")
      }
    }

    private fun actionName(code: Char): String = when (code) {
      'c' -> "CASCADE"
      'n' -> "SET NULL"
      'r' -> "RESTRICT"
      'd' -> "SET DEFAULT"
      NO_ACTION -> "NO ACTION"
      else -> "unknown ($code)"
    }

    private fun matchTypeName(): String = when (matchCode) {
      'f' -> "FULL"
      'p' -> "PARTIAL"
      MATCH_SIMPLE -> "SIMPLE"
      else -> "unknown ($matchCode)"
    }

    private companion object {
      /** `confupdtype` / `confdeltype` code for `NO ACTION`. */
      const val NO_ACTION = 'a'

      /** `confmatchtype` code for `MATCH SIMPLE`. */
      const val MATCH_SIMPLE = 's'
    }
  }

  /**
   * Creates the index [idx] unless a relation already holds its name. Fails when that relation is
   * not the index the schema describes, or is an invalid one: `CREATE INDEX IF NOT EXISTS` skips on
   * a name match alone, and auto-DDL does not alter an index.
   */
  private fun createOrVerifyIndex(conn: java.sql.Connection, stmt: java.sql.Statement, idx: IndexDdl) {
    when (val existing = findIndex(conn, idx)) {
      null -> stmt.execute(idx.sql)
      else -> {
        check(existing.matches(idx)) {
          "Table '${idx.table}' already has a relation named '${idx.name}', but it is not the " +
            "index this schema describes. Auto-DDL will not alter an existing index — drop it, " +
            "or move this schema onto the migration path.\n" +
            "  schema wants: ${idx.sql}\n" +
            "  database has: ${existing.describe()}"
        }
        // An INVALID index is ignored by the planner and, if unique, enforces nothing.
        check(existing.valid) {
          "Table '${idx.table}' has an INVALID index named '${idx.name}' (a failed " +
            "CREATE INDEX CONCURRENTLY leaves one behind). PostgreSQL ignores it and, " +
            "for a unique index, does not enforce uniqueness. Drop it and re-register, " +
            "or REINDEX it: DROP INDEX ${idx.name}; / REINDEX INDEX ${idx.name};"
        }
      }
    }
  }

  /**
   * The relation that holds [idx]'s name in the schema of [idx]'s table, or null when the name is
   * free. An index name is a relation name, so the holder may belong to another table or not be an
   * index at all.
   */
  private fun findIndex(conn: java.sql.Connection, idx: IndexDdl): ExistingIndex? =
    conn.prepareStatement(
      """
      SELECT r.relkind = 'i'                              AS is_index,
             COALESCE(ix.indrelid = to_regclass(?), false) AS table_matches,
             COALESCE(ix.indrelid::regclass::text, '(none)') AS table_name,
             COALESCE(ix.indisunique, false)              AS is_unique,
             COALESCE(ix.indisvalid, false)               AS is_valid,
             COALESCE(ix.indnkeyatts, 0)                  AS key_att_count,
             am.amname                                    AS access_method,
             (SELECT array_agg(a.attname ORDER BY array_position(ix.indkey, a.attnum))
                FROM pg_attribute a
                WHERE a.attrelid = ix.indrelid AND a.attnum = ANY(ix.indkey)
                  AND array_position(ix.indkey, a.attnum) < ix.indnkeyatts) AS columns,
             pg_get_expr(ix.indpred, ix.indrelid)         AS predicate,
             (SELECT array_agg(opc.opcname ORDER BY u.ord)
                FROM unnest(string_to_array(ix.indclass::text, ' ')::oid[])
                     WITH ORDINALITY AS u(oid, ord)
                JOIN pg_opclass opc ON opc.oid = u.oid)   AS opclasses,
             r.reloptions                                 AS reloptions
      FROM pg_class r
      LEFT JOIN pg_index ix ON ix.indexrelid = r.oid
      LEFT JOIN pg_am am ON am.oid = r.relam
      WHERE r.relname = ?
        AND r.relnamespace = (SELECT t.relnamespace FROM pg_class t WHERE t.oid = to_regclass(?))
      """.trimIndent(),
    ).useQuietClose { stmt ->
      stmt.setString(1, idx.table)
      stmt.setString(2, idx.name)
      stmt.setString(3, idx.table)
      stmt.executeQuery().useQuietClose { rs ->
        if (!rs.next()) return null
        val keyColumns =
          (rs.getArray("columns")?.array as? Array<*>)?.map { it.toString() } ?: emptyList()
        val keyAttCount = rs.getInt("key_att_count")
        ExistingIndex(
          isIndex = rs.getBoolean("is_index"),
          tableMatches = rs.getBoolean("table_matches"),
          tableName = rs.getString("table_name"),
          unique = rs.getBoolean("is_unique"),
          valid = rs.getBoolean("is_valid"),
          accessMethod = rs.getString("access_method"),
          // An expression column has no attribute row. Pad it, so that UNIQUE (a, lower(c)) cannot
          // pass for UNIQUE (a).
          columns = keyColumns +
            List((keyAttCount - keyColumns.size).coerceAtLeast(0)) { "<expression>" },
          predicate = rs.getString("predicate"),
          opclasses = (rs.getArray("opclasses")?.array as? Array<*>)?.map { it.toString() },
          reloptions = parseReloptions(rs.getArray("reloptions")),
        )
      }
    }

  /** `pg_class.reloptions` entries (`"k=v"` strings) as a map, or null when none. */
  private fun parseReloptions(arr: java.sql.Array?): Map<String, String>? {
    val items = (arr?.array as? Array<*>)?.map { it.toString() } ?: return null
    if (items.isEmpty()) return null
    return items.mapNotNull { opt ->
      val eq = opt.indexOf('=')
      if (eq < 0) null else opt.substring(0, eq) to opt.substring(eq + 1)
    }.toMap()
  }

  /** A relation already present in the catalog under an index's name. */
  private data class ExistingIndex(
    val isIndex: Boolean,
    val tableMatches: Boolean,
    val tableName: String,
    val unique: Boolean,
    val valid: Boolean,
    val accessMethod: String?,
    val columns: List<String>,
    val predicate: String?,
    val opclasses: List<String>?,
    val reloptions: Map<String, String>?,
  ) {
    /**
     * Whether this is exactly the index [idx] describes. Predicates are normalized on both sides,
     * because the catalog's text has casts and parentheses that the declared text lacks. Operator
     * classes and storage parameters are compared only when the schema declares them: for the rest
     * the catalog reports defaults that cannot be checked against an undeclared value.
     */
    fun matches(idx: IndexDdl): Boolean =
      isIndex &&
        tableMatches &&
        unique == idx.unique &&
        columns == idx.columns &&
        accessMethod == (idx.using ?: "btree") &&
        normalizeWhere(predicate, idx.columnTypes) == normalizeWhere(idx.where, idx.columnTypes) &&
        (idx.opclasses == null || opclasses == idx.opclasses) &&
        (idx.with == null || reloptions == idx.with)

    /** Human-readable rendering for the mismatch error. */
    fun describe(): String {
      if (!isIndex) return "a relation of this name that is not an index"
      return buildString {
        if (!valid) append("INVALID ")
        append(if (unique) "UNIQUE INDEX" else "INDEX")
        append(" on $tableName USING ${accessMethod ?: "btree"} (${columns.joinToString(", ")})")
        if (predicate != null) append(" WHERE $predicate")
        if (reloptions != null) append(" WITH (${reloptions.entries.joinToString(", ") { "${it.key} = ${it.value}" }})")
      }
    }
  }
}
