package entkt.query

/**
 * The query that a traversal starts from, as it stands after its interceptors ran. A driver must
 * traverse exactly the rows that query selects, so it has to honor [orderBy], [limit] and [offset]
 * and not only the predicates.
 *
 * [selectedColumn] is the column of [table] that the traversal joins through: the source's id, or
 * its foreign key when going from child to parent. `E` is the source entity. Drivers ignore
 * [flags].
 */
data class TraversalSourceShape<E : Any>(
  val table: String,
  val selectedColumn: String,
  val predicates: List<Predicate<E>>,
  val orderBy: List<OrderField<E>>,
  val limit: Int?,
  val offset: Int?,
  val flags: Set<QueryFlag>,
)
