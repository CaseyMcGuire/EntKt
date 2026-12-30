package entkt.migrations

/** Reads the tables of a live database. */
interface DatabaseIntrospector {
  /**
   * Reads the tables named in [managedTableNames], skipping any that do not exist. Every other table
   * in the database is ignored.
   */
  fun introspect(managedTableNames: Set<String>): DatabaseSchema
}
