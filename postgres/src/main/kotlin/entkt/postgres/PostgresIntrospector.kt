package entkt.postgres

import entkt.migrations.DatabaseIntrospector
import entkt.migrations.ForeignKeyAction
import entkt.migrations.ForeignKeyMatchType
import entkt.migrations.DatabaseColumn
import entkt.migrations.DatabaseForeignKey
import entkt.migrations.DatabaseIndex
import entkt.migrations.DatabaseSchema
import entkt.migrations.DatabaseTable
import entkt.migrations.IndexPredicateNormalizer
import javax.sql.DataSource

/**
 * Reads the tables of a live PostgreSQL database into a [DatabaseSchema]: columns, primary keys,
 * indexes and foreign keys, in the form the schema differ compares with the declared schema.
 */
class PostgresIntrospector(
  private val dataSource: DataSource,
  private val dialect: PostgresDialect = PostgresDialect(),
) : DatabaseIntrospector {

  override fun introspect(managedTableNames: Set<String>): DatabaseSchema {
    if (managedTableNames.isEmpty()) return DatabaseSchema(emptyMap())

    dataSource.connection.use { conn ->
      val tables = mutableMapOf<String, DatabaseTable>()

      // Find which managed tables actually exist
      val existingTables = mutableSetOf<String>()
      val placeholders = managedTableNames.joinToString(", ") { "?" }
      conn.prepareStatement(
        "SELECT table_name FROM information_schema.tables " +
          "WHERE table_schema = current_schema() AND table_name IN ($placeholders)",
      ).use { stmt ->
        var i = 1
        for (name in managedTableNames) stmt.setString(i++, name)
        stmt.executeQuery().use { rs ->
          while (rs.next()) existingTables.add(rs.getString("table_name"))
        }
      }

      for (tableName in existingTables) {
        val columns = introspectColumns(conn, tableName)
        val primaryKeys = introspectPrimaryKeys(conn, tableName)

        val columnsWithPrimaryKey = columns.map { col ->
          col.copy(primaryKey = col.name in primaryKeys)
        }

        val columnTypes = columnsWithPrimaryKey.associate { it.name.lowercase() to it.sqlType }
        val indexes = introspectIndexes(conn, tableName, columnTypes)
        val foreignKeys = introspectForeignKeys(conn, tableName)

        tables[tableName] = DatabaseTable(
          name = tableName,
          columns = columnsWithPrimaryKey,
          indexes = indexes,
          foreignKeys = foreignKeys,
        )
      }

      return DatabaseSchema(tables)
    }
  }

  private fun introspectColumns(
    conn: java.sql.Connection,
    tableName: String,
  ): List<DatabaseColumn> {
    val columns = mutableListOf<DatabaseColumn>()
    conn.prepareStatement(
      // Join pg_attribute for format_type so extension types (e.g. pgvector's
      // `vector(3)`) round-trip with their modifier — information_schema's
      // data_type reports only the bare "USER-DEFINED" for them.
      """
      SELECT c.column_name, c.data_type, c.udt_name, c.is_nullable, c.column_default,
             c.is_identity, c.is_generated, c.generation_expression,
             format_type(a.atttypid, a.atttypmod) AS formatted_type
      FROM information_schema.columns c
      JOIN pg_class cl ON cl.relname = c.table_name
      JOIN pg_namespace ns ON ns.oid = cl.relnamespace AND ns.nspname = c.table_schema
      JOIN pg_attribute a ON a.attrelid = cl.oid AND a.attname = c.column_name AND NOT a.attisdropped
      WHERE c.table_schema = current_schema() AND c.table_name = ?
      ORDER BY c.ordinal_position
      """.trimIndent(),
    ).use { stmt ->
      stmt.setString(1, tableName)
      stmt.executeQuery().use { rs ->
        while (rs.next()) {
          val colName = rs.getString("column_name")
          val rawType = rs.getString("data_type")
          val udtName = rs.getString("udt_name")
          val formatted = rs.getString("formatted_type")
          val nullable = rs.getString("is_nullable") == "YES"
          val default = rs.getString("column_default")

          // An identity column normalizes to the same serial type as a nextval default: no
          // migration can express a change between the two.
          val isSerial = (default != null && default.startsWith("nextval(")) ||
            rs.getString("is_identity") == "YES"
          // Extension/user-defined types (vector, etc.) carry their full
          // declared form (vector(3)) only in format_type. canonicalize()
          // handles the standard SQL types unchanged.
          val isUserDefined = rawType.equals("USER-DEFINED", ignoreCase = true)
          val sqlType = when {
            isSerial -> when (dialect.canonicalize(rawType)) {
              "integer" -> "serial"
              "bigint" -> "bigserial"
              else -> dialect.canonicalize(rawType)
            }
            isUserDefined -> formatted.lowercase()
            // format_type, not data_type, which drops length and precision: a varchar(5) column
            // would read as plain text and the differ would call it in sync.
            else -> dialect.canonicalize(formatted)
          }

          columns.add(
            DatabaseColumn(
              name = colName,
              sqlType = sqlType,
              nullable = nullable,
              primaryKey = false, // filled in later
              // The nextval(...) default is an artifact of the
              // serial type, not a user-declared DEFAULT — drop
              // it so it doesn't read as schema drift.
              default = if (isSerial) null else default,
              // pgvector and other extension types need their
              // extension present; surface it so a round-tripped
              // schema records the dependency.
              requiredExtension = if (udtName.equals("vector", ignoreCase = true)) "vector" else null,
              // A STORED generated column rejects supplied
              // values, so it must never read as an ordinary
              // writable column the differ could call in-sync.
              generatedAs = if (rs.getString("is_generated") == "ALWAYS") {
                rs.getString("generation_expression")
              } else {
                null
              },
            ),
          )
        }
      }
    }
    return columns
  }

  private fun introspectPrimaryKeys(
    conn: java.sql.Connection,
    tableName: String,
  ): Set<String> {
    val pks = mutableSetOf<String>()
    conn.prepareStatement(
      """
      SELECT kcu.column_name
      FROM information_schema.table_constraints tc
      JOIN information_schema.key_column_usage kcu
        ON tc.constraint_name = kcu.constraint_name
        AND tc.table_schema = kcu.table_schema
        AND tc.table_name = kcu.table_name
      WHERE tc.table_schema = current_schema()
        AND tc.table_name = ?
        AND tc.constraint_type = 'PRIMARY KEY'
      """.trimIndent(),
    ).use { stmt ->
      stmt.setString(1, tableName)
      stmt.executeQuery().use { rs ->
        while (rs.next()) pks.add(rs.getString("column_name"))
      }
    }
    return pks
  }

  private fun introspectIndexes(
    conn: java.sql.Connection,
    tableName: String,
    columnTypes: Map<String, String>,
  ): List<DatabaseIndex> {
    // Raw rows first; opclasses for non-btree indexes are fetched in a
    // second pass so the main ResultSet is closed before re-querying.
    data class RawIndex(
      val name: String,
      val unique: Boolean,
      val valid: Boolean,
      val nullsNotDistinct: Boolean,
      val accessMethod: String,
      val columns: List<String>,
      val include: List<String>?,
      val predicate: String?,
      val reloptions: Map<String, String>?,
    )

    // pg_index.indnullsnotdistinct exists only on PostgreSQL 15+;
    // earlier servers can't have such an index, so read false there.
    val nullsNotDistinctExpr =
      if (conn.metaData.databaseMajorVersion >= 15) "ix.indnullsnotdistinct" else "false"

    val raw = mutableListOf<RawIndex>()
    conn.prepareStatement(
      """
      SELECT i.relname AS index_name,
             ix.indisunique AS is_unique,
             ix.indisvalid AS is_valid,
             $nullsNotDistinctExpr AS nulls_not_distinct,
             ix.indnkeyatts AS key_att_count,
             am.amname AS access_method,
             array_agg(a.attname ORDER BY array_position(ix.indkey, a.attnum))
               FILTER (WHERE array_position(ix.indkey, a.attnum) < ix.indnkeyatts) AS columns,
             array_agg(a.attname ORDER BY array_position(ix.indkey, a.attnum))
               FILTER (WHERE array_position(ix.indkey, a.attnum) >= ix.indnkeyatts) AS include_columns,
             pg_get_expr(ix.indpred, ix.indrelid) AS predicate,
             i.reloptions AS reloptions
      FROM pg_index ix
      JOIN pg_class t ON t.oid = ix.indrelid
      JOIN pg_class i ON i.oid = ix.indexrelid
      JOIN pg_am am ON am.oid = i.relam
      JOIN pg_namespace n ON n.oid = t.relnamespace
      JOIN pg_attribute a ON a.attrelid = t.oid AND a.attnum = ANY(ix.indkey)
      WHERE n.nspname = current_schema()
        AND t.relname = ?
        AND NOT ix.indisprimary
      GROUP BY i.relname, ix.indisunique, ix.indisvalid, $nullsNotDistinctExpr, ix.indnkeyatts, am.amname, ix.indpred, ix.indrelid, i.reloptions
      """.trimIndent(),
    ).use { stmt ->
      stmt.setString(1, tableName)
      stmt.executeQuery().use { rs ->
        while (rs.next()) {
          val indexName = rs.getString("index_name")
          val isUnique = rs.getBoolean("is_unique")
          val isValid = rs.getBoolean("is_valid")
          val nullsNotDistinct = rs.getBoolean("nulls_not_distinct")
          val keyAttCount = rs.getInt("key_att_count")
          val accessMethod = rs.getString("access_method")
          val keyColumns =
            (rs.getArray("columns")?.array as? Array<*>)?.map { it.toString() } ?: emptyList()
          val includeColumns =
            (rs.getArray("include_columns")?.array as? Array<*>)?.map { it.toString() }
          val predicate = rs.getString("predicate")

          // An expression column has no attribute row. Pad it, so that UNIQUE (a, lower(c)) cannot
          // pass for UNIQUE (a).
          val columns = keyColumns +
            List((keyAttCount - keyColumns.size).coerceAtLeast(0)) { "<expression>" }

          raw.add(
            RawIndex(
              name = indexName,
              unique = isUnique,
              valid = isValid,
              nullsNotDistinct = nullsNotDistinct,
              accessMethod = accessMethod,
              columns = columns,
              include = includeColumns,
              predicate = predicate,
              reloptions = parseReloptions(rs.getArray("reloptions")),
            ),
          )
        }
      }
    }

    return raw.map { r ->
      // btree is the default access method — leave the native fields null
      // so a plain index round-trips equal to its entity-derived form
      // (which carries no using/opclasses/with). Only non-btree indexes
      // (hnsw/ivfflat) reconstruct the native metadata.
      val isBtree = r.accessMethod == "btree"
      DatabaseIndex(
        columns = r.columns,
        unique = r.unique,
        name = r.name,
        where = IndexPredicateNormalizer(columnTypes).normalize(r.predicate),
        using = if (isBtree) null else r.accessMethod,
        opclasses = if (isBtree) null else fetchOpclasses(conn, r.name),
        with = if (isBtree) null else r.reloptions,
        valid = r.valid,
        nullsNotDistinct = r.nullsNotDistinct,
        include = r.include,
      )
    }
  }

  /** Operator-class names for [indexName]'s columns, in column order. */
  private fun fetchOpclasses(conn: java.sql.Connection, indexName: String): List<String> {
    val opclasses = mutableListOf<String>()
    conn.prepareStatement(
      """
      SELECT opc.opcname
      FROM pg_index ix
      JOIN pg_class i ON i.oid = ix.indexrelid
      JOIN pg_namespace n ON n.oid = i.relnamespace
      CROSS JOIN LATERAL unnest(string_to_array(ix.indclass::text, ' ')::oid[])
          WITH ORDINALITY AS u(oid, ord)
      JOIN pg_opclass opc ON opc.oid = u.oid
      WHERE n.nspname = current_schema()
        AND i.relname = ?
      ORDER BY u.ord
      """.trimIndent(),
    ).use { stmt ->
      stmt.setString(1, indexName)
      stmt.executeQuery().use { rs ->
        while (rs.next()) opclasses.add(rs.getString("opcname"))
      }
    }
    return opclasses
  }

  /**
   * Parse Postgres `reloptions` (`{lists=100}`) into the WITH map the differ
   * compares against the entity-derived form. Null/empty → null so an index
   * with no storage params matches a desired index that sets none.
   */
  private fun parseReloptions(arr: java.sql.Array?): Map<String, String>? {
    val elements = (arr?.array as? Array<*>) ?: return null
    if (elements.isEmpty()) return null
    val map = LinkedHashMap<String, String>(elements.size)
    for (e in elements) {
      val s = e?.toString() ?: continue
      val eq = s.indexOf('=')
      if (eq > 0) map[s.substring(0, eq)] = s.substring(eq + 1)
    }
    return map.ifEmpty { null }
  }

  /**
   * This table's foreign keys, read from `pg_constraint`. The `information_schema` views join by
   * constraint name, which is unique only per table, and cannot pair the columns of a composite
   * key. Every attribute is read, so the differ can compare each one with the declaration.
   */
  private fun introspectForeignKeys(
    conn: java.sql.Connection,
    tableName: String,
  ): List<DatabaseForeignKey> {
    val fks = mutableListOf<DatabaseForeignKey>()
    conn.prepareStatement(
      """
      SELECT c.conname AS constraint_name,
             target.relname AS target_table,
             c.confdeltype AS delete_code,
             c.confupdtype AS update_code,
             c.confmatchtype AS match_code,
             c.condeferrable AS is_deferrable,
             c.condeferred AS is_deferred,
             c.convalidated AS is_validated,
             (SELECT array_agg(a.attname ORDER BY k.ord)
                FROM unnest(c.conkey) WITH ORDINALITY AS k(attnum, ord)
                JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = k.attnum) AS columns,
             (SELECT array_agg(a.attname ORDER BY k.ord)
                FROM unnest(c.confkey) WITH ORDINALITY AS k(attnum, ord)
                JOIN pg_attribute a ON a.attrelid = c.confrelid AND a.attnum = k.attnum) AS target_columns
      FROM pg_constraint c
      JOIN pg_class t ON t.oid = c.conrelid
      JOIN pg_class target ON target.oid = c.confrelid
      JOIN pg_namespace n ON n.oid = t.relnamespace
      WHERE n.nspname = current_schema()
        AND t.relname = ?
        AND c.contype = 'f'
      ORDER BY c.conname
      """.trimIndent(),
    ).use { stmt ->
      stmt.setString(1, tableName)
      stmt.executeQuery().use { rs ->
        while (rs.next()) {
          val fkColumns = (rs.getArray("columns").array as Array<*>).map { it.toString() }
          val targetColumns = (rs.getArray("target_columns").array as Array<*>).map { it.toString() }
          fks.add(
            DatabaseForeignKey(
              columns = fkColumns,
              targetTable = rs.getString("target_table"),
              targetColumns = targetColumns,
              constraintName = rs.getString("constraint_name"),
              // The exact catalog action — never lossily
              // mapped through the DSL's OnDelete, where
              // SET DEFAULT has no representation.
              onDelete = fkActionFor(rs.getString("delete_code")),
              onUpdate = fkActionFor(rs.getString("update_code")),
              matchType = matchTypeFor(rs.getString("match_code")),
              deferrable = rs.getBoolean("is_deferrable"),
              initiallyDeferred = rs.getBoolean("is_deferred"),
              validated = rs.getBoolean("is_validated"),
            ),
          )
        }
      }
    }
    return fks
  }

  /** Map a `pg_constraint` action code to its [ForeignKeyAction]. */
  private fun fkActionFor(code: String?): ForeignKeyAction = when (code?.firstOrNull()) {
    'a' -> ForeignKeyAction.NO_ACTION
    'r' -> ForeignKeyAction.RESTRICT
    'c' -> ForeignKeyAction.CASCADE
    'n' -> ForeignKeyAction.SET_NULL
    'd' -> ForeignKeyAction.SET_DEFAULT
    else -> error("Unknown pg_constraint referential action code '$code'")
  }

  /** Map a `pg_constraint.confmatchtype` code to its [ForeignKeyMatchType]. */
  private fun matchTypeFor(code: String?): ForeignKeyMatchType = when (code?.firstOrNull()) {
    's' -> ForeignKeyMatchType.SIMPLE
    'f' -> ForeignKeyMatchType.FULL
    'p' -> ForeignKeyMatchType.PARTIAL
    else -> error("Unknown pg_constraint match type code '$code'")
  }
}
