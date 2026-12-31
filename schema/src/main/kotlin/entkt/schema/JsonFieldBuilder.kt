package entkt.schema

/**
 * The builder of a typed JSON column. It has `.nullable()`, `.immutable()`, `.sensitive()` and
 * `.comment()`, and no uniqueness or default.
 */
class JsonFieldBuilder<T : Any> internal constructor(name: String) :
  FieldBuilder<JsonFieldBuilder<T>, T>(name, FieldType.JSON)
