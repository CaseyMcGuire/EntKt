package entkt.jackson

import com.fasterxml.jackson.databind.JavaType
import com.fasterxml.jackson.databind.ObjectMapper
import entkt.runtime.driver.ColumnMetadata
import entkt.runtime.driver.JsonColumnCodec
import entkt.runtime.driver.JsonColumnMetadata
import entkt.runtime.driver.JsonMapperIds
import java.util.concurrent.ConcurrentHashMap
import kotlin.reflect.jvm.javaType

/**
 * A [JsonColumnCodec] that uses Jackson, for projects that do not use kotlinx.serialization. Two
 * settings go together, and the driver fails at startup when they disagree:
 *
 *  - generate with `entkt { jsonMapper.set("jackson") }`;
 *  - build the driver with `PostgresDriver(dataSource, jsonCodec = JacksonJsonCodec(objectMapper))`.
 *
 * The [objectMapper] is the caller's, with its configuration; for Kotlin data classes it needs
 * `jackson-module-kotlin`. Jackson cannot reject an unsupported type at compile time. [validate]
 * checks each column's type at registration, and what it cannot see fails when a value is read or
 * written, with the table, column and type named.
 */
class JacksonJsonCodec(
  private val objectMapper: ObjectMapper,
) : JsonColumnCodec {

  override val id: String = JsonMapperIds.JACKSON

  /**
   * JavaType per column metadata, built once — metadata instances are
   * stable for the lifetime of a registered schema, and encode/decode are
   * the hot paths.
   */
  private val javaTypes = ConcurrentHashMap<JsonColumnMetadata, JavaType>()

  /**
   * A writer per column for the column's declared type. Writing by the value's own class would
   * store a `List<String>` in a `List<Rect>` column and fail only when it is read.
   */
  private val writers = ConcurrentHashMap<JsonColumnMetadata, com.fasterxml.jackson.databind.ObjectWriter>()

  override fun validate(table: String, column: ColumnMetadata) {
    val meta = jsonMeta(table, column)
    val javaType = javaTypeFor(table, column, meta)
    // Jackson 2.18 deprecates the whole can(De)Serialize introspection
    // family as unreliable, with no replacement. We keep the
    // cause-capturing canDeserialize as a deliberate best-effort
    // preflight: a false negative here is a clear startup failure with
    // the cause attached, and anything it misses still fails at first
    // encode/decode wrapped with column context (the documented
    // tradeoff). Serializability isn't guessed at all — encode proves it.
    val cause = java.util.concurrent.atomic.AtomicReference<Throwable>()
    @Suppress("DEPRECATION")
    val deserializable = objectMapper.canDeserialize(javaType, cause)
    check(deserializable) {
      "JSON column '$table.${column.name}': the configured ObjectMapper cannot deserialize " +
        "${meta.kotlinTypeName} — is the type visible to Jackson (and jackson-module-kotlin " +
        "registered for Kotlin classes)?" +
        (cause.get()?.let { " Cause: ${it.message}" } ?: "")
    }
  }

  override fun encode(table: String, column: ColumnMetadata, value: Any): String {
    val meta = jsonMeta(table, column)
    val writer = writers.computeIfAbsent(meta) {
      objectMapper.writerFor(javaTypeFor(table, column, meta))
    }
    return try {
      writer.writeValueAsString(value)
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
    return try {
      // Explicit type argument: Kotlin otherwise infers the Java
      // generic T (return-position only) as Void here and inserts a
      // failing checkcast on the decoded value.
      objectMapper.readValue<Any>(text, javaTypeFor(table, column, meta))
    } catch (e: Exception) {
      throw IllegalStateException(
        "Failed to decode JSON column '$table.${column.name}' as ${meta.kotlinTypeName}",
        e,
      )
    }
  }

  private fun javaTypeFor(table: String, column: ColumnMetadata, meta: JsonColumnMetadata): JavaType =
    javaTypes.computeIfAbsent(meta) {
      try {
        // KType → java.lang.reflect.Type keeps the type arguments
        // (List<Rect> arrives as a ParameterizedType), so Jackson
        // deserializes typed elements, not maps.
        objectMapper.typeFactory.constructType(it.kotlinType.javaType)
      } catch (e: Exception) {
        throw IllegalStateException(
          "JSON column '$table.${column.name}': cannot map ${it.kotlinTypeName} to a Jackson JavaType",
          e,
        )
      }
    }

  private fun jsonMeta(table: String, column: ColumnMetadata): JsonColumnMetadata =
    column.jsonMetadata ?: error("JSON column '$table.${column.name}' has no JSON metadata")
}
