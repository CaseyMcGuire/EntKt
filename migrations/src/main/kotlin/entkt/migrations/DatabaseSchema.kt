package entkt.migrations

import entkt.runtime.driver.EntitySchema
import entkt.schema.OnDelete
import entkt.schema.OnUpdate

/**
 * Canonical, driver-agnostic representation of a database schema.
 * Two [DatabaseSchema] values can be diffed regardless of whether they
 * came from entity schemas, live DB introspection, or a committed JSON
 * snapshot.
 */
data class DatabaseSchema(
  val tables: Map<String, DatabaseTable>,
) {
  companion object {
    /**
     * Build a [DatabaseSchema] from the runtime [EntitySchema] list
     * using a [TypeMapper] for driver-specific SQL type mapping.
     *
     * Single-column `ColumnMetadata.hasUniqueIndex = true` is normalized into
     * [DatabaseIndex] so all uniqueness constraints live in one place.
     */
    fun fromEntitySchemas(
      schemas: List<EntitySchema>,
      typeMapper: TypeMapper,
    ): DatabaseSchema {
      // Backstop for callers that reach normalization without
      // going through SchemaInspector.validate (the CLI path's
      // structured check) or the workflow entry preflight.
      requireIdentifiersWithinPostgresLimit(schemas)
      // PostgreSQL forbids two constraints with one name on a table.
      for (schema in schemas) {
        val nameClashes = schema.findConstraintNameClashes(typeMapper::normalizeIdentifier)
        require(nameClashes.isEmpty()) { nameClashes.joinToString("\n") }
      }
      val tables = schemas.associate { schema ->
        val columns = schema.columns.map { col ->
          DatabaseColumn(
            name = col.name,
            sqlType = typeMapper.sqlTypeFor(col.fieldType, col.isPrimaryKey, schema.idStrategy, col.storage),
            nullable = col.isNullable,
            primaryKey = col.isPrimaryKey,
            default = typeMapper.formatDefault(col.fieldType, col.defaultValue),
            requiredExtension = (col.storage as? entkt.schema.ColumnStorage.Native)?.requiredExtension,
          )
        }

        // Merge single-column unique constraints into the index list
        val columnUniqueIndexes = schema.columns
          .filter { it.hasUniqueIndex && !it.isPrimaryKey }
          .map { col ->
            DatabaseIndex(
              columns = listOf(col.name),
              unique = true,
              name = null,
            )
          }

        val compositeIndexes = schema.indexes.map { idx ->
          DatabaseIndex(
            columns = idx.columnNames,
            unique = idx.isUnique,
            name = typeMapper.normalizeIdentifier(idx.name),
            where = idx.whereClause,
            using = idx.accessMethod,
            opclasses = idx.operatorClasses,
            with = idx.storageParameterNameToValue,
          )
        }

        val foreignKeys = schema.columns
          .filter { it.foreignKey != null }
          .map { col ->
            val constraintName = col.foreignKey!!.resolveConstraintName(schema.tableName, col.name)
            DatabaseForeignKey(
              columns = listOf(col.name),
              targetTable = col.foreignKey!!.targetTableName,
              targetColumns = listOf(col.foreignKey!!.targetColumnName),
              onDelete = resolveDslOnDelete(col.foreignKey!!.onDelete, col.isNullable),
              constraintName = typeMapper.normalizeIdentifier(constraintName),
              onUpdate = resolveDslOnUpdate(col.foreignKey!!.onUpdate, col.isNullable),
            )
          }

        val requiredOneForeignKeys = schema.requiredOneConstraints.map { constraint ->
          DatabaseForeignKey(
            columns = listOf(schema.idColumnName),
            targetTable = constraint.targetTableName,
            targetColumns = listOf(constraint.targetColumnName),
            onDelete = ForeignKeyAction.NO_ACTION,
            constraintName = typeMapper.normalizeIdentifier(constraint.constraintName(schema.tableName)),
            deferrable = true,
            initiallyDeferred = true,
          )
        }

        schema.tableName to DatabaseTable(
          name = schema.tableName,
          columns = columns,
          indexes = columnUniqueIndexes + compositeIndexes,
          foreignKeys = foreignKeys + requiredOneForeignKeys,
        )
      }
      return DatabaseSchema(tables)
    }

  }
}

