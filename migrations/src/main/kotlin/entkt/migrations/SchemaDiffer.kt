package entkt.migrations

import entkt.schema.OnDelete

/**
 * Compares two [DatabaseSchema] values and returns a [DiffResult]: the operations that only add,
 * which can be applied automatically, and the ones that remove or change, which need a person.
 *
 * A table only in the desired schema is created; a table only in the current one is a manual
 * drop. For a table in both, the columns, indexes and foreign keys are compared. The automatic
 * operations are then put in dependency order; see [sortOps].
 */
class SchemaDiffer {
  private val columnDefaultNormalizer = ColumnDefaultNormalizer()

  /** The operations that bring one table, or one part of it, from its current shape to the desired one. */
  private data class TableDiff(
    val autoOps: List<MigrationOp>,
    val manualOps: List<MigrationOp>,
  )

  fun diff(desired: DatabaseSchema, current: DatabaseSchema): DiffResult {
    val autoOps = mutableListOf<MigrationOp>()
    val manualOps = mutableListOf<MigrationOp>()

    val desiredTables = desired.tables
    val currentTables = current.tables

    // New tables
    for ((name, table) in desiredTables) {
      if (name !in currentTables) {
        // CreateTable has the columns and the primary key only; indexes and foreign keys are separate
        // operations. Two declarations of the same index, such as `.uniqueIndex()` and an explicit
        // unique index on the same column, create one index: the last declared, which is also the one
        // [diffIndexes] keeps.
        autoOps.add(MigrationOp.CreateTable(table))
        for (idx in table.indexes.associateBy { indexKey(table, it) }.values) {
          autoOps.add(MigrationOp.AddIndex(name, idx))
        }
        for (fk in table.foreignKeys) {
          autoOps.add(MigrationOp.AddForeignKey(name, fk))
        }
      }
    }

    // Dropped tables
    for (name in currentTables.keys) {
      if (name !in desiredTables) {
        manualOps.add(MigrationOp.DropTable(name))
      }
    }

    // Shared tables — diff columns, indexes, FKs
    for ((name, desiredTable) in desiredTables) {
      val currentTable = currentTables[name] ?: continue
      val tableDiff = diffTable(name, desiredTable, currentTable)
      autoOps.addAll(tableDiff.autoOps)
      manualOps.addAll(tableDiff.manualOps)
    }

    // Ensure any extension a new table/column needs is created first. Tied
    // to CreateTable/AddColumn so an unchanged schema emits nothing.
    val neededExtensions = (autoOps + manualOps).flatMap { op ->
      when (op) {
        is MigrationOp.CreateTable -> op.table.columns.mapNotNull { it.requiredExtension }
        is MigrationOp.AddColumn -> listOfNotNull(op.column.requiredExtension)
        else -> emptyList()
      }
    }.distinct()
    for (ext in neededExtensions) autoOps.add(MigrationOp.CreateExtension(ext))

    // Sort auto ops in dependency order
    val sorted = sortOps(autoOps)

    return DiffResult(ops = sorted, manual = manualOps)
  }

  /**
   * What makes two indexes the same: the columns, uniqueness, the normalized predicate, and the
   * access method, operator classes and storage parameters. A change of any of them is a drop and
   * a create. The name is not part of it.
   */
  private data class IndexKey(
    val columns: List<String>,
    val unique: Boolean,
    val where: String?,
    val using: String?,
    val opclasses: List<String>?,
    val with: Map<String, String>?,
    /**
     * An INVALID live index (failed concurrent build) keys apart
     * from every declaration: the planner ignores it and a unique
     * one enforces nothing, so it must surface as drift — a manual
     * drop plus a fresh create — never as a match.
     */
    val valid: Boolean,
    /**
     * `UNIQUE NULLS NOT DISTINCT` keys apart from ordinary
     * uniqueness: it permits only one NULL per key, so a live index
     * carrying it must never satisfy a plain unique declaration.
     */
    val nullsNotDistinct: Boolean,
  )

  private fun indexKey(idx: DatabaseIndex, columnTypes: Map<String, String>): IndexKey =
    IndexKey(
      idx.columns, idx.unique, IndexPredicateNormalizer(columnTypes).normalize(idx.where),
      idx.using, idx.opclasses, idx.with, idx.valid, idx.nullsNotDistinct,
    )

