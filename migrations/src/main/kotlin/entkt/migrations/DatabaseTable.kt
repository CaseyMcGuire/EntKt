package entkt.migrations

/** One table, as a schema declares it or as the database reports it. */
data class DatabaseTable(
  val name: String,
  val columns: List<DatabaseColumn>,
  val indexes: List<DatabaseIndex>,
  val foreignKeys: List<DatabaseForeignKey>,
)
