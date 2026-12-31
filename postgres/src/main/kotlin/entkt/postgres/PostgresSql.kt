package entkt.postgres

import entkt.query.Predicate
import entkt.runtime.driver.EntitySchema
import entkt.schema.ColumnStorage
import entkt.schema.FieldType

/**
 * Wrap an identifier in PG's `"..."` quoting and escape embedded
 * quotes defensively. Most identifiers originate in generated
 * schema metadata, but callers can still construct raw predicates
 * and order fields by hand.
 */
internal fun quote(identifier: String): String =
  "\"${identifier.replace("\"", "\"\"")}\""

/**
 * The most parameters one PostgreSQL statement can bind. [PredicateSqlBuilder.lowerInList] checks
 * an `IN` list against it before expanding the list, [PostgresOperations] checks finished
 * statements, and bulk deletes by id split their statements to stay under it.
 */
internal const val POSTGRES_BIND_PARAMETER_LIMIT = 65_535

/**
 * The [entkt.runtime.driver.DatabaseDriver.requireBindCapacity] contract for
 * both PostgreSQL facades: reject a read whose conservative minimum
 * bind count already exceeds the protocol limit, before the runtime
 * takes any defensive snapshot of the operands.
 */
internal fun requirePostgresBindCapacity(minimumParameters: Long, table: String) {
  if (minimumParameters > POSTGRES_BIND_PARAMETER_LIMIT) {
    throw PostgresBindLimitException(
      "PostgreSQL query on \"$table\" requires at least " +
        "%,d".format(java.util.Locale.ROOT, minimumParameters) +
        " bind parameters; PostgreSQL supports at most " +
        "%,d".format(java.util.Locale.ROOT, POSTGRES_BIND_PARAMETER_LIMIT.toLong()) +
        ". Reduce the root result size or split the query. " +
        "Large relationship batches are not yet chunked.",
    )
  }
}

/**
 * The predicates of a driver call combined with AND into one, or null for an empty list. The cast
 * is safe because the driver reads a predicate's structure and never its entity type.
 */
@Suppress("UNCHECKED_CAST")
internal fun List<Predicate<*>>.andTogether(): Predicate<*>? =
  reduceOrNull { left, right ->
    Predicate.And(left as Predicate<Any>, right as Predicate<Any>)
  }

/** [FieldType] of the named column, or null when it isn't on the schema. */
internal fun EntitySchema.columnType(name: String): FieldType? =
  columns.firstOrNull { it.name == name }?.fieldType

/** Native storage of the named column (e.g. pgvector), or null. */
internal fun EntitySchema.nativeStorage(name: String): ColumnStorage.Native? =
  columns.firstOrNull { it.name == name }?.storage as? ColumnStorage.Native

/** [FieldType] of the primary-key column. */
internal val EntitySchema.idType: FieldType?
  get() = columns.firstOrNull { it.name == idColumnName }?.fieldType

/** Reject a [entkt.postgres.vector.PgVector] whose dimension doesn't match a native vector column. */
internal fun checkVectorDimensions(native: ColumnStorage.Native?, value: Any?, label: String) {
  if (native != null && native.codec == "postgres.vector" && value is entkt.postgres.vector.PgVector) {
    require(value.dimensions == native.dimensions) {
      "$label expects a ${native.dimensions}-dimensional vector, got ${value.dimensions}"
    }
  }
}
