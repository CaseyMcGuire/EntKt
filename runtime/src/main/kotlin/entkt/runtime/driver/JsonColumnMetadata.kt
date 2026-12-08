package entkt.runtime.driver

/**
 * Serialization metadata attached to a typed JSON column: the full Kotlin
 * type (mapper-neutral) plus which JSON [mapper] the generated code targets,
 * and — for the kotlinx mapper — the statically-emitted serializer. The
 * configured `Json`/`ObjectMapper` instance belongs to the driver's
 * [JsonColumnCodec], not here.
 */
data class JsonColumnMetadata(
    /**
     * Raw classifier class of the field's type — `List::class` for a
     * `json<List<Rect>>` column. Backs the driver's (erased) write-time
     * `isInstance` check.
     */
    val klass: kotlin.reflect.KClass<*>,
    /**
     * Mapper-neutral full Kotlin type, type arguments included — codegen
     * emits `typeOf<List<Rect>>()`. Reflective codecs (Jackson) build their
     * own type representation from this.
     */
    val kType: kotlin.reflect.KType,
    /**
     * Rendered Kotlin type including type arguments
     * (`kotlin.collections.List<com.example.Rect>`), for diagnostics — [klass]
     * alone can't name the element type.
     */
    val typeName: String,
    /**
     * Stable id of the JSON mapper this column's generated code targets —
     * [JsonMapperIds.KOTLINX] unless codegen ran with a different
     * `jsonMapper`. Checked against the driver codec's [JsonColumnCodec.id]
     * at `register()` so a generate/configure mismatch fails at startup,
     * never silently.
     */
    val mapper: String,
    /**
     * The statically-emitted kotlinx serializer. Present exactly when
     * [mapper] is [JsonMapperIds.KOTLINX]; other codecs resolve their own
     * (de)serialization from [kType].
     */
    val kotlinxSerializer: kotlinx.serialization.KSerializer<*>? = null,
) {
    init {
        require((mapper == JsonMapperIds.KOTLINX) == (kotlinxSerializer != null)) {
            if (kotlinxSerializer == null) {
                "JsonColumnMetadata for $typeName: mapper '${JsonMapperIds.KOTLINX}' requires kotlinxSerializer"
            } else {
                "JsonColumnMetadata for $typeName: kotlinxSerializer must be null for mapper '$mapper'"
            }
        }
    }
}
