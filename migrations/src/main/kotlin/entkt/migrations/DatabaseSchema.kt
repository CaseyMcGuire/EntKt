package entkt.migrations

import entkt.runtime.driver.EntitySchema
import entkt.schema.OnDelete
import entkt.schema.OnUpdate

/**
 * A database's tables in SQL terms. One is built from entity schemas and one is read from a live
 * database, and [SchemaDiffer] compares the two.
 */
data class DatabaseSchema(
  val tables: Map<String, DatabaseTable>,
) {
  companion object {
    /** The longest identifier PostgreSQL keeps, in bytes. */
    private const val MAX_IDENTIFIER_BYTES = 63

    /**
     * The tables that [schemas] declare, with SQL types from [typeMapper]. A column marked unique
     * becomes a [DatabaseIndex], so every uniqueness constraint is an index.
     */
    fun fromEntitySchemas(
      schemas: List<EntitySchema>,
      typeMapper: TypeMapper,
    ): DatabaseSchema {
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

    /**
     * Rejects a table or column name longer than PostgreSQL keeps. A truncated name never reads back
     * under its declared form, so the differ would report it as a difference forever. Index and
     * foreign key names are shortened by the renderers and are not checked here.
     */
    fun requireIdentifiersWithinPostgresLimit(schemas: List<EntitySchema>) {
      for (schema in schemas) {
        requireIdentifierFits("table", schema.tableName)
        for (col in schema.columns) {
          requireIdentifierFits("column", "${schema.tableName}.${col.name}", col.name)
        }
      }
    }

    /** Rejects [identifier] when it is longer than PostgreSQL keeps. [label] is how the error names it. */
    internal fun requireIdentifierFits(kind: String, label: String, identifier: String = label) {
      val bytes = identifier.toByteArray(Charsets.UTF_8).size
      require(bytes <= MAX_IDENTIFIER_BYTES) {
        "$kind name '$label' is $bytes bytes, but PostgreSQL silently truncates identifiers " +
          "longer than $MAX_IDENTIFIER_BYTES bytes (quoted or not). The truncated name would " +
          "permanently desynchronize the migration differ from the database — shorten the name."
      }
    }

    /**
     * The action a foreign key gets for a declared [onDelete]: undeclared means SET NULL on a nullable
     * column and NO ACTION on a required one. SET NULL on a required column is rejected.
     */
    private fun resolveDslOnDelete(onDelete: OnDelete?, columnNullable: Boolean): ForeignKeyAction = when (onDelete) {
      OnDelete.CASCADE -> ForeignKeyAction.CASCADE
      OnDelete.SET_NULL -> {
        require(columnNullable) { "ON DELETE SET NULL is invalid on a NOT NULL column" }
        ForeignKeyAction.SET_NULL
      }
      OnDelete.RESTRICT -> ForeignKeyAction.RESTRICT
      OnDelete.NO_ACTION -> ForeignKeyAction.NO_ACTION
      null -> if (columnNullable) ForeignKeyAction.SET_NULL else ForeignKeyAction.NO_ACTION
    }

    /** The action a foreign key gets for a declared [onUpdate]: undeclared means NO ACTION. */
    private fun resolveDslOnUpdate(onUpdate: OnUpdate?, columnNullable: Boolean): ForeignKeyAction = when (onUpdate) {
      OnUpdate.CASCADE -> ForeignKeyAction.CASCADE
      OnUpdate.SET_NULL -> {
        require(columnNullable) { "ON UPDATE SET NULL is invalid on a NOT NULL column" }
        ForeignKeyAction.SET_NULL
      }
      OnUpdate.RESTRICT -> ForeignKeyAction.RESTRICT
      OnUpdate.NO_ACTION -> ForeignKeyAction.NO_ACTION
      null -> ForeignKeyAction.NO_ACTION
    }
  }
}
