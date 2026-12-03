package entkt.schema

class BoolFieldBuilder internal constructor(name: String) : FieldBuilder<BoolFieldBuilder, Boolean>(name, FieldType.BOOL) {
    fun uniqueIndex(): BoolFieldBuilder = apply { setUniqueIndex() }
    fun default(value: Boolean): BoolFieldBuilder = apply { setDefault(value) }
}
