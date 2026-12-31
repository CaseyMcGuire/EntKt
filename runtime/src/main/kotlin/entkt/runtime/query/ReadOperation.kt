package entkt.runtime.query

/**
 * Which generated read terminal is firing the interceptor.
 */
enum class ReadOperation {
  BY_ID, FIRST, ALL,
  EDGE_TRAVERSAL, EDGE_PREDICATE, EAGER_LOAD,

  /**
   * The read of a junction table that finds which targets each source is related to, in an eager
   * many-to-many load. The junction entity's interceptors run for it, with `currentEntity` set to the
   * junction. Limit operations do nothing here, since every membership has to be seen. The junction's
   * LOAD privacy rules do not run: its rows are not returned to the caller.
   */
  EAGER_JUNCTION,

  /**
   * The read by which `deleteMany(...)` selects the rows to delete. Interceptors run for it, so a
   * tenant or soft-delete predicate applies to bulk deletes too. Limit operations do nothing here: a
   * maximum limit must not turn a bulk delete into a delete of the first rows.
   */
  DELETE_CANDIDATES,
}