  private fun indexKey(table: DatabaseTable, idx: DatabaseIndex): IndexKey =
    indexKey(idx, table.columns.associate { it.name.lowercase() to it.sqlType })

  /**
   * Why an index whose rendered definition looks identical to a kept
   * or re-added one is being dropped anyway — surfaced through
   * [MigrationOp.DropIndex.reason] so the manual-op checklist doesn't
   * read as differ confusion.
   */
  private fun dropReason(idx: DatabaseIndex): String? = when {
    !idx.valid ->
      "index is INVALID (failed CREATE INDEX CONCURRENTLY leftover); " +
        "the planner ignores it and a unique one enforces nothing"
    idx.nullsNotDistinct ->
      "enforces UNIQUE NULLS NOT DISTINCT (only one NULL per key) " +
        "where the declaration expects ordinary uniqueness"
    !idx.include.isNullOrEmpty() ->
      "carries INCLUDE (${idx.include.joinToString(", ")}) beyond the declaration"
    else -> null
  }

  private fun diffTable(table: String, desired: DatabaseTable, current: DatabaseTable): TableDiff {
    val columnDiff = diffColumns(table, desired, current)
    val indexDiff = diffIndexes(table, desired, current)
    val foreignKeyDiff = diffForeignKeys(table, desired, current)

    return TableDiff(
      autoOps = columnDiff.autoOps + indexDiff.autoOps + foreignKeyDiff.autoOps,
      manualOps = columnDiff.manualOps + indexDiff.manualOps + foreignKeyDiff.manualOps,
    )
  }

  private fun diffColumns(table: String, desired: DatabaseTable, current: DatabaseTable): TableDiff {
    val autoOps = mutableListOf<MigrationOp>()
    val manualOps = mutableListOf<MigrationOp>()
    val currentCols = current.columns.associateBy { it.name }
    val desiredCols = desired.columns.associateBy { it.name }

    // New columns
    for ((name, col) in desiredCols) {
      if (name !in currentCols) {
        when {
          // PK changes can't be done with a simple ADD COLUMN
          col.primaryKey -> manualOps.add(MigrationOp.AddColumn(table, col))
          col.nullable -> autoOps.add(MigrationOp.AddColumn(table, col))
          // A non-null column with a default is safe to add: the
          // DEFAULT backfills existing rows in the same statement.
          col.default != null -> autoOps.add(MigrationOp.AddColumn(table, col))
          // Non-null column without a default requires a backfill.
          else -> manualOps.add(MigrationOp.AddColumn(table, col))
        }
      }
    }

    // Dropped columns
    for (name in currentCols.keys) {
      if (name !in desiredCols) {
        manualOps.add(MigrationOp.DropColumn(table, name))
      }
    }

    // Changed columns
    for ((name, desiredCol) in desiredCols) {
      val currentCol = currentCols[name] ?: continue

      if (desiredCol.sqlType != currentCol.sqlType) {
        manualOps.add(
          MigrationOp.AlterColumnType(table, name, currentCol.sqlType, desiredCol.sqlType),
        )
      }

      if (desiredCol.nullable != currentCol.nullable) {
        if (desiredCol.nullable) {
          manualOps.add(MigrationOp.DropColumnNotNull(table, name))
        } else {
          manualOps.add(MigrationOp.SetColumnNotNull(table, name))
        }
      }

      if (desiredCol.primaryKey != currentCol.primaryKey) {
        manualOps.add(MigrationOp.AlterPrimaryKey(table, name, added = desiredCol.primaryKey))
      }

      // A live GENERATED ALWAYS AS (...) STORED column can never
      // back a declared field — PostgreSQL rejects any write that
      // supplies its value. Entity-derived columns are never
      // generated, so the only possible mismatch is dropping the
      // live expression.
      if (currentCol.generatedAs != null && desiredCol.generatedAs == null) {
        manualOps.add(
          MigrationOp.DropColumnExpression(table, name, currentCol.generatedAs),
        )
      }

      // Column default changes are safe metadata-only ALTERs.
      val desiredDefault = columnDefaultNormalizer.normalize(desiredCol.default)
      val currentDefault = columnDefaultNormalizer.normalize(currentCol.default)
      if (desiredDefault != currentDefault) {
        if (desiredCol.default == null) {
          autoOps.add(MigrationOp.DropColumnDefault(table, name))
        } else {
          autoOps.add(MigrationOp.SetColumnDefault(table, name, desiredCol.default))
        }
      }
    }

    return TableDiff(autoOps, manualOps)
  }

