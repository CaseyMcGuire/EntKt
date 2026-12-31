package entkt.runtime.driver

import entkt.schema.ColumnStorage
import entkt.schema.ColumnUniqueIndex
import entkt.schema.FieldType

/**
 * One column on a registered entity. Drivers that need to materialize
 * a table (Postgres, SQLite, etc.) read [fieldType] and [isNullable] to pick
 * the right SQL type and constraints.
 */
data class ColumnMetadata(
  /** snake_case column name as it appears in `DatabaseDriver` row maps. */
  val name: String,
  /** Logical type, mapped to a SQL type by each driver. */
  val fieldType: FieldType,
  val isNullable: Boolean,
  val isPrimaryKey: Boolean = false,
  /**
   * The unique index the schema declares on this column alone, with `.uniqueIndex()`, or null when
   * it declares none. The primary key's own index does not count.
   */
  val uniqueIndex: ColumnUniqueIndex? = null,
  val foreignKey: ForeignKeyRef? = null,
  /** Documentation comment from the schema DSL, if any. */
  val comment: String? = null,
  /**
   * True when the schema field was marked `.sensitive()`. A framework-wide
   * display contract: surfaces that render values (generated `toString()`,
   * the ent explorer) must redact this column by default. Storage behavior is
   * unaffected.
   */
  val isSensitive: Boolean = false,
  /**
   * The default the schema declares with `.default(...)` or `.defaultNow()`, as the Kotlin value, or
   * null. `defaultNow()` is the string `"now"`. Drivers never apply it: generated creates do. The
   * migration path writes the column's `DEFAULT` clause from it.
   */
  val defaultValue: Any? = null,
  /**
   * Native storage metadata (Postgres `pgvector`, etc.) when this column is
   * more than a plain [fieldType] → SQL-type mapping. Null for ordinary columns.
   * Drivers dispatch bind/decode on `ColumnStorage.Native.codec`; migrations
   * render its `sqlType` and required extension.
   */
  val storage: ColumnStorage? = null,
  /**
   * Serialization metadata for a `FieldType.JSON` column. Null for non-JSON
   * columns; required for JSON columns at
   * registration. The driver encodes/decodes the field through its
   * configured [JsonColumnCodec], which reads this metadata.
   */
  val jsonMetadata: JsonColumnMetadata? = null,
) {
  companion object {
    /** Display text for a value whose column is marked [ColumnMetadata.isSensitive]. */
    const val REDACTED_VALUE = "<redacted by EntKt>"
  }
}
