package entkt.schema

class UuidFieldBuilder internal constructor(name: String) : FieldBuilder<UuidFieldBuilder, java.util.UUID>(name, FieldType.UUID) {
  fun uniqueIndex(name: String? = null): UuidFieldBuilder = apply { setUniqueIndex(name) }
}
