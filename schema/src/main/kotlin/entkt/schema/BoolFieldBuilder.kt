package entkt.schema

class BoolFieldBuilder internal constructor(name: String) : FieldBuilder<BoolFieldBuilder, Boolean>(name, FieldType.BOOL) {
  fun uniqueIndex(name: String? = null): BoolFieldBuilder = apply { setUniqueIndex(name) }
  fun default(value: Boolean): BoolFieldBuilder = apply { setDefault(value) }
}
