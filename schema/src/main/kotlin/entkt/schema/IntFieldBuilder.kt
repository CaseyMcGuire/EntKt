package entkt.schema

class IntFieldBuilder internal constructor(name: String) : FieldBuilder<IntFieldBuilder, Int>(name, FieldType.INT) {
  fun uniqueIndex(name: String? = null): IntFieldBuilder = apply { setUniqueIndex(name) }
  fun default(value: Int): IntFieldBuilder = apply { setDefault(value) }
}
