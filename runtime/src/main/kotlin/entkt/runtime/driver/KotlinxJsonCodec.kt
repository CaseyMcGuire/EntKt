package entkt.runtime.driver

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

/**
 * The default codec: kotlinx.serialization through the column's
 * statically-emitted [JsonColumnMetadata.kotlinxSerializer] and this codec's
 * configured [json] instance. Generated code references the serializer
 * expressions directly, so a type without kotlinx serialization support
 * fails at consumer compile time — the compile-time-safety contract that
 * makes kotlinx the zero-config default.
 */
class KotlinxJsonCodec(
  private val json: Json = Json.Default,
) : JsonColumnCodec {

  override val id: String = JsonMapperIds.KOTLINX

  override fun validate(table: String, column: ColumnMetadata) {
    // The metadata init invariant ties serializer presence to the kotlinx
    // mapper id, and register() checks the id before calling validate —
    // this is a belt-and-braces re-statement with a column-named error.
    val meta = jsonMeta(table, column)
    checkNotNull(meta.kotlinxSerializer) {
      "JSON column '$table.${column.name}' (${meta.kotlinTypeName}) has no kotlinx serializer in its metadata"
    }
  }

  override fun encode(table: String, column: ColumnMetadata, value: Any): String {
    val meta = jsonMeta(table, column)
    @Suppress("UNCHECKED_CAST")
    val serializer = meta.kotlinxSerializer as KSerializer<Any>
    return try {
      json.encodeToString(serializer, value)
    } catch (e: Exception) {
      throw IllegalStateException(
        "Failed to encode JSON column '$table.${column.name}' as ${meta.kotlinTypeName} " +
          "(value is ${value::class.qualifiedName})",
        e,
      )
    }
  }

  override fun decode(table: String, column: ColumnMetadata, text: String): Any {
    val meta = jsonMeta(table, column)
    @Suppress("UNCHECKED_CAST")
    val serializer = meta.kotlinxSerializer as KSerializer<Any>
    return try {
      json.decodeFromString(serializer, text)
    } catch (e: Exception) {
      throw IllegalStateException(
        "Failed to decode JSON column '$table.${column.name}' as ${meta.kotlinTypeName}",
        e,
      )
    }
  }

  private fun jsonMeta(table: String, column: ColumnMetadata): JsonColumnMetadata =
    column.jsonMetadata ?: error("JSON column '$table.${column.name}' has no serializer metadata")
}
