package entkt.runtime.driver

import kotlinx.serialization.json.Json

/**
 * Turns the values of typed JSON columns into JSON text and back. A driver has one codec for all
 * of them, and registration fails unless its [id] is the mapper the schema code was generated for.
 *
 * Every method takes the table name, so that an error can name `table.column`. A codec never sees
 * SQL NULL. Each [decode] must return a value that shares nothing mutable with an earlier result.
 */
interface JsonColumnCodec {
  /** Stable codec id, matched against [JsonColumnMetadata.mapperId] at register(). */
  val id: String

  /**
   * Reject a column this codec cannot round-trip, at `register()` time —
   * a clear startup failure instead of a late first-read/write failure.
   * Called only for `FieldType.JSON` columns whose [JsonColumnMetadata.mapperId]
   * already matched [id].
   */
  fun validate(table: String, column: ColumnMetadata)

  /** Encode [value] to JSON text. Failures must name `table.column` and the expected type. */
  fun encode(table: String, column: ColumnMetadata, value: Any): String

  /** Decode JSON [text] to the column's Kotlin value. Failures must name `table.column` and the expected type. */
  fun decode(table: String, column: ColumnMetadata, text: String): Any

  /**
   * Return a detached copy of [value] using this codec's exact mapper
   * configuration. The default encode/decode round trip is correct only when
   * [decode] honors its fresh-result contract. A codec that interns or caches
   * decoded objects must override this method and allocate a detached graph.
   */
  fun copyValue(table: String, column: ColumnMetadata, value: Any): Any =
    decode(table, column, encode(table, column, value))
}
