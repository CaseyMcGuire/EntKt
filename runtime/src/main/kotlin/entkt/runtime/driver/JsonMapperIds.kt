package entkt.runtime.driver

/**
 * Stable ids for the JSON mappers entkt ships codecs for. Codegen stamps one
 * of these (or a third-party codec's id) into each JSON column's
 * [JsonColumnMetadata.mapperId]; the driver's configured [JsonColumnCodec]
 * advertises its own id, and `register()` requires the two to match.
 *
 * Built-in users should reference these constants everywhere an id is
 * configured; raw strings are the escape hatch for third-party codecs. A
 * typo'd id can't be rejected at codegen time (codegen is open to unknown
 * codecs), but it can never survive startup: no configured codec advertises
 * the typo'd id, so the register() cross-check fails naming both ids.
 */
object JsonMapperIds {
  const val KOTLINX = "kotlinx"
  const val JACKSON = "jackson"
}