  private fun diffIndexes(table: String, desired: DatabaseTable, current: DatabaseTable): TableDiff {
    val autoOps = mutableListOf<MigrationOp>()
    val manualOps = mutableListOf<MigrationOp>()

    // Predicate normalization is type-aware: whether a textual cast
    // is a deparser decoration or a semantic change (citext) depends
    // on the column's declared type. One shared map keeps both
    // sides' keys comparable; where the sides disagree on a type,
    // desired wins here and the disagreement itself is already
    // flagged by diffColumns.
    val columnTypes = buildMap {
      for (c in current.columns) put(c.name.lowercase(), c.sqlType)
      for (c in desired.columns) put(c.name.lowercase(), c.sqlType)
    }

    // The current side is grouped, not keyed: PostgreSQL allows several identical indexes under
    // different names, and each must be seen. The desired side keeps one per key, since two
    // declarations of the same index need one index.
    val currentByKey = current.indexes.groupBy { indexKey(it, columnTypes) }
    val desiredByKey = desired.indexes.associateBy { indexKey(it, columnTypes) }

    // A column added to an existing table with a constant default has that value in every existing
    // row. A new unique index that includes it then depends on the other columns alone being unique,
    // which nothing guarantees, so it can fail to build on real data. Such an index is manual.
    //
    // The exception is an index that also includes a new nullable column without a default: that
    // column is NULL in every existing row, and NULLs count as distinct. A unique index over existing
    // columns only stays automatic.
    val currentColumnNames = current.columns.mapTo(mutableSetOf()) { it.name }
    val newColumns = desired.columns.filter { it.name !in currentColumnNames }
    val newDefaultedColumns = newColumns.filter { it.default != null }.mapTo(mutableSetOf()) { it.name }
    val newNullableNoDefaultColumns =
      newColumns.filter { it.nullable && it.default == null }.mapTo(mutableSetOf()) { it.name }
    fun isUnsafeNewUniqueIndex(idx: DatabaseIndex): Boolean =
      idx.unique &&
        idx.columns.any { it in newDefaultedColumns } &&
        idx.columns.none { it in newNullableNoDefaultColumns }

    // New indexes
    for ((key, idx) in desiredByKey) {
      val group = currentByKey[key].orEmpty()
      if (group.isEmpty()) {
        if (isUnsafeNewUniqueIndex(idx)) {
          manualOps.add(MigrationOp.AddIndex(table, idx))
        } else {
          autoOps.add(MigrationOp.AddIndex(table, idx))
        }
        continue
      }
      val named = if (idx.name != null) group.find { it.name == idx.name } else null
      if (idx.name != null && named == null) {
        // Desired has an explicit name that none of the live
        // definitions carry — manual drop of every live twin +
        // auto add under the declared name. Dropping the whole
        // group is what keeps the CREATE collision-free.
        for (currentIdx in group) {
          manualOps.add(
            MigrationOp.DropIndex(
              table, key.columns, key.unique, currentIdx.name, currentIdx.where,
              reason = dropReason(currentIdx),
            ),
          )
        }
        autoOps.add(MigrationOp.AddIndex(table, idx))
      } else {
        // One live index satisfies the declaration; any twins on
        // the same definition are undeclared duplicates. Survivor
        // choice is by name (introspection order is unspecified):
        // the declared name when there is one, else the first by
        // name for determinism.
        val keep = named ?: group.minByOrNull { it.name ?: "" }!!
        for (currentIdx in group) {
          if (currentIdx !== keep) {
            manualOps.add(
              MigrationOp.DropIndex(
                table, key.columns, key.unique, currentIdx.name, currentIdx.where,
                reason = dropReason(currentIdx),
              ),
            )
          }
        }
      }
    }

    // Dropped indexes
    for ((key, group) in currentByKey) {
      if (key !in desiredByKey) {
        for (currentIdx in group) {
          manualOps.add(
            MigrationOp.DropIndex(
              table, key.columns, key.unique, currentIdx.name, currentIdx.where,
              reason = dropReason(currentIdx),
            ),
          )
        }
      }
    }

    return TableDiff(autoOps, manualOps)
  }

