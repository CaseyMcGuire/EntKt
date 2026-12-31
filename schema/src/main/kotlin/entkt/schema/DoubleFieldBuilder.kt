package entkt.schema

class DoubleFieldBuilder internal constructor(name: String) : FieldBuilder<DoubleFieldBuilder, Double>(name, FieldType.DOUBLE) {
  fun uniqueIndex(name: String? = null): DoubleFieldBuilder = apply { setUniqueIndex(name) }
  fun default(value: Double): DoubleFieldBuilder = apply { setDefault(value) }
}
