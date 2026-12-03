package entkt.schema

class InstantFieldBuilder internal constructor(name: String) : FieldBuilder<InstantFieldBuilder, java.time.Instant>(name, FieldType.INSTANT) {
    fun uniqueIndex(): InstantFieldBuilder = apply { setUniqueIndex() }
    fun defaultNow(): InstantFieldBuilder = apply { setDefault("now") }
    fun updateDefaultNow(): InstantFieldBuilder = apply { setUpdateDefault(UpdateDefault.Now) }
}