/** PostgreSQL NAMEDATALEN - 1: identifiers beyond this are silently truncated. */
data class DatabaseForeignKey(
  /**
   * Referencing columns in constraint order. Every FK entkt itself
   * declares is single-column; introspection reports composite FKs
   * faithfully so the differ flags them instead of exploding them
   * into invented single-column pairings.
   */
  val columns: List<String>,
  val targetTable: String,
  /** Referenced columns, ordinally paired with [columns]. */
  val targetColumns: List<String>,
  /**
   * The resolved ON DELETE action. Always exact: entity-derived FKs
   * resolve the DSL default (SET_NULL for nullable columns, NO_ACTION
   * for required ones) at construction in [DatabaseSchema.fromEntitySchemas];
   * introspected FKs carry the catalog code verbatim. One
   * representation means no contradictory declared-vs-exact state
   * and no inference at comparison time.
   */
  val onDelete: ForeignKeyAction,
  /**
   * The constraint's name: the actual one for an introspected key, the
   * declared or derived one for a key built from entity schemas. A
   * desired key with a name is satisfied only by a live key carrying
   * it, so the name must fit PostgreSQL's 63 bytes as written. Null
   * names no requirement and renders as `fk_<table>_<columns>`.
   */
  val constraintName: String? = null,
  /** The resolved ON UPDATE action. NO_ACTION unless the schema declares another. */
  val onUpdate: ForeignKeyAction = ForeignKeyAction.NO_ACTION,
  val matchType: ForeignKeyMatchType = ForeignKeyMatchType.SIMPLE,
  val deferrable: Boolean = false,
  val initiallyDeferred: Boolean = false,
  /** False for `NOT VALID` constraints — existing rows were never checked. */
  val validated: Boolean = true,
) {
  init {
    require(columns.isNotEmpty()) { "foreign key must reference at least one column" }
    require(columns.size == targetColumns.size) {
      "foreign key columns ($columns) and target columns ($targetColumns) must pair ordinally"
    }
    if (constraintName != null) {
      requireIdentifierFits("foreign key", constraintName)
    }
  }
}

private const val MAX_IDENTIFIER_BYTES = 63

/**
 * Reject table or column names PostgreSQL would silently truncate.
 * A truncated name never introspects back under its declared form,
 * which wedges the migration differ permanently — so migration entry
 * points call this *before* any database work (the CLI path already
 * rejects through `SchemaInspector.validate`; this covers programmatic
 * `FlywayMigrationWorkflow` callers), and [DatabaseSchema.fromEntitySchemas]
 * applies it again as a backstop. Index and FK-constraint names are
 * exempt: the renderers hash-truncate those to fit.
 */
fun requireIdentifiersWithinPostgresLimit(schemas: List<EntitySchema>) {
  for (schema in schemas) {
    requireIdentifierFits("table", schema.tableName)
    for (col in schema.columns) {
      requireIdentifierFits("column", "${schema.tableName}.${col.name}", col.name)
    }
  }
}

private fun requireIdentifierFits(kind: String, label: String, identifier: String = label) {
  val bytes = identifier.toByteArray(Charsets.UTF_8).size
  require(bytes <= MAX_IDENTIFIER_BYTES) {
    "$kind name '$label' is $bytes bytes, but PostgreSQL silently truncates identifiers " +
      "longer than $MAX_IDENTIFIER_BYTES bytes (quoted or not). The truncated name would " +
      "permanently desynchronize the migration differ from the database — shorten the name."
  }
}

/**
 * Resolve a DSL [OnDelete] (or its absence) into the exact [ForeignKeyAction]
 * the rendered constraint will carry: an undeclared action defaults to
 * SET NULL on nullable columns and NO ACTION on required ones, matching
 * what the DDL renderers emit. SET NULL on a NOT NULL column is
 * rejected here — normalization is where column nullability is last in
 * scope, so the renderer never needs to re-derive it.
 */
internal fun resolveDslOnDelete(onDelete: OnDelete?, columnNullable: Boolean): ForeignKeyAction = when (onDelete) {
  OnDelete.CASCADE -> ForeignKeyAction.CASCADE
  OnDelete.SET_NULL -> {
    require(columnNullable) { "ON DELETE SET NULL is invalid on a NOT NULL column" }
    ForeignKeyAction.SET_NULL
  }
  OnDelete.RESTRICT -> ForeignKeyAction.RESTRICT
  OnDelete.NO_ACTION -> ForeignKeyAction.NO_ACTION
  null -> if (columnNullable) ForeignKeyAction.SET_NULL else ForeignKeyAction.NO_ACTION
}

/**
 * Resolve a DSL [OnUpdate] (or its absence) into the exact [ForeignKeyAction]
 * the rendered constraint will carry: an undeclared action is NO
 * ACTION. SET NULL on a NOT NULL column is rejected here, as in
 * [resolveDslOnDelete].
 */
internal fun resolveDslOnUpdate(onUpdate: OnUpdate?, columnNullable: Boolean): ForeignKeyAction = when (onUpdate) {
  OnUpdate.CASCADE -> ForeignKeyAction.CASCADE
  OnUpdate.SET_NULL -> {
    require(columnNullable) { "ON UPDATE SET NULL is invalid on a NOT NULL column" }
    ForeignKeyAction.SET_NULL
  }
  OnUpdate.RESTRICT -> ForeignKeyAction.RESTRICT
  OnUpdate.NO_ACTION -> ForeignKeyAction.NO_ACTION
  null -> ForeignKeyAction.NO_ACTION
}
