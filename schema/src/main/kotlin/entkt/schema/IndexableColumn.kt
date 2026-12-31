package entkt.schema

/** A column that `index(...)` can name: a field, a `belongsTo` edge's foreign key, or the id. */
sealed interface IndexableColumn {
  val fieldName: String
}
