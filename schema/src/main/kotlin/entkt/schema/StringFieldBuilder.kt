package entkt.schema

class StringFieldBuilder internal constructor(name: String) : FieldBuilder<StringFieldBuilder, String>(name, FieldType.STRING) {
    fun uniqueIndex(): StringFieldBuilder = apply { setUniqueIndex() }
    fun default(value: String): StringFieldBuilder = apply { setDefault(value) }
}
