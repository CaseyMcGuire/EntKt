@file:OptIn(entkt.query.EntktInternal::class)

package entkt.postgres

import entkt.query.OrderField
import entkt.query.Predicate
import entkt.runtime.query.AggregateFunction
import entkt.runtime.query.AggregateResultRow
import entkt.runtime.query.EagerWindowStrategy
import entkt.runtime.query.QueryLockMode
import entkt.runtime.driver.ColumnMetadata
import entkt.runtime.driver.DirectToManyQuery
import entkt.runtime.driver.EntitySchema
import entkt.runtime.driver.IdStrategy
import entkt.runtime.driver.RelatedRow
import entkt.runtime.driver.RelatedRows
import entkt.schema.FieldType
import java.sql.Connection
import java.sql.ResultSet

/**
 * Fails when a finished statement has more parameters than PostgreSQL accepts, before it is
 * prepared. Operations whose parameter count depends on the data call it: `query`, `count`,
 * `exists`, `aggregate`, `updateMany` and `deleteMany`. `insertMany` and `deleteManyByIds` split
 * their statements instead, and a single-row operation cannot reach the limit.
 */
private fun checkBindLimit(paramCount: Int, operation: String, table: String) {
  if (paramCount > POSTGRES_BIND_PARAMETER_LIMIT) {
    throw PostgresBindLimitException(
      "PostgreSQL $operation on \"$table\" requires " +
        "%,d".format(java.util.Locale.ROOT, paramCount) +
        " bind parameters; PostgreSQL supports at most " +
        "%,d".format(java.util.Locale.ROOT, POSTGRES_BIND_PARAMETER_LIMIT) +
        ". Reduce the root result size or split the query. " +
        "Large relationship batches are not yet chunked.",
    )
  }
}

/**
 * Every read, write and lock of the driver, as a function of a JDBC [Connection]. [PostgresDriver]
 * calls it with a pooled connection per call, and [PostgresTransactionalDriver] with the one
 * connection of its transaction. It holds no connection of its own.
 */
