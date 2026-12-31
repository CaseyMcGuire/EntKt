package entkt.schema

class StringFieldBuilder internal constructor(name: String) : FieldBuilder<StringFieldBuilder, String>(name, FieldType.STRING) {
  fun uniqueIndex(name: String? = null): StringFieldBuilder = apply { setUniqueIndex(name) }
  fun default(value: String): StringFieldBuilder = apply { setDefault(value) }
}
