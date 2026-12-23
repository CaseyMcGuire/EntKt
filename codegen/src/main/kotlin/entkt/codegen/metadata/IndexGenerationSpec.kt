package entkt.codegen.metadata

import entkt.schema.EntSchema
import entkt.schema.Index

/**
 * What the generators need to generate the helpers of one index: its columns in declared order
 * and whether it is unique.
 */
internal data class IndexGenerationSpec(
    val name: String,
    val columns: List<IndexColumnGenerationSpec>,
    val unique: Boolean,
    val declarationName: String? = null,
) {
    companion object {
        /**
         * Why [index] generates no equality helpers, or null when it does. [columnNameToColumn] holds
         * the columns from [IndexColumnGenerationSpec.allOf], keyed by column name.
         */
        fun findIneligibilityReason(
            index: Index,
            columnNameToColumn: Map<String, IndexColumnGenerationSpec>,
        ): String? {
            if (index.where != null) {
                return "partial indexes do not support equality helpers"
            }
            if (index.using != null || index.opclasses != null || index.with != null) {
                return "native indexes do not support equality helpers"
            }

            val hasIneligibleColumn = index.fields.any { columnName ->
                !columnNameToColumn.getValue(columnName).equalityEligible
            }
            if (hasIneligibleColumn) {
                return "one or more indexed column types do not support equality helpers"
            }

            return null
        }
    }
}

/**
 * The eligible indexes that generate helpers, in a stable order:
 * explicit non-partial, non-native `index(...)` declarations first, then
 * synthesized single-column unique indexes from unique non-PK columns
 * (mirrors [SchemaInspector] / migration synthesis). An explicit index is
 * dropped whole if any column is not [IndexColumnGenerationSpec.equalityEligible];
 * duplicate (columns, unique) shapes are de-duplicated.
 */
internal fun eligibleResolvedIndexes(schema: EntSchema): List<IndexGenerationSpec> {
    val cols = IndexColumnGenerationSpec.allOf(schema).associateBy { column -> column.columnName }
    val result = mutableListOf<IndexGenerationSpec>()
    val seen = mutableSetOf<Pair<List<String>, Boolean>>()

    for (idx in schema.indexes()) {
        if (IndexGenerationSpec.findIneligibilityReason(idx, cols) != null) {
            continue
        }
        val rc = idx.fields.map { cols.getValue(it) }
        val key = rc.map { it.columnName } to idx.unique
        if (seen.add(key)) result.add(IndexGenerationSpec(idx.name, rc, idx.unique, idx.declarationName))
    }

    val table = schema.tableName
    for (col in ColumnDescriptor.allOf(schema)) {
        if (!col.unique || col.primaryKey) continue
        val rc = cols[col.name] ?: continue
        if (!rc.equalityEligible) continue
        val key = listOf(rc.columnName) to true
        if (seen.add(key)) {
            result.add(IndexGenerationSpec("idx_${table}_${col.name}_unique", listOf(rc), true))
        }
    }

    return result
}

/**
 * The chained helper paths a single eligible index generates, one per
 * left prefix, used by the schema printer. Example for
 * `(author_id, created_at)`:
 *
 * ```text
 * indexes.authorId(authorId).query()
 * indexes.authorId(authorId).createdAt(createdAt).query()
 * ```
 */
private fun helperPathsForIndex(index: IndexGenerationSpec): List<String> = buildList {
    for (k in 1..index.columns.size) {
        val chain = index.columns.take(k)
            .joinToString(".") { "${it.propertyName}(${it.valueParameterName})" }
        add("indexes.$chain.query()")
    }
    if (index.declarationName != null) {
        val args = index.columns.joinToString(", ") { "${it.propertyName} = ${it.propertyName}" }
        add("indexes.${index.declarationName}($args).query()")
    }
}

/**
 * Index name → generated helper paths for every eligible index on
 * [schema]. Consumed by [SchemaInspector] so the explain/printer output
 * can advertise the generated access paths.
 */
internal fun indexHelperPathsByName(schema: EntSchema): Map<String, List<String>> =
    eligibleResolvedIndexes(schema).associate { it.name to helperPathsForIndex(it) }
