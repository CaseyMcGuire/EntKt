package entkt.migrations

import entkt.runtime.driver.IdStrategy
import entkt.schema.ColumnStorage
import entkt.schema.FieldType

/**
 * One database's rules for turning a schema into SQL: which SQL type a field gets, how a name is
 * stored, and how a default value is written.
 */
interface DatabaseDialect {
  /** The SQL type of a field. [storage] carries a native type, such as pgvector's `vector(1536)`. */
  fun sqlTypeFor(
    fieldType: FieldType,
    isPrimaryKey: Boolean,
    idStrategy: IdStrategy,
    storage: ColumnStorage? = null,
  ): String

  /** The one spelling of a type name the database reports: `int4` becomes `integer`. */
  fun canonicalize(rawSqlType: String): String

  /** The name as the database stores it, shortened when it is too long. Default: unchanged. */
  fun normalizeIdentifier(name: String): String = name

  /**
   * Rejects a table or column name the database cannot keep as written. [kind] and [label] are how
   * the error names [identifier]. Default: every name fits.
   */
  fun requireIdentifierFits(kind: String, label: String, identifier: String = label) {}

  /** The SQL `DEFAULT` expression for a declared default [value], or null. Default: PostgreSQL's form. */
  fun formatDefault(fieldType: FieldType, value: Any?): String? = formatSqlDefault(fieldType, value)
}
