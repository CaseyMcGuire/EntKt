package entkt.migrations

/** One table, as a schema declares it or as the database reports it. */
data class NormalizedTable(
  val name: String,
  val columns: List<NormalizedColumn>,
  val indexes: List<NormalizedIndex>,
  val foreignKeys: List<NormalizedForeignKey>,
)
