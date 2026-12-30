package entkt.postgres

import entkt.migrations.TypeMapper
import entkt.runtime.driver.IdStrategy
import entkt.schema.ColumnStorage
import entkt.schema.FieldType

/**
 * Maps [FieldType] values to PostgreSQL SQL type strings. Also
 * canonicalizes introspected type names (e.g. `int4` → `integer`) so
 * the differ can compare types reliably.
 */
class PostgresTypeMapper : TypeMapper {

  companion object {
    /** Postgres NAMEDATALEN - 1. */
    const val MAX_IDENTIFIER_BYTES = 63
    /** underscore + 8 hex chars. */
    const val HASH_SUFFIX_LEN = 9
  }

  override fun sqlTypeFor(
    fieldType: FieldType,
    isPrimaryKey: Boolean,
    idStrategy: IdStrategy,
    storage: ColumnStorage?,
  ): String {
    if (isPrimaryKey) {
      when (idStrategy) {
        IdStrategy.AUTO_INT -> return "serial"
        IdStrategy.AUTO_LONG -> return "bigserial"
        else -> Unit
      }
    }
    return when (fieldType) {
      FieldType.STRING, FieldType.ENUM -> "text"
      FieldType.BOOL -> "boolean"
      FieldType.INT -> "integer"
      FieldType.LONG -> "bigint"
      FieldType.FLOAT -> "real"
      FieldType.DOUBLE -> "double precision"
      FieldType.INSTANT -> "timestamptz"
      FieldType.DATE -> "date"
      FieldType.UUID -> "uuid"
      FieldType.BYTES -> "bytea"
      // Native type: render the column's declared SQL type verbatim,
      // e.g. "vector(1536)" from the pgvector ColumnStorage.
      FieldType.PGVECTOR -> (storage as? ColumnStorage.Native)?.sqlType
        ?: error("PGVECTOR column is missing its ColumnStorage.Native (sqlType)")
      // Typed JSON is stored as jsonb.
      FieldType.JSON -> "jsonb"
    }
  }

  override fun requireIdentifierFits(kind: String, label: String, identifier: String) {
    val bytes = identifier.toByteArray(Charsets.UTF_8).size
    require(bytes <= MAX_IDENTIFIER_BYTES) {
      "$kind name '$label' is $bytes bytes, but PostgreSQL silently truncates identifiers " +
        "longer than $MAX_IDENTIFIER_BYTES bytes (quoted or not). The truncated name would " +
        "permanently desynchronize the migration differ from the database — shorten the name."
    }
  }

  /**
   * Postgres truncates identifiers to NAMEDATALEN - 1 (63 bytes).
   * When truncation is needed, the tail is replaced with a hash of
   * the full name to avoid collisions.
   */
  override fun normalizeIdentifier(name: String): String {
    val bytes = name.toByteArray(Charsets.UTF_8)
    if (bytes.size <= MAX_IDENTIFIER_BYTES) return name
    // Walk backwards to avoid splitting a multibyte UTF-8 character
    var prefixLen = MAX_IDENTIFIER_BYTES - HASH_SUFFIX_LEN
    while (prefixLen > 0 && (bytes[prefixLen].toInt() and 0xC0) == 0x80) prefixLen--
    val prefix = String(bytes, 0, prefixLen, Charsets.UTF_8)
    val hash = name.hashCode().toUInt().toString(16).padStart(8, '0')
    return "${prefix}_$hash"
  }

  override fun canonicalize(rawSqlType: String): String = when (rawSqlType.lowercase()) {
    "int4", "int", "integer" -> "integer"
    "int8", "bigint" -> "bigint"
    "int2", "smallint" -> "smallint"
    "serial", "serial4" -> "serial"
    "bigserial", "serial8" -> "bigserial"
    "float4", "real" -> "real"
    "float8", "double precision" -> "double precision"
    "bool", "boolean" -> "boolean"
    "text", "character varying", "varchar" -> "text"
    // format_type preserves an explicitly-written default precision:
    // "timestamp(6) with time zone" is byte-identical to timestamptz
    // (6 IS the default microsecond precision — Hibernate and
    // friends spell it out), so it must not read as drift. A
    // non-default precision like timestamp(3) stays verbatim: it
    // truncates, which is a real type difference.
    "timestamptz", "timestamp with time zone", "timestamp(6) with time zone" -> "timestamptz"
    "timestamp", "timestamp without time zone", "timestamp(6) without time zone" -> "timestamp"
    "uuid" -> "uuid"
    "bytea" -> "bytea"
    // entkt stores typed JSON as jsonb; treat a plain `json` column as the
    // same JSON-compatible storage so it doesn't read as drift.
    "json", "jsonb" -> "jsonb"
    else -> rawSqlType.lowercase()
  }
}