internal class PostgresOperations(
  private val registry: Map<String, EntitySchema>,
  private val codec: PostgresValueCodec,
) {
  companion object {
    // Aggregate metric-column type compatibility (mirrors the generated column
    // markers): sum/avg are numeric-only; min/max are over comparable scalars.
    private val NUMERIC_FIELD_TYPES =
      setOf(FieldType.INT, FieldType.LONG, FieldType.FLOAT, FieldType.DOUBLE)
    private val COMPARABLE_FIELD_TYPES =
      NUMERIC_FIELD_TYPES + setOf(FieldType.STRING, FieldType.INSTANT, FieldType.DATE)
    // Group keys add the non-comparable scalars (bool/uuid/enum); bytes, pgvector,
    // and JSON are excluded (they have no group-key meaning).
    private val GROUPABLE_FIELD_TYPES =
      COMPARABLE_FIELD_TYPES + setOf(FieldType.BOOL, FieldType.UUID, FieldType.ENUM)
  }

  private fun schemaFor(table: String): EntitySchema =
    registry[table] ?: error("Unregistered table: $table")

  fun <T> copyJsonValue(table: String, column: String, value: T): T {
    val schema = schemaFor(table)
    val metadata = schema.columns.firstOrNull { it.name == column }
      ?: error("Unknown column '$table.$column'")
    require(metadata.fieldType == FieldType.JSON) {
      "Column '$table.$column' is not a typed JSON column"
    }
    return codec.copyJsonValue(table, metadata, value)
  }

  fun insert(
    conn: Connection,
    table: String,
    values: Map<String, Any?>,
  ): Map<String, Any?> {
    val schema = schemaFor(table)

    // For numeric auto-id strategies, drop the id column from the
    // INSERT entirely so the SERIAL/BIGSERIAL default fires. CLIENT_UUID
    // and EXPLICIT must supply the id themselves; that's the contract
    // generated `save()` already follows.
    val skipId = (schema.idStrategy == IdStrategy.AUTO_INT ||
      schema.idStrategy == IdStrategy.AUTO_LONG) &&
      values[schema.idColumnName] == null

    val cols = values.keys.filter { !(skipId && it == schema.idColumnName) }
    val placeholders = cols.joinToString(", ") { "?" }
    val colList = cols.joinToString(", ") { quote(it) }
    val sql = if (cols.isEmpty()) {
      "INSERT INTO ${quote(table)} DEFAULT VALUES RETURNING *"
    } else {
      "INSERT INTO ${quote(table)} ($colList) VALUES ($placeholders) RETURNING *"
    }

    return conn.prepareStatement(sql).useQuietClose { stmt ->
      for ((i, col) in cols.withIndex()) {
        codec.bindColumn(stmt, i + 1, schema, col, values[col])
      }
      stmt.executeQuery().useQuietClose { rs ->
        check(rs.next()) { "INSERT into $table returned no row" }
        codec.decodeRow(rs, schema.tableName, schema.columns)
      }
    }
  }

  /**
   * `INSERT ... ON CONFLICT (conflictColumns) DO NOTHING RETURNING *`. Returns the inserted row, or
   * null when a row with the same [conflictColumns] exists. A violation of any other constraint
   * still throws.
   */
  fun insertIgnore(
    conn: Connection,
    table: String,
    values: Map<String, Any?>,
    conflictColumns: List<String>,
  ): Map<String, Any?>? {
    val schema = schemaFor(table)

    val skipId = (schema.idStrategy == IdStrategy.AUTO_INT ||
      schema.idStrategy == IdStrategy.AUTO_LONG) &&
      values[schema.idColumnName] == null

    val cols = values.keys.filter { !(skipId && it == schema.idColumnName) }
    val placeholders = cols.joinToString(", ") { "?" }
    val colList = cols.joinToString(", ") { quote(it) }
    val conflictList = conflictColumns.joinToString(", ") { quote(it) }
    val valuesClause = if (cols.isEmpty()) "DEFAULT VALUES" else "($colList) VALUES ($placeholders)"
    val sql =
      "INSERT INTO ${quote(table)} $valuesClause ON CONFLICT ($conflictList) DO NOTHING RETURNING *"

    return conn.prepareStatement(sql).useQuietClose { stmt ->
      for ((i, col) in cols.withIndex()) {
        codec.bindColumn(stmt, i + 1, schema, col, values[col])
      }
      stmt.executeQuery().useQuietClose { rs ->
        // No assertion: a conflict legitimately produces zero rows.
        if (rs.next()) codec.decodeRow(rs, schema.tableName, schema.columns) else null
      }
    }
  }

  fun update(
    conn: Connection,
    table: String,
    id: Any,
    values: Map<String, Any?>,
  ): Map<String, Any?>? {
    val schema = schemaFor(table)
    // Never let an update rewrite the primary key.
    val cols = values.keys.filter { it != schema.idColumnName }
    if (cols.isEmpty()) {
      // Nothing to update; just return the existing row (or null).
      return byId(conn, table, id)
    }
    val setClause = cols.joinToString(", ") { "${quote(it)} = ?" }
    val sql = "UPDATE ${quote(table)} SET $setClause WHERE ${quote(schema.idColumnName)} = ? RETURNING *"

    return conn.prepareStatement(sql).useQuietClose { stmt ->
      for ((i, col) in cols.withIndex()) {
        codec.bindColumn(stmt, i + 1, schema, col, values[col])
      }
      codec.bind(stmt, cols.size + 1, schema.columnType(schema.idColumnName), id)
      stmt.executeQuery().useQuietClose { rs ->
        if (rs.next()) codec.decodeRow(rs, schema.tableName, schema.columns) else null
      }
    }
  }

  fun byId(conn: Connection, table: String, id: Any): Map<String, Any?>? {
    val schema = schemaFor(table)
    val sql = "SELECT * FROM ${quote(table)} WHERE ${quote(schema.idColumnName)} = ?"
    return conn.prepareStatement(sql).useQuietClose { stmt ->
      codec.bind(stmt, 1, schema.columnType(schema.idColumnName), id)
      stmt.executeQuery().useQuietClose { rs ->
        if (rs.next()) codec.decodeRow(rs, schema.tableName, schema.columns) else null
      }
    }
  }

  fun buildSelectSql(
    table: String,
    predicates: List<Predicate<*>>,
    orderBy: List<OrderField<*>>,
    limit: Int?,
    offset: Int?,
    lockMode: QueryLockMode = QueryLockMode.None,
  ): PreparedSql {
    val schema = schemaFor(table)
    val builder = PredicateSqlBuilder(registry)
    val baseAlias = "t0"

    val sql = StringBuilder()
    sql.append("SELECT ").append(baseAlias).append(".* FROM ")
      .append(quote(table)).append(" AS ").append(baseAlias)

    val combined = predicates.andTogether()
    if (combined != null) {
      val whereSql = builder.lower(combined, schema, baseAlias)
      sql.append(" WHERE ").append(whereSql)
    }

    if (orderBy.isNotEmpty()) {
      // Rendering (incl. pgvector distance operands appended to
      // builder.params after the WHERE params, so the placeholder
      // order matches the SQL text) is shared with the shaped
      // traversal-source subquery — see PredicateSqlBuilder.orderBySql.
      sql.append(" ORDER BY ").append(builder.orderBySql(orderBy, schema, baseAlias))
    }

    if (limit != null) sql.append(" LIMIT ").append(limit)
    if (offset != null) sql.append(" OFFSET ").append(offset)
    when (lockMode) {
      QueryLockMode.None -> Unit
      QueryLockMode.ForUpdate -> sql.append(" FOR UPDATE OF ").append(baseAlias)
      QueryLockMode.ForUpdateSkipLocked ->
        sql.append(" FOR UPDATE OF ").append(baseAlias).append(" SKIP LOCKED")
    }

    return PreparedSql(sql.toString(), builder.params.toList())
  }

  fun query(
    conn: Connection,
    table: String,
    predicates: List<Predicate<*>>,
    orderBy: List<OrderField<*>>,
    limit: Int?,
    offset: Int?,
    lockMode: QueryLockMode = QueryLockMode.None,
  ): List<Map<String, Any?>> {
    if (lockMode != QueryLockMode.None) {
      check(!conn.autoCommit) { "Query FOR UPDATE requires a transaction connection" }
    }
    val schema = schemaFor(table)
    val prepared = buildSelectSql(table, predicates, orderBy, limit, offset, lockMode)
    checkBindLimit(prepared.params.size, "query", table)

    return conn.prepareStatement(prepared.sql).useQuietClose { stmt ->
      for ((i, p) in prepared.params.withIndex()) {
        codec.bind(stmt, i + 1, p.type, p.value)
      }
      stmt.executeQuery().useQuietClose { rs ->
        val out = ArrayList<Map<String, Any?>>()
        while (rs.next()) out.add(codec.decodeRow(rs, schema.tableName, schema.columns))
        out
      }
    }
  }

  /**
   * Reads the related rows of many parents in one statement. The parent keys go as one array
   * parameter (`fk = ANY(?)`), and a limit or offset per parent is applied with
   * `ROW_NUMBER() OVER (PARTITION BY fk ORDER BY ...)`. Without one, the ranking is left out.
   *
   * The window bounds are computed as `Long`. The ranking column is named so that it matches no
   * registered column, and it is not returned. No parent keys, or a limit of zero, returns nothing
   * without a database call.
   */
  fun queryDirectToMany(conn: Connection, query: DirectToManyQuery): RelatedRows {
    val schema = schemaFor(query.targetTable)
    val fkColumn = query.targetForeignKey
    // Validate before the data gates so a malformed plan fails
    // fast even when the gated read would perform no I/O.
    schema.columnType(fkColumn)
      ?: error("'${query.targetTable}.$fkColumn' is not a registered column")
    // The effective order is the deterministic-selection contract:
    // ranking (and chunk-free global row order) is meaningless
    // without it, and the runtime always supplies at least the
    // framework's primary-key term.
    require(query.effectiveOrder.isNotEmpty()) {
      "queryDirectToMany for '${query.targetTable}' requires a non-empty effective order"
    }
    if (query.sourceKeys.isEmpty() || query.window.limit == 0) {
      return RelatedRows(emptyList(), EagerWindowStrategy.STORAGE_NATIVE)
    }

    val prepared = buildDirectToManySql(query)
    checkBindLimit(prepared.params.size, "direct to-many query", query.targetTable)

    return conn.prepareStatement(prepared.sql).useQuietClose { stmt ->
      for ((i, p) in prepared.params.withIndex()) {
        val value = p.value
        if (value is PgTypedArray) {
          stmt.setArray(i + 1, conn.createArrayOf(value.typeName, value.elements))
        } else {
          codec.bind(stmt, i + 1, p.type, p.value)
        }
      }
      stmt.executeQuery().useQuietClose { rs ->
        val rows = ArrayList<RelatedRow>()
        while (rs.next()) {
          val decoded = codec.decodeRow(rs, schema.tableName, schema.columns)
          rows.add(RelatedRow(decoded[fkColumn], decoded))
        }
        RelatedRows(rows, EagerWindowStrategy.STORAGE_NATIVE)
      }
    }
  }

  /**
   * The statement and parameters that [queryDirectToMany] runs, without running them, so that a
   * test can check the SQL. The parent keys are one [PgTypedArray] parameter.
   */
  fun buildDirectToManySql(query: DirectToManyQuery): PreparedSql {
    val schema = schemaFor(query.targetTable)
    val fkColumn = query.targetForeignKey
    val fkType = schema.columnType(fkColumn)
      ?: error("'${query.targetTable}.$fkColumn' is not a registered column")
    require(query.effectiveOrder.isNotEmpty()) {
      "queryDirectToMany for '${query.targetTable}' requires a non-empty effective order"
    }
    val window = query.window

    val arrayTypeName = when (fkType) {
      FieldType.INT -> "integer"
      FieldType.LONG -> "bigint"
      FieldType.STRING -> "text"
      FieldType.UUID -> "uuid"
      else -> error(
        "'${query.targetTable}.$fkColumn' is $fkType, which cannot transport " +
          "parent keys as a typed array",
      )
    }
    // Same normalization scalar binds get (exact INT/LONG
    // conversion), so a raw Number subtype behaves identically on
    // the array path and the emulated fallback's IN list.
    val arrayElements = query.sourceKeys
      .map { codec.idCorrelationKey(fkType, it) }
      .toTypedArray()
    val arrayParam = Param(null, PgTypedArray(arrayTypeName, arrayElements))

    val builder = PredicateSqlBuilder(registry)
    val combined = query.targetPredicates.andTogether()
    val ranked = window.limit != null || window.offset > 0

    val sql: String
    val params: List<Param>
    if (!ranked) {
      // Param order mirrors SQL text: array, predicate binds,
      // ordering operands.
      val predicateSql = combined?.let { builder.lower(it, schema, "t0") }
      val orderSql = builder.orderBySql(query.effectiveOrder, schema, "t0")
      sql = buildString {
        append("SELECT t0.* FROM ").append(quote(query.targetTable)).append(" AS t0")
        append(" WHERE t0.").append(quote(fkColumn)).append(" = ANY(?)")
        if (predicateSql != null) append(" AND (").append(predicateSql).append(")")
        append(" ORDER BY ").append(orderSql)
      }
      params = listOf(arrayParam) + builder.params
    } else {
      // The ranked input applies every frozen predicate BEFORE
      // ROW_NUMBER() is assigned — filtering after ranking could
      // return fewer than the requested limit while later
      // matching rows exist. Param order mirrors SQL text: the
      // OVER (ORDER BY ...) operands sit in the select list and
      // therefore bind FIRST, then the array, predicate binds,
      // rank bounds, and the outer ordering operands.
      val rankAlias = allocateRankAlias(schema)
      val overOrderSql = builder.orderBySql(query.effectiveOrder, schema, "t0")
      val overOrderEnd = builder.params.size
      val predicateSql = combined?.let { builder.lower(it, schema, "t0") }
      val predicateEnd = builder.params.size
      val outerOrderSql = builder.orderBySql(query.effectiveOrder, schema, "t1")
      val overOrderParams = builder.params.subList(0, overOrderEnd).toList()
      val predicateParams = builder.params.subList(overOrderEnd, predicateEnd).toList()
      val outerOrderParams = builder.params.subList(predicateEnd, builder.params.size).toList()
      // Long arithmetic: the Kotlin DSL bounds are Ints, but
      // offset + limit must never be evaluated in Int width.
      val lowerBound = window.offset.toLong()
      val upperBound = window.limit?.let { window.offset.toLong() + it.toLong() }
      val boundParams = listOfNotNull(
        Param(FieldType.LONG, lowerBound),
        upperBound?.let { Param(FieldType.LONG, it) },
      )
      // Both select lists name the registered columns. `t0.*` would also bring in columns the table
      // has but the schema does not, and one of those could have the ranking column's name.
      val innerColumns = schema.columns.joinToString(", ") { "t0.${quote(it.name)}" }
      val outerColumns = schema.columns.joinToString(", ") { "t1.${quote(it.name)}" }
      sql = buildString {
        append("SELECT ").append(outerColumns).append(" FROM (")
        append("SELECT ").append(innerColumns).append(", ROW_NUMBER() OVER (PARTITION BY t0.")
        append(quote(fkColumn)).append(" ORDER BY ").append(overOrderSql)
        append(") AS ").append(quote(rankAlias))
        append(" FROM ").append(quote(query.targetTable)).append(" AS t0")
        append(" WHERE t0.").append(quote(fkColumn)).append(" = ANY(?)")
        if (predicateSql != null) append(" AND (").append(predicateSql).append(")")
        append(") AS t1 WHERE t1.").append(quote(rankAlias)).append(" > ?")
        if (upperBound != null) {
          append(" AND t1.").append(quote(rankAlias)).append(" <= ?")
        }
        append(" ORDER BY ").append(outerOrderSql)
      }
      params = overOrderParams + arrayParam + predicateParams + boundParams + outerOrderParams
    }

    return PreparedSql(sql, params)
  }

  /**
   * A name for the ranking column that no registered column has. A schema built by hand can use
   * any column name, so the name is checked instead of assumed.
   */
  private fun allocateRankAlias(schema: EntitySchema): String {
    var candidate = "__entkt_rank"
    var suffix = 0
    while (schema.columns.any { it.name == candidate }) {
      candidate = "__entkt_rank_${suffix++}"
    }
    return candidate
  }

  fun buildCountSql(table: String, predicates: List<Predicate<*>>): PreparedSql {
    val schema = schemaFor(table)
    val builder = PredicateSqlBuilder(registry)
    val baseAlias = "t0"

    val sql = StringBuilder()
    sql.append("SELECT COUNT(*) FROM ")
      .append(quote(table)).append(" AS ").append(baseAlias)

    val combined = predicates.andTogether()
    if (combined != null) {
      val whereSql = builder.lower(combined, schema, baseAlias)
      sql.append(" WHERE ").append(whereSql)
    }

    return PreparedSql(sql.toString(), builder.params)
  }

  fun count(
    conn: Connection,
    table: String,
    predicates: List<Predicate<*>>,
  ): Long {
    val prepared = buildCountSql(table, predicates)
    checkBindLimit(prepared.params.size, "count", table)

    return conn.prepareStatement(prepared.sql).useQuietClose { stmt ->
      for ((i, p) in prepared.params.withIndex()) {
        codec.bind(stmt, i + 1, p.type, p.value)
      }
      stmt.executeQuery().useQuietClose { rs ->
        rs.next()
        rs.getLong(1)
      }
    }
  }

  fun aggregate(
    conn: Connection,
    table: String,
    function: AggregateFunction,
    column: String?,
    predicates: List<Predicate<*>>,
    groupBy: String?,
  ): List<AggregateResultRow> {
    val schema = schemaFor(table)
    // Validate identifiers against the registered schema BEFORE rendering SQL.
    // The method takes raw String?, so a bad column must fail with a clear,
    // field-named error rather than reaching Postgres as a query error.
    require(function == AggregateFunction.COUNT || column != null) {
      "$function requires a metric column"
    }
    // COUNT lowers to COUNT(*) and ignores a column, so reject a stray one
    // rather than silently dropping it (least surprise on the raw driver API).
    require(function != AggregateFunction.COUNT || column == null) {
      "COUNT does not take a metric column; pass column = null"
    }
    require(column == null || schema.columns.any { it.name == column }) {
      "$table.$column is not a column on $table"
    }
    require(groupBy == null || schema.columns.any { it.name == groupBy }) {
      "$table.$groupBy is not a column on $table"
    }
    // The group key must be a groupable type — the generated API gates this
    // via GroupableColumn; the raw entry point must too, so grouping by a
    // bytes / pgvector / JSON column fails clearly instead of reaching SQL.
    val groupType = groupBy?.let { g -> schema.columns.first { it.name == g }.fieldType }
    require(groupBy == null || groupType in GROUPABLE_FIELD_TYPES) {
      "$table.$groupBy is $groupType, which cannot be a group key"
    }
    // The metric must be type-compatible with the function. The generated API
    // enforces this at compile time via column markers, but the raw String?
    // entry point must too, so SUM(text) / MIN(enum) fail with a clear error
    // instead of a Postgres error or undocumented behavior.
    val metricType = column?.let { c -> schema.columns.first { it.name == c }.fieldType }
    when (function) {
      AggregateFunction.COUNT -> {}
      AggregateFunction.SUM, AggregateFunction.AVG -> require(metricType in NUMERIC_FIELD_TYPES) {
        "$function requires a numeric column, but $table.$column is $metricType"
      }
      AggregateFunction.MIN, AggregateFunction.MAX -> require(metricType in COMPARABLE_FIELD_TYPES) {
        "$function requires a comparable column, but $table.$column is $metricType"
      }
    }

    val builder = PredicateSqlBuilder(registry)
    val baseAlias = "t0"
    val metricSql = when (function) {
      AggregateFunction.COUNT -> "COUNT(*)"
      AggregateFunction.SUM -> "SUM($baseAlias.${quote(column!!)})"
      AggregateFunction.AVG -> "AVG($baseAlias.${quote(column!!)})"
      AggregateFunction.MIN -> "MIN($baseAlias.${quote(column!!)})"
      AggregateFunction.MAX -> "MAX($baseAlias.${quote(column!!)})"
    }

    // Alias the group key as "k" and the metric as "v" so the by-name
    // [PostgresValueCodec.decodeColumn] / getX("v") below read the right
    // ResultSet columns.
    val sql = StringBuilder("SELECT ")
    if (groupBy != null) {
      sql.append(baseAlias).append('.').append(quote(groupBy))
        .append(" AS ").append(quote("k")).append(", ")
    }
    sql.append(metricSql).append(" AS ").append(quote("v"))
    sql.append(" FROM ").append(quote(table)).append(" AS ").append(baseAlias)

    val combined = predicates.andTogether()
    if (combined != null) {
      sql.append(" WHERE ").append(builder.lower(combined, schema, baseAlias))
    }
    if (groupBy != null) {
      sql.append(" GROUP BY ").append(baseAlias).append('.').append(quote(groupBy))
    }

    val groupCol = groupBy?.let { gb -> schema.columns.first { it.name == gb } }
    val metricCol = column?.let { c -> schema.columns.first { it.name == c } }
    checkBindLimit(builder.params.size, "aggregate", table)

    return conn.prepareStatement(sql.toString()).useQuietClose { stmt ->
      for ((i, p) in builder.params.withIndex()) {
        codec.bind(stmt, i + 1, p.type, p.value)
      }
      stmt.executeQuery().useQuietClose { rs ->
        val out = ArrayList<AggregateResultRow>()
        while (rs.next()) {
          // The group key decodes as its column's type; an enum column
          // decodes to its stored String, which the generated terminal
          // maps back to the enum via the column's metadata.
          val key = groupCol?.let { codec.decodeColumn(rs, table, it.copy(name = "k")) }
          val value = decodeAggregateValue(rs, function, metricCol, table)
          out.add(AggregateResultRow(key, value))
        }
        out
      }
    }
  }

  private fun decodeAggregateValue(
    rs: ResultSet,
    function: AggregateFunction,
    metricCol: ColumnMetadata?,
    table: String,
  ): Any? = when (function) {
    // COUNT(*) is never NULL — 0 for an empty (ungrouped) result.
    AggregateFunction.COUNT -> rs.getLong("v")
    // AVG is double regardless of input; null over an empty/all-NULL set.
    AggregateFunction.AVG -> rs.getDouble("v").let { if (rs.wasNull()) null else it }
    // SUM widens integral inputs to Long and keeps floating as Double.
    AggregateFunction.SUM -> when (metricCol!!.fieldType) {
      FieldType.INT, FieldType.LONG -> rs.getLong("v").let { if (rs.wasNull()) null else it }
      FieldType.FLOAT, FieldType.DOUBLE -> rs.getDouble("v").let { if (rs.wasNull()) null else it }
      else -> error("SUM is only valid on a numeric column, not ${metricCol.fieldType}")
    }
    // MIN/MAX return the metric column's own type — reuse the row decoder.
    AggregateFunction.MIN, AggregateFunction.MAX ->
      codec.decodeColumn(rs, table, metricCol!!.copy(name = "v"))
  }

  fun exists(
    conn: Connection,
    table: String,
    predicates: List<Predicate<*>>,
  ): Boolean {
    val schema = schemaFor(table)
    val builder = PredicateSqlBuilder(registry)
    val baseAlias = "t0"

    val sql = StringBuilder()
    sql.append("SELECT EXISTS(SELECT 1 FROM ")
      .append(quote(table)).append(" AS ").append(baseAlias)

    val combined = predicates.andTogether()
    if (combined != null) {
      val whereSql = builder.lower(combined, schema, baseAlias)
      sql.append(" WHERE ").append(whereSql)
    }
    sql.append(")")
    checkBindLimit(builder.params.size, "exists", table)

    return conn.prepareStatement(sql.toString()).useQuietClose { stmt ->
      for ((i, p) in builder.params.withIndex()) {
        codec.bind(stmt, i + 1, p.type, p.value)
      }
      stmt.executeQuery().useQuietClose { rs ->
        rs.next()
        rs.getBoolean(1)
      }
    }
  }

  fun delete(conn: Connection, table: String, id: Any): Boolean {
    val schema = schemaFor(table)
    val sql = "DELETE FROM ${quote(table)} WHERE ${quote(schema.idColumnName)} = ?"
    return conn.prepareStatement(sql).useQuietClose { stmt ->
      codec.bind(stmt, 1, schema.columnType(schema.idColumnName), id)
      stmt.executeUpdate() > 0
    }
  }

  fun insertMany(
    conn: Connection,
    table: String,
    values: List<Map<String, Any?>>,
  ): List<Map<String, Any?>> {
    if (values.isEmpty()) return emptyList()
    val schema = schemaFor(table)

    val isAutoId = schema.idStrategy == IdStrategy.AUTO_INT ||
      schema.idStrategy == IdStrategy.AUTO_LONG

    // Normalize rows: for auto-id schemas, treat explicit null id the
    // same as omitted id (both should use the serial default).
    val normalized = if (isAutoId) {
      values.map { row ->
        if (row.containsKey(schema.idColumnName) && row[schema.idColumnName] == null)
          row - schema.idColumnName
        else row
      }
    } else values

    // Group rows by their column sets so each group gets its own
    // multi-row INSERT. This ensures absent columns use database
    // defaults rather than being bound as NULL.
    // Track original indices so we can return results in input order.
    data class IndexedRow(val index: Int, val row: Map<String, Any?>)

    val groups = normalized.mapIndexed { i, row -> IndexedRow(i, row) }
      .groupBy { it.row.keys }

    val results = arrayOfNulls<Map<String, Any?>>(values.size)

    inTransaction(conn) {
      for ((keys, indexedRows) in groups) {
        val rows = indexedRows.map { it.row }
        val skipId = isAutoId && rows.all { it[schema.idColumnName] == null }
        val cols = keys.filter { !(skipId && it == schema.idColumnName) }.toList()

        if (cols.isEmpty()) {
          // All rows in this group are empty maps — per-row DEFAULT VALUES.
          for (ir in indexedRows) {
            results[ir.index] = insert(conn, table, ir.row)
          }
          continue
        }

        // PostgreSQL does not promise an order for RETURNING rows, so a statement of several rows
        // gives every row an id, the caller's or one reserved from the sequence, and matches the
        // returned rows to the inputs by id.
        val allocated = if (rows.size > 1 && skipId) {
          preallocateSequenceIds(conn, schema, rows.size)
        } else null
        val insertCols = if (allocated != null) listOf(schema.idColumnName) + cols else cols
        val correlationIds: List<Any?>? = when {
          rows.size == 1 -> null
          allocated != null -> allocated.ids
          schema.idColumnName in insertCols -> rows.map { it[schema.idColumnName] }
          else -> null
        }

        if (rows.size > 1 && correlationIds == null) {
          // The ids come from a database default that is not a sequence, so there is nothing to match
          // returned rows by. Insert one row per statement instead.
          for (ir in indexedRows) {
            results[ir.index] = insert(conn, table, ir.row)
          }
          continue
        }

        // GENERATED ALWAYS AS IDENTITY rejects explicit id values
        // unless the statement says OVERRIDING SYSTEM VALUE; the
        // clause is only valid against identity columns, so it is
        // emitted exactly when preallocation saw one.
        val overriding = if (allocated?.overridingSystemValue == true) "OVERRIDING SYSTEM VALUE " else ""
        val maxRowsPerStatement = POSTGRES_BIND_PARAMETER_LIMIT / insertCols.size
        check(maxRowsPerStatement > 0) {
          "A row for '$table' requires ${insertCols.size} bind parameters, exceeding " +
            "PostgreSQL's $POSTGRES_BIND_PARAMETER_LIMIT-parameter limit"
        }
        val singlePlaceholders = "(${insertCols.joinToString(", ") { "?" }})"
        val colList = insertCols.joinToString(", ") { quote(it) }

        // A logical insertMany may exceed PostgreSQL's bind limit.
        // Split it into physical statements on this same connection;
        // inTransaction keeps every chunk atomic, while original
        // indices and correlation ids preserve the public order.
        var offset = 0
        while (offset < rows.size) {
          val end = minOf(offset + maxRowsPerStatement, rows.size)
          val chunkRows = rows.subList(offset, end)
          val chunkIndexedRows = indexedRows.subList(offset, end)
          val chunkCorrelationIds = correlationIds?.subList(offset, end)
          val allPlaceholders = chunkRows.joinToString(", ") { singlePlaceholders }
          val sql =
            "INSERT INTO ${quote(table)} ($colList) ${overriding}VALUES $allPlaceholders RETURNING *"

          conn.prepareStatement(sql).useQuietClose { stmt ->
            var idx = 1
            chunkRows.forEachIndexed { rowI, row ->
              for (col in insertCols) {
                val v = if (allocated != null && col == schema.idColumnName) {
                  allocated.ids[offset + rowI]
                } else {
                  row[col]
                }
                codec.bindColumn(stmt, idx++, schema, col, v)
              }
            }
            stmt.executeQuery().useQuietClose { rs ->
              if (chunkCorrelationIds == null) {
                // Only reachable for a single-row group (the
                // multi-row no-key case took the per-row
                // branch above): one row in, one row out.
                for (ir in chunkIndexedRows) {
                  check(rs.next()) { "INSERT RETURNING produced fewer rows than expected" }
                  results[ir.index] = codec.decodeRow(rs, schema.tableName, schema.columns)
                }
              } else {
                val byId = HashMap<Any?, Map<String, Any?>>(chunkRows.size * 2)
                while (rs.next()) {
                  val decoded = codec.decodeRow(rs, schema.tableName, schema.columns)
                  byId[idKey(schema, decoded[schema.idColumnName])] = decoded
                }
                check(byId.size == chunkRows.size) {
                  "INSERT RETURNING produced ${byId.size} distinct ids for ${chunkRows.size} rows"
                }
                chunkIndexedRows.forEachIndexed { rowI, ir ->
                  results[ir.index] = checkNotNull(byId[idKey(schema, chunkCorrelationIds[rowI])]) {
                    "INSERT RETURNING is missing the row for id ${chunkCorrelationIds[rowI]}"
                  }
                }
              }
            }
          }
          offset = end
        }
      }
    }

    @Suppress("UNCHECKED_CAST")
    return results.toList() as List<Map<String, Any?>>
  }

  private data class PreallocatedIds(
    val ids: List<Any>,
    /** True when the id column is GENERATED ALWAYS AS IDENTITY. */
    val overridingSystemValue: Boolean,
  )

  /**
   * Reserves [n] ids from the id column's sequence in one round trip, so that a multi-row insert
   * can bind them and match its returned rows by id. Returns null when the column has no sequence.
   * It also reports whether the column is `GENERATED ALWAYS AS IDENTITY`, where the insert needs
   * `OVERRIDING SYSTEM VALUE`.
   *
   * Reserved ids are not given back when the transaction rolls back. Because the whole batch is
   * reserved first, a trigger or default that reads `currval()` sees the last reserved value for
   * every row.
   */
  private fun preallocateSequenceIds(conn: Connection, schema: EntitySchema, n: Int): PreallocatedIds? {
    val quotedTable = "\"" + schema.tableName.replace("\"", "\"\"") + "\""
    var generatedAlways = false
    conn.prepareStatement(
      """
      SELECT c.identity_generation = 'ALWAYS'
      FROM pg_class cl
      JOIN pg_namespace ns ON ns.oid = cl.relnamespace
      JOIN information_schema.columns c
        ON c.table_name = cl.relname AND c.table_schema = ns.nspname
      WHERE cl.oid = to_regclass(?) AND c.column_name = ?
      """.trimIndent(),
    ).useQuietClose { stmt ->
      stmt.setString(1, quotedTable)
      stmt.setString(2, schema.idColumnName)
      stmt.executeQuery().useQuietClose { rs ->
        if (rs.next()) generatedAlways = rs.getBoolean(1) && !rs.wasNull()
      }
    }

    val ids = ArrayList<Any>(n)
    conn.prepareStatement(
      "SELECT nextval(pg_get_serial_sequence(?, ?)) FROM generate_series(1, ?)",
    ).useQuietClose { stmt ->
      stmt.setString(1, quotedTable)
      stmt.setString(2, schema.idColumnName)
      stmt.setInt(3, n)
      stmt.executeQuery().useQuietClose { rs ->
        while (rs.next()) {
          val v = rs.getLong(1)
          if (rs.wasNull()) return null
          ids.add(
            if (schema.idStrategy == IdStrategy.AUTO_INT) {
              check(v in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) {
                "Preallocated id $v for '${schema.tableName}.${schema.idColumnName}' exceeds the INT range"
              }
              v.toInt()
            } else {
              v
            },
          )
        }
      }
    }
    return if (ids.size == n) PreallocatedIds(ids, generatedAlways) else null
  }

  /**
   * Normalize an id value for correlation-map lookups through the same exact
   * conversion used for JDBC binding. This matters for custom [Number]
   * implementations, whose `toLong()` may disagree with the decimal text
   * accepted by [PostgresValueCodec]. Non-integral ids retain their own
   * equality semantics.
   */
  private fun idKey(schema: EntitySchema, value: Any?): Any? {
    val idType = schema.columns.first { it.name == schema.idColumnName }.fieldType
    return codec.idCorrelationKey(idType, value)
  }

  fun updateMany(
    conn: Connection,
    table: String,
    values: Map<String, Any?>,
    predicates: List<Predicate<*>>,
  ): Int {
    val schema = schemaFor(table)
    val cols = values.keys.filter { it != schema.idColumnName }
    if (cols.isEmpty()) return 0

    val builder = PredicateSqlBuilder(registry)
    val baseAlias = "t0"

    val setClause = cols.joinToString(", ") { "${quote(it)} = ?" }
    val sql = StringBuilder()
    sql.append("UPDATE ${quote(table)} AS $baseAlias SET $setClause")

    val combined = predicates.andTogether()
    if (combined != null) {
      val whereSql = builder.lower(combined, schema, baseAlias)
      sql.append(" WHERE ").append(whereSql)
    }

    // SET values and predicate parameters share one bind budget.
    checkBindLimit(cols.size + builder.params.size, "updateMany", table)

    return conn.prepareStatement(sql.toString()).useQuietClose { stmt ->
      var idx = 1
      for (col in cols) {
        codec.bindColumn(stmt, idx++, schema, col, values[col])
      }
      for (p in builder.params) {
        codec.bind(stmt, idx++, p.type, p.value)
      }
      stmt.executeUpdate()
    }
  }

  fun deleteMany(
    conn: Connection,
    table: String,
    predicates: List<Predicate<*>>,
  ): Int {
    val schema = schemaFor(table)
    val builder = PredicateSqlBuilder(registry)
    val baseAlias = "t0"

    val sql = StringBuilder()
    sql.append("DELETE FROM ${quote(table)} AS $baseAlias")

    val combined = predicates.andTogether()
    if (combined != null) {
      val whereSql = builder.lower(combined, schema, baseAlias)
      sql.append(" WHERE ").append(whereSql)
    }

    checkBindLimit(builder.params.size, "deleteMany", table)

    return conn.prepareStatement(sql.toString()).useQuietClose { stmt ->
      for ((i, p) in builder.params.withIndex()) {
        codec.bind(stmt, i + 1, p.type, p.value)
      }
      stmt.executeUpdate()
    }
  }

  fun deleteManyByIds(
    conn: Connection,
    table: String,
    idColumn: String,
    ids: List<Any>,
    predicates: List<Predicate<*>>,
  ): List<Any> {
    if (ids.isEmpty()) return emptyList()

    val schema = schemaFor(table)
    require(idColumn == schema.idColumnName) {
      "deleteManyByIds for '$table' requires its registered ID column " +
        "'${schema.idColumnName}', got '$idColumn'"
    }
    val idMetadata = schema.columns.first { it.name == schema.idColumnName }
    val distinctIds = ids.distinct()

    val predicateBuilder = PredicateSqlBuilder(registry)
    val effectivePredicateSql = predicates.andTogether()?.let {
      predicateBuilder.lower(it, schema, "t0")
    }
    val availableIdParameters = POSTGRES_BIND_PARAMETER_LIMIT - predicateBuilder.params.size
    require(availableIdParameters > 0) {
      "Predicates for '$table' use all available PostgreSQL bind parameters"
    }

    val deletedIds = mutableListOf<Any>()
    for (chunk in distinctIds.chunked(availableIdParameters)) {
      val placeholders = chunk.joinToString(", ") { "?" }
      val sql = buildString {
        append("DELETE FROM ${quote(table)} AS t0 WHERE t0.${quote(idColumn)} IN ($placeholders)")
        if (effectivePredicateSql != null) append(" AND (").append(effectivePredicateSql).append(")")
        append(" RETURNING ${quote(idColumn)}")
      }
      conn.prepareStatement(sql).useQuietClose { stmt ->
        var parameterIndex = 1
        for (id in chunk) codec.bind(stmt, parameterIndex++, schema.idType, id)
        for (parameter in predicateBuilder.params) {
          codec.bind(stmt, parameterIndex++, parameter.type, parameter.value)
        }
        stmt.executeQuery().useQuietClose { rs ->
          while (rs.next()) {
            deletedIds += checkNotNull(codec.decodeColumn(rs, schema.tableName, idMetadata)) {
              "DELETE from '$table' returned a null ID"
            }
          }
        }
      }
    }
    return deletedIds
  }

  // ---------- Locking primitives (transaction locking) ----------

  /**
   * Lock the row by id with `SELECT ... FOR UPDATE` and return its
   * current contents. Caller is responsible for the surrounding
   * transaction lifecycle. Returns `null` if no row exists.
   */
  fun readRowForUpdate(conn: Connection, table: String, id: Any): Map<String, Any?>? {
    val schema = schemaFor(table)
    val sql = "SELECT * FROM ${quote(table)} WHERE ${quote(schema.idColumnName)} = ? FOR UPDATE"
    return conn.prepareStatement(sql).useQuietClose { stmt ->
      codec.bind(stmt, 1, schema.idType, id)
      stmt.executeQuery().useQuietClose { rs ->
        if (rs.next()) codec.decodeRow(rs, schema.tableName, schema.columns) else null
      }
    }
  }

  /**
   * Takes an advisory lock for `(table, id)` that lasts until the transaction ends, then reads the
   * row, or returns null when there is none. It makes callers of this method wait for each other;
   * it does not block an ordinary `UPDATE` or `DELETE`. The lock key is the hash codes of the table
   * name and of the id.
   */
  fun serializeOwnerEdgeAndRead(conn: Connection, table: String, id: Any): Map<String, Any?>? {
    schemaFor(table) // fail fast on an unregistered table, matching the other ops
    // pg_advisory_xact_lock(int4, int4) — bind table-name hash and
    // id hash as the two key columns. Hash collisions only mean
    // over-serialization (false sharing), never under-serialization.
    val tableKey = table.hashCode()
    val idKey = id.hashCode()
    conn.prepareStatement("SELECT pg_advisory_xact_lock(?, ?)").useQuietClose { stmt ->
      stmt.setInt(1, tableKey)
      stmt.setInt(2, idKey)
      // The lock is taken by executing the statement; the result
      // set is only discarded. Released through useQuietClose so a
      // close failure can't roll back a transaction whose lock was
      // acquired successfully.
      stmt.executeQuery().useQuietClose { }
    }
    // Then read the row inside the held lock.
    return byId(conn, table, id)
  }

  /**
   * Takes an advisory lock for a relationship key that lasts until the transaction ends, and reads
   * nothing. Both sides of a link table produce the same key, so they wait for each other. The lock
   * key is the hash codes of the table name and of the sorted foreign-key columns; two keys with the same
   * hashes wait for each other needlessly, which is safe.
   */
  fun serializeRelationship(conn: Connection, key: entkt.runtime.mutation.RelationshipLockKey) {
    val junctionKey = key.junctionTable.hashCode()
    val columnsKey = key.fkColumns.hashCode()
    conn.prepareStatement("SELECT pg_advisory_xact_lock(?, ?)").useQuietClose { stmt ->
      stmt.setInt(1, junctionKey)
      stmt.setInt(2, columnsKey)
      // The lock is taken by executing the statement; the result
      // set is only discarded. Released through useQuietClose so a
      // close failure can't roll back a transaction whose lock was
      // acquired successfully.
      stmt.executeQuery().useQuietClose { }
    }
  }

  /**
   * Runs [block] in a transaction on [conn], or directly when one is already open. A failure is
   * unwound as in [PostgresDriver.withTransaction]; see [rollbackAttributingFailure] and
   * [restoreAutoCommit]. It does not close [conn].
   */
  private fun <T> inTransaction(conn: Connection, block: () -> T): T {
    if (!conn.autoCommit) return block()
    conn.autoCommit = false
    // The exception on its way out, if any — a `finally` can't see it,
    // so the outer catch records it for the cleanup to attach to.
    var propagating: Throwable? = null
    var resolved = false
    try {
      try {
        val result = block()
        conn.commit()
        resolved = true
        return result
      } catch (e: Throwable) {
        resolved = rollbackAttributingFailure(conn, e)
        throw e
      }
    } catch (e: Throwable) {
      propagating = e
      throw e
    } finally {
      restoreAutoCommit(conn, propagating, resolved)
    }
  }
}