  private fun diffForeignKeys(table: String, desired: DatabaseTable, current: DatabaseTable): TableDiff {
    val autoOps = mutableListOf<MigrationOp>()
    val manualOps = mutableListOf<MigrationOp>()

    // Foreign keys are matched by their full column lists, so a composite key never matches a
    // single-column key that shares its first column. The current side is grouped, not keyed:
    // PostgreSQL allows several constraints on the same columns, and each must be seen.
    data class FkKey(val columns: List<String>, val targetTable: String, val targetColumns: List<String>)

    val currentByKey = current.foreignKeys.groupBy { FkKey(it.columns, it.targetTable, it.targetColumns) }
    val desiredByKey = desired.foreignKeys.associateBy { FkKey(it.columns, it.targetTable, it.targetColumns) }

    for ((key, fk) in desiredByKey) {
      val currentFks = currentByKey[key].orEmpty()
      if (currentFks.isEmpty()) {
        autoOps.add(MigrationOp.AddForeignKey(table, fk))
        continue
      }
      val matched = currentFks.firstOrNull { fkSemanticsMatch(fk, it) && carriesDesiredName(fk, it) }
      if (matched == null) {
        // Constraint semantics or its name changed — drop every
        // constraint on these endpoints (manual) and add the new
        // one (auto).
        for (currentFk in currentFks) {
          manualOps.add(MigrationOp.DropForeignKey(table, currentFk.columns, currentFk.constraintName))
        }
        autoOps.add(MigrationOp.AddForeignKey(table, fk))
      } else {
        // One constraint matches the declaration; any others on
        // the same endpoints enforce rules nobody declared.
        for (currentFk in currentFks) {
          if (currentFk !== matched) {
            manualOps.add(MigrationOp.DropForeignKey(table, currentFk.columns, currentFk.constraintName))
          }
        }
      }
    }

    for ((key, fks) in currentByKey) {
      if (key !in desiredByKey) {
        for (fk in fks) {
          manualOps.add(MigrationOp.DropForeignKey(table, fk.columns, fk.constraintName))
        }
      }
    }

    return TableDiff(autoOps, manualOps)
  }

  /**
   * Whether the desired and current FK agree on every semantic
   * attribute beyond their (already matched) endpoints. Everything
   * the catalog reports — both actions, MATCH type, deferrability,
   * and `NOT VALID` — must equal what entkt would create. A twin
   * that differs in one of them enforces rules nobody declared.
   */
  private fun fkSemanticsMatch(desired: DatabaseForeignKey, current: DatabaseForeignKey): Boolean =
    desired.onDelete == current.onDelete &&
      desired.onUpdate == current.onUpdate &&
      desired.matchType == current.matchType &&
      desired.deferrable == current.deferrable &&
      desired.initiallyDeferred == current.initiallyDeferred &&
      desired.validated == current.validated

  /** A desired key that names its constraint is satisfied only by a live key with that name. */
  private fun carriesDesiredName(desired: DatabaseForeignKey, current: DatabaseForeignKey): Boolean {
    val desiredName = desired.constraintName ?: return true
    return desiredName == current.constraintName
  }

  /**
   * Sort ops in dependency order:
   * 0. CreateExtension (the type a new column uses must exist first)
   * 1. CreateTable (to satisfy FK targets)
   * 2. AddColumn
   * 3. AddIndex (FK targets may require a unique index)
   * 4. AddForeignKey
   */
  private fun sortOps(ops: List<MigrationOp>): List<MigrationOp> {
    fun priority(op: MigrationOp): Int = when (op) {
      is MigrationOp.CreateExtension -> -1
      is MigrationOp.CreateTable -> 0
      is MigrationOp.AddColumn -> 1
      is MigrationOp.AddIndex -> 2
      is MigrationOp.AddForeignKey -> 3
      else -> 4
    }
    return ops.sortedBy { priority(it) }
  }
}
