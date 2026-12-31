package entkt.migrations

/**
 * One index of a table, as a schema declares it or as the database reports it. Two indexes are the
 * same when every field but [name] and [include] matches.
 */
data class DatabaseIndex(
  val columns: List<String>,
  val unique: Boolean,
  /** The name the schema resolves to, or the name the database reports. */
  val name: String,
  /** The predicate of a partial index, or null. */
  val where: String? = null,
  /** The access method, such as `hnsw` or `ivfflat`. Null means btree. */
  val using: String? = null,
  /** The operator class of each column, such as `vector_cosine_ops`, or null. */
  val opclasses: List<String>? = null,
  /** The storage parameters of `WITH (...)`, or null. */
  val with: Map<String, String>? = null,
  /** False for an index the database marks invalid, which enforces nothing. A declared index is valid. */
  val valid: Boolean = true,
  /** True for a live `UNIQUE NULLS NOT DISTINCT` index, which a schema cannot declare. */
  val nullsNotDistinct: Boolean = false,
  /** The `INCLUDE` columns of a live index, or null. A schema cannot declare them. */
  val include: List<String>? = null,
)
