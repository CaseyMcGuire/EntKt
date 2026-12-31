package entkt.postgres

import entkt.query.Op
import entkt.query.OrderDirection
import entkt.query.OrderField
import entkt.query.Predicate
import entkt.query.TraversalSourceShape
import entkt.runtime.driver.EdgeMetadata
import entkt.runtime.driver.EntitySchema
import entkt.schema.ColumnStorage
import entkt.schema.FieldType

/**
 * Turns a [Predicate] tree into SQL with placeholders, and collects the value for each placeholder
 * in [params], in order. Use one instance per statement. A leaf becomes `"col" op ?`, and an edge
 * predicate an `EXISTS (...)` subquery built from the [registry]. A value never goes into the SQL
 * text; only table and column names do.
 */
internal class PredicateSqlBuilder(
  private val registry: Map<String, EntitySchema>,
) {
  val params = mutableListOf<Param>()
  private var aliasCounter = 0

  fun nextAlias(): String = "t${++aliasCounter}"

  fun lower(predicate: Predicate<*>, schema: EntitySchema, alias: String): String =
    when (predicate) {
      is Predicate.Leaf<*> -> lowerLeaf(predicate, schema, alias)
      is Predicate.And<*> ->
        "(${lower(predicate.left, schema, alias)} AND ${lower(predicate.right, schema, alias)})"
      is Predicate.Or<*> ->
        "(${lower(predicate.left, schema, alias)} OR ${lower(predicate.right, schema, alias)})"
      is Predicate.HasEdge<*> -> lowerHasEdge(predicate.edge, null, schema, alias)
      is Predicate.HasEdgeWith<*, *> ->
        lowerHasEdge(predicate.edge, predicate.inner, schema, alias)
      is Predicate.HasM2MEdgeFrom<*, *> ->
        lowerInverseM2M(predicate, alias)
      is Predicate.HasEdgeFromShape<*, *> ->
        lowerEdgeFromShape(predicate, schema, alias)
      is Predicate.HasM2MEdgeFromShape<*, *> ->
        lowerM2MEdgeFromShape(predicate, alias)
    }

  /**
   * Render an ORDER BY clause body (no `ORDER BY` keyword) for
   * [orderBy] against [alias]-qualified columns of [schema],
   * appending any pgvector distance operands to [params] in SQL-text
   * order. Shared by the top-level SELECT builder and the shaped
   * traversal-source subquery so the two renderings can't drift.
   */
  fun orderBySql(orderBy: List<OrderField<*>>, schema: EntitySchema, alias: String): String =
    orderBy.joinToString(", ") { of ->
      val dir = if (of.direction == OrderDirection.ASC) "ASC" else "DESC"
      val distance = of.distance
      if (distance != null) {
        // Vector distance ordering: `col <op> ?`, with the operand as a parameter. Its dimension is
        // checked against the column's here, so that a wrong size fails with an error that names the
        // field.
        val operand = distance.operand
        val native = schema.nativeStorage(of.field)
        checkVectorDimensions(native, operand, "orderBy distance on '${schema.tableName}.${of.field}'")
        params.add(Param(FieldType.PGVECTOR, operand))
        // NULLS LAST always: a null embedding has no distance, so it
        // belongs at the end for both nearest-first (asc) and
        // farthest-first (desc). Postgres otherwise defaults nulls
        // FIRST on DESC, which would surface missing embeddings ahead
        // of the actual farthest vectors.
        "$alias.${quote(of.field)} ${distance.operator.sql} ? $dir NULLS LAST"
      } else {
        "$alias.${quote(of.field)} $dir"
      }
    }

  /**
   * Render a [TraversalSourceShape] as a `SELECT <selectedColumn>`
   * subquery preserving the source's predicates, order, limit, and
   * offset — the lowering that makes `queryX()` traversal follow
   * the source query as written.
   */
  private fun sourceShapeSubquery(shape: TraversalSourceShape<*>): String {
    val sourceSchema = registry[shape.table]
      ?: error("Traversal source shape references unregistered table ${shape.table}")
    val sAlias = nextAlias()
    val sql = StringBuilder()
    sql.append("SELECT ").append(sAlias).append('.').append(quote(shape.selectedColumn))
      .append(" FROM ").append(quote(shape.table)).append(" AS ").append(sAlias)
    val combined = shape.predicates.andTogether()
    if (combined != null) {
      sql.append(" WHERE ").append(lower(combined, sourceSchema, sAlias))
    }
    // The order is written even without a limit or offset, where it cannot change the result, so
    // that an invalid order term fails here as it would when the source query runs by itself.
    if (shape.orderBy.isNotEmpty()) {
      sql.append(" ORDER BY ").append(orderBySql(shape.orderBy, sourceSchema, sAlias))
    }
    if (shape.limit != null) sql.append(" LIMIT ").append(shape.limit)
    if (shape.offset != null) sql.append(" OFFSET ").append(shape.offset)
    return sql.toString()
  }

  /**
   * Writes [Predicate.HasEdgeFromShape] as `candidate.<joinColumn> IN (<source subquery>)`. The
   * edge is the candidate's edge back to the source, and the subquery keeps the source query's
   * predicates, order, limit and offset.
   */
  private fun lowerEdgeFromShape(
    predicate: Predicate.HasEdgeFromShape<*, *>,
    candidateSchema: EntitySchema,
    candidateAlias: String,
  ): String {
    val edge = candidateSchema.edgeNameToEdgeMetadata[predicate.edge]
      ?: error("Edge ${candidateSchema.tableName}.${predicate.edge} has no metadata — was the schema registered?")
    return "$candidateAlias.${quote(edge.sourceColumnName)} IN (${sourceShapeSubquery(predicate.source)})"
  }

  /**
   * Writes [Predicate.HasM2MEdgeFromShape] as `candidate.id IN (SELECT j.targetCol FROM junction j
   * WHERE j.sourceCol IN (<source subquery>))`. The junction comes from the source schema's edge.
   */
  private fun lowerM2MEdgeFromShape(
    predicate: Predicate.HasM2MEdgeFromShape<*, *>,
    candidateAlias: String,
  ): String {
    val sourceSchema = registry[predicate.source.table]
      ?: error("HasM2MEdgeFromShape: unregistered source table ${predicate.source.table}")
    val edge = sourceSchema.edgeNameToEdgeMetadata[predicate.edgeName]
      ?: error("HasM2MEdgeFromShape: edge ${predicate.source.table}.${predicate.edgeName} has no metadata")
    if (edge !is EdgeMetadata.Junction) {
      error("HasM2MEdgeFromShape: edge ${predicate.source.table}.${predicate.edgeName} is not M2M")
    }

    val jAlias = nextAlias()
    return "$candidateAlias.${quote(edge.targetColumnName)} IN" +
      " (SELECT $jAlias.${quote(edge.junctionTargetColumnName)} FROM ${quote(edge.junctionTableName)} AS $jAlias" +
      " WHERE $jAlias.${quote(edge.junctionSourceColumnName)} IN (${sourceShapeSubquery(predicate.source)}))"
  }

  /** Field-named label for a predicate operand on `schema.field`. */
  private fun predicateLabel(schema: EntitySchema, field: String): String =
    "predicate on '${schema.tableName}.$field'"

  private fun lowerLeaf(leaf: Predicate.Leaf<*>, schema: EntitySchema, alias: String): String {
    val col = "$alias.${quote(leaf.field)}"
    val type = schema.columnType(leaf.field)
    // Validate native operands (e.g. a wrong-dimension vector in
    // `embedding eq v` / `embedding in [...]`) here, so a predicate
    // gives the same field-named entkt error as writes and distance
    // ordering instead of falling through to an opaque Postgres error.
    // No-ops for non-native columns and non-PgVector operands; the
    // collection ops validate per-item in lowerInList.
    val native = schema.nativeStorage(leaf.field)
    checkVectorDimensions(native, leaf.value, predicateLabel(schema, leaf.field))
    return when (leaf.op) {
      Op.EQ -> {
        params.add(Param(type, leaf.value))
        "$col = ?"
      }
      Op.NEQ -> {
        params.add(Param(type, leaf.value))
        "$col <> ?"
      }
      Op.GT -> {
        params.add(Param(type, leaf.value))
        "$col > ?"
      }
      Op.GTE -> {
        params.add(Param(type, leaf.value))
        "$col >= ?"
      }
      Op.LT -> {
        params.add(Param(type, leaf.value))
        "$col < ?"
      }
      Op.LTE -> {
        params.add(Param(type, leaf.value))
        "$col <= ?"
      }
      Op.IS_NULL -> "$col IS NULL"
      Op.IS_NOT_NULL -> "$col IS NOT NULL"
      Op.IN -> lowerInList(col, leaf.value, type, native, predicateLabel(schema, leaf.field), negated = false)
      Op.NOT_IN -> lowerInList(col, leaf.value, type, native, predicateLabel(schema, leaf.field), negated = true)
      Op.CONTAINS -> {
        // Escape `%`, `_`, and `\` in the caller's value
        // before splicing it into the LIKE pattern, then
        // declare the escape char explicitly. Without this,
        // a caller passing `%` matches almost everything
        // (LIKE wildcard injection) instead of the intended
        // literal-substring semantics.
        params.add(Param(FieldType.STRING, "%${escapeLikePattern(leaf.value as String)}%"))
        "$col LIKE ? ESCAPE '\\'"
      }
      Op.HAS_PREFIX -> {
        params.add(Param(FieldType.STRING, "${escapeLikePattern(leaf.value as String)}%"))
        "$col LIKE ? ESCAPE '\\'"
      }
      Op.HAS_SUFFIX -> {
        params.add(Param(FieldType.STRING, "%${escapeLikePattern(leaf.value as String)}"))
        "$col LIKE ? ESCAPE '\\'"
      }
    }
  }

  /**
   * Escapes `%`, `_` and `\` in [value], so that it matches literally in `LIKE ? ESCAPE '\\'`. The
   * backslash is escaped first, so that the escapes added next are not escaped again.
   */
  private fun escapeLikePattern(value: String): String {
    val sb = StringBuilder(value.length + 8)
    for (ch in value) {
      when (ch) {
        '\\', '%', '_' -> sb.append('\\').append(ch)
        else -> sb.append(ch)
      }
    }
    return sb.toString()
  }

  private fun lowerInList(
    col: String,
    value: Any?,
    type: FieldType?,
    native: ColumnStorage.Native?,
    label: String,
    negated: Boolean,
  ): String {
    val collection = value as Collection<*>
    if (collection.isEmpty()) {
      // Empty IN: matches nothing. Empty NOT IN: matches everything.
      return if (negated) "TRUE" else "FALSE"
    }
    // Check the parameter total before expanding the list, so that a list that is too long is
    // rejected without being copied. The sum can exceed an Int.
    val projected = params.size.toLong() + collection.size.toLong()
    if (projected > POSTGRES_BIND_PARAMETER_LIMIT) {
      throw PostgresBindLimitException(
        "PostgreSQL statement with a $label requires at least " +
          "%,d".format(java.util.Locale.ROOT, projected) +
          " bind parameters (an IN list with " +
          "%,d".format(java.util.Locale.ROOT, collection.size) +
          " values); PostgreSQL supports at most " +
          "%,d".format(java.util.Locale.ROOT, POSTGRES_BIND_PARAMETER_LIMIT) +
          ". Reduce the root result size or split the query. " +
          "Large relationship batches are not yet chunked.",
      )
    }
    val items = collection.toList()
    val placeholders = items.joinToString(", ") { "?" }
    for (item in items) {
      checkVectorDimensions(native, item, label)
      params.add(Param(type, item))
    }
    return if (negated) "$col NOT IN ($placeholders)" else "$col IN ($placeholders)"
  }

  private fun lowerHasEdge(
    edgeName: String,
    inner: Predicate<*>?,
    sourceSchema: EntitySchema,
    sourceAlias: String,
  ): String {
    val edge = sourceSchema.edgeNameToEdgeMetadata[edgeName]
      ?: error("Edge ${sourceSchema.tableName}.$edgeName has no metadata — was the schema registered?")
    val targetSchema = registry[edge.targetTableName]
      ?: error("Edge ${sourceSchema.tableName}.$edgeName points at unregistered ${edge.targetTableName}")

    return when (edge) {
      is EdgeMetadata.Junction -> lowerHasJunctionEdge(edge, inner, targetSchema, sourceAlias)
      is EdgeMetadata.Direct -> lowerHasDirectEdge(edge, inner, targetSchema, sourceAlias)
    }
  }

  /** Join through the junction table. */
  private fun lowerHasJunctionEdge(
    edge: EdgeMetadata.Junction,
    inner: Predicate<*>?,
    targetSchema: EntitySchema,
    sourceAlias: String,
  ): String {
    val jAlias = nextAlias()
    val tAlias = nextAlias()
    val onClause = "$tAlias.${quote(edge.targetColumnName)} = $jAlias.${quote(edge.junctionTargetColumnName)}"
    val whereClause = "$jAlias.${quote(edge.junctionSourceColumnName)} = $sourceAlias.${quote(edge.sourceColumnName)}"
    val innerSql = inner?.let { lower(it, targetSchema, tAlias) }
    val fullWhere = if (innerSql == null) whereClause else "$whereClause AND $innerSql"
    return "EXISTS (SELECT 1 FROM ${quote(edge.junctionTableName)} AS $jAlias" +
      " JOIN ${quote(edge.targetTableName)} AS $tAlias ON $onClause" +
      " WHERE $fullWhere)"
  }

  /** A simple subquery on the target table. */
  private fun lowerHasDirectEdge(
    edge: EdgeMetadata.Direct,
    inner: Predicate<*>?,
    targetSchema: EntitySchema,
    sourceAlias: String,
  ): String {
    val targetAlias = nextAlias()
    val join = "$targetAlias.${quote(edge.targetColumnName)} = $sourceAlias.${quote(edge.sourceColumnName)}"
    val innerSql = inner?.let { lower(it, targetSchema, targetAlias) }
    val where = if (innerSql == null) join else "$join AND $innerSql"
    return "EXISTS (SELECT 1 FROM ${quote(edge.targetTableName)} AS $targetAlias WHERE $where)"
  }

  /**
   * Lower [Predicate.HasM2MEdgeFrom] into an EXISTS subquery that
   * walks the junction backwards: candidate target row's id =
   * junction.targetCol = source.id; the optional source-side
   * filter applies to the source table.
   */
  private fun lowerInverseM2M(
    predicate: Predicate.HasM2MEdgeFrom<*, *>,
    candidateAlias: String,
  ): String {
    val sourceSchema = registry[predicate.sourceTable]
      ?: error("HasM2MEdgeFrom: unregistered source table ${predicate.sourceTable}")
    val edge = sourceSchema.edgeNameToEdgeMetadata[predicate.edgeName]
      ?: error("HasM2MEdgeFrom: edge ${predicate.sourceTable}.${predicate.edgeName} has no metadata")
    if (edge !is EdgeMetadata.Junction) {
      error("HasM2MEdgeFrom: edge ${predicate.sourceTable}.${predicate.edgeName} is not M2M")
    }

    val jAlias = nextAlias()
    val sAlias = nextAlias()
    val joinJunctionToCandidate =
      "$jAlias.${quote(edge.junctionTargetColumnName)} = $candidateAlias.${quote(edge.targetColumnName)}"
    val joinJunctionToSource =
      "$jAlias.${quote(edge.junctionSourceColumnName)} = $sAlias.${quote(edge.sourceColumnName)}"
    val innerSql = predicate.sourceFilter?.let { lower(it, sourceSchema, sAlias) }
    val where = listOfNotNull(joinJunctionToCandidate, joinJunctionToSource, innerSql).joinToString(" AND ")
    return "EXISTS (SELECT 1 FROM ${quote(edge.junctionTableName)} AS $jAlias" +
      " JOIN ${quote(predicate.sourceTable)} AS $sAlias ON $joinJunctionToSource" +
      " WHERE $where)"
  }
}
