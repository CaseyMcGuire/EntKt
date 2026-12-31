package entkt.runtime.driver

import kotlinx.serialization.json.Json

/**
 * Converts one typed JSON column's values to/from JSON text. Drivers hold
 * exactly one codec and route every `FieldType.JSON` column through it;
 * which mapper a column's generated code targets is recorded in
 * [JsonColumnMetadata.mapperId] and cross-checked against [id] at `register()`.
 *
 * Every method takes the table name because [ColumnMetadata] doesn't carry
 * it — codec errors must name `table.column`, matching the driver's own
 * error contract. Implementations own their mapper's configuration
 * (`Json` / `ObjectMapper`) and its round-trip semantics (absent-vs-null,
 * Kotlin default parameters); entkt just stores the text.
 *
 * SQL NULL never reaches a codec — the driver binds/returns null before
 * encode/decode is called — so [encode]/[decode] deal in non-null values.
 * Every [decode] call must return a value that shares no mutable state with a
 * prior decode result or codec-held cache. [copyValue] additionally makes that
 * detachment requirement explicit for lifecycle-rule snapshots.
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
