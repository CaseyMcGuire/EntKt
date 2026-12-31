package entkt.schema

class FloatFieldBuilder internal constructor(name: String) : FieldBuilder<FloatFieldBuilder, Float>(name, FieldType.FLOAT) {
  fun uniqueIndex(name: String? = null): FloatFieldBuilder = apply { setUniqueIndex(name) }
  fun default(value: Float): FloatFieldBuilder = apply { setDefault(value) }
}
