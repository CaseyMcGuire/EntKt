package entkt.query

/**
 * Flags a caller can set on a query. Both are read by the soft-delete interceptor. A flag applies
 * to the query it is set on and is not passed on to a traversed or loaded edge.
 */
@Suppress("EnumEntryName")
enum class QueryFlag {
  withDeleted,
  onlyDeleted,
}
