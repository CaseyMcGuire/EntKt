package entkt.schema

class UuidFieldBuilder internal constructor(name: String) : FieldBuilder<UuidFieldBuilder, java.util.UUID>(name, FieldType.UUID) {
    fun uniqueIndex(): UuidFieldBuilder = apply { setUniqueIndex() }
}
