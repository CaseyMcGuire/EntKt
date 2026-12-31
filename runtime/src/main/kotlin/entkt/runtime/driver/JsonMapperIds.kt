package entkt.runtime.driver

/**
 * The ids of the JSON mappers that entkt ships a codec for. Generated code records one on each JSON
 * column, and registration fails unless the driver's codec has the same id.
 */
object JsonMapperIds {
  const val KOTLINX = "kotlinx"
  const val JACKSON = "jackson"
}
